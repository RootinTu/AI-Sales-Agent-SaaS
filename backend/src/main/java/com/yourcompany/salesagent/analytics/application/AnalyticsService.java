package com.yourcompany.salesagent.analytics.application;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yourcompany.salesagent.analytics.api.AnalyticsAgentUsageResponse;
import com.yourcompany.salesagent.analytics.api.AnalyticsFunnelDetailResponse;
import com.yourcompany.salesagent.analytics.api.AnalyticsFunnelResponse;
import com.yourcompany.salesagent.analytics.api.AnalyticsOverviewResponse;
import com.yourcompany.salesagent.analytics.api.AnalyticsRangePreset;
import com.yourcompany.salesagent.analytics.api.AnalyticsTrendPointResponse;
import com.yourcompany.salesagent.analytics.infrastructure.AnalyticsAiRow;
import com.yourcompany.salesagent.analytics.infrastructure.AnalyticsCurrencyCostRow;
import com.yourcompany.salesagent.analytics.infrastructure.AnalyticsFunnelCountsRow;
import com.yourcompany.salesagent.analytics.infrastructure.AnalyticsFunnelDetailRow;
import com.yourcompany.salesagent.analytics.infrastructure.AnalyticsMapper;
import com.yourcompany.salesagent.analytics.infrastructure.AnalyticsOutreachRow;
import com.yourcompany.salesagent.analytics.infrastructure.AnalyticsSalesRow;
import com.yourcompany.salesagent.audit.application.AuditLogCommand;
import com.yourcompany.salesagent.audit.application.AuditLogService;
import com.yourcompany.salesagent.auth.security.AuthPrincipal;
import com.yourcompany.salesagent.auth.security.BusinessAccess;
import com.yourcompany.salesagent.forecast.application.ForecastService;
import com.yourcompany.salesagent.shared.spreadsheet.ExportAuditSupport;
import com.yourcompany.salesagent.shared.spreadsheet.SpreadsheetCodec;

@Service
public class AnalyticsService {

	private static final Logger LOGGER = LoggerFactory.getLogger(AnalyticsService.class);
	private static final ZoneId DEFAULT_ZONE = ZoneId.of("Asia/Shanghai");
	private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
	private static final long MAX_RANGE_DAYS = 366;
	private static final String FUNNEL_LINKAGE_RULE =
			"以区间内授权范围的去重 (agent_run, customer) 为统一队列，严格按 follow_up/action_request → approval(APPROVED) → mail_message(OUTBOUND/SENT) → 同 thread_id 后续 INBOUND 回复逐级关联；无关联手工外发邮件单独披露不计入漏斗。";
	private static final String REPLY_ATTRIBUTION_RULE =
			"按外发队列归因：回复率 = 本周期内成功发出的外发邮件中获得至少 1 封同线索有效回复的邮件数 / 本周期成功外发总数（含跨周期收到的后续回复，恒在 0%–100%）；总有效回复数另行统计本周期内收到的有效回信量。";

	private final AnalyticsMapper analyticsMapper;
	private final AuditLogService auditLogService;
	private final Clock clock;

	public AnalyticsService(AnalyticsMapper analyticsMapper, AuditLogService auditLogService, Clock clock) {
		this.analyticsMapper = analyticsMapper;
		this.auditLogService = auditLogService;
		this.clock = clock;
	}

	@Transactional(readOnly = true)
	public AnalyticsOverviewResponse getOverview(
			AuthPrincipal actor,
			AnalyticsRangePreset preset,
			LocalDate startDate,
			LocalDate endDate,
			UUID requestedOwnerId,
			String rawCurrency) {
		var scope = resolveScope(actor, preset, startDate, endDate, requestedOwnerId, rawCurrency);
		var salesRow = defaultSales(analyticsMapper.selectSalesMetrics(
				scope.organizationId(), scope.effectiveOwnerId(), scope.currency(),
				scope.startDate(), scope.endDate(), scope.today(), scope.startInstant(), scope.endInstant()));
		var availableCurrencies = analyticsMapper.selectAvailableCurrencies(scope.organizationId(), scope.effectiveOwnerId());
		if (availableCurrencies == null || availableCurrencies.isEmpty()) {
			availableCurrencies = List.of(scope.currency());
		}
		var aiRow = defaultAi(analyticsMapper.selectAiMetrics(
				scope.organizationId(), scope.effectiveOwnerId(), scope.startInstant(), scope.endInstant()));
		var costRows = analyticsMapper.selectModelCostByCurrency(
				scope.organizationId(), scope.effectiveOwnerId(), scope.startInstant(), scope.endInstant());
		var outreachRow = defaultOutreach(analyticsMapper.selectOutreachMetrics(
				scope.organizationId(), scope.effectiveOwnerId(), scope.startInstant(), scope.endInstant()));

		var sales = new AnalyticsOverviewResponse.SalesMetrics(
				scope.currency(),
				availableCurrencies,
				salesRow.excludedOtherCurrencyWonCount(),
				salesRow.newLeadsCount(),
				salesRow.newCustomersCount(),
				salesRow.newOpportunitiesCount(),
				scaleMoney(salesRow.wonAmount()),
				salesRow.lostCount(),
				scaleMoney(salesRow.signedContractAmount()),
				scaleMoney(salesRow.receivedAmount()),
				scaleMoney(salesRow.overdueReceivableAmount()));

		var aiUsage = toAiUsageMetrics(aiRow);
		var outreach = new AnalyticsOverviewResponse.OutreachMetrics(
				outreachRow.followUpCreatedCount(),
				outreachRow.followUpCompletedCount(),
				outreachRow.successfulOutreachCount(),
				outreachRow.repliedOutreachCount(),
				outreachRow.validReplyCount(),
				ratePercent(outreachRow.repliedOutreachCount(), outreachRow.successfulOutreachCount()),
				REPLY_ATTRIBUTION_RULE,
				ratePercent(aiRow.approvalApprovedCount(), aiRow.approvalRequestedCount()));

		var efficiency = buildEfficiencyMetrics(aiRow, outreachRow, costRows);

		return new AnalyticsOverviewResponse(
				scope.preset().name(),
				scope.startDate(),
				scope.endDate(),
				scope.zoneId().getId(),
				canViewAllOwners(actor),
				sales,
				aiUsage,
				outreach,
				efficiency,
				clock.instant());
	}

	@Transactional(readOnly = true)
	public AnalyticsOverviewResponse getOverview(
			AuthPrincipal actor,
			AnalyticsRangePreset preset,
			LocalDate startDate,
			LocalDate endDate,
			UUID requestedOwnerId) {
		return getOverview(actor, preset, startDate, endDate, requestedOwnerId, "CNY");
	}

	@Transactional(readOnly = true)
	public List<AnalyticsTrendPointResponse> getTrends(
			AuthPrincipal actor,
			AnalyticsRangePreset preset,
			LocalDate startDate,
			LocalDate endDate,
			UUID requestedOwnerId,
			String rawCurrency) {
		var scope = resolveScope(actor, preset, startDate, endDate, requestedOwnerId, rawCurrency);
		var rows = analyticsMapper.selectDailyTrends(
				scope.organizationId(), scope.effectiveOwnerId(), scope.currency(),
				scope.startDate(), scope.endDate(),
				scope.startInstant(), scope.endInstant(), scope.zoneId().getId());
		return rows.stream()
				.map(r -> new AnalyticsTrendPointResponse(
						r.bucketDate(),
						r.outreachSentCount(),
						r.validReplyCount(),
						r.agentRunCount(),
						scaleMoney(r.wonAmount())))
				.toList();
	}

	@Transactional(readOnly = true)
	public List<AnalyticsTrendPointResponse> getTrends(
			AuthPrincipal actor,
			AnalyticsRangePreset preset,
			LocalDate startDate,
			LocalDate endDate,
			UUID requestedOwnerId) {
		return getTrends(actor, preset, startDate, endDate, requestedOwnerId, "CNY");
	}

	@Transactional(readOnly = true)
	public AnalyticsFunnelResponse getFunnel(
			AuthPrincipal actor,
			AnalyticsRangePreset preset,
			LocalDate startDate,
			LocalDate endDate,
			UUID requestedOwnerId) {
		var scope = resolveScope(actor, preset, startDate, endDate, requestedOwnerId, "CNY");
		var raw = analyticsMapper.selectFunnelCounts(
				scope.organizationId(), scope.effectiveOwnerId(), scope.startInstant(), scope.endInstant());
		var counts = raw != null ? raw : new AnalyticsFunnelCountsRow(0, 0, 0, 0, 0, 0);

		long s1 = counts.opportunitiesIdentified();
		long s2 = counts.suggestionsCreated();
		long s3 = counts.approvalsApproved();
		long s4 = counts.outreachSent();
		long s5 = counts.customerReplied();

		var stages = List.of(
				new AnalyticsFunnelResponse.FunnelStage(
						"IDENTIFIED", "识别销售机会", s1,
						s1 > 0 ? HUNDRED.setScale(2, RoundingMode.HALF_UP) : null,
						s1 > 0 ? HUNDRED.setScale(2, RoundingMode.HALF_UP) : null,
						"/api/v1/analytics/funnel/details?stage=IDENTIFIED",
						"同周期授权范围内去重后的 (Agent运行, 客户) 识别机会队列"),
				new AnalyticsFunnelResponse.FunnelStage(
						"SUGGESTED", "生成跟进建议", s2,
						ratePercent(s2, s1),
						ratePercent(s2, s1),
						"/api/v1/analytics/funnel/details?stage=SUGGESTED",
						"上述队列中生成了关联动作建议（action_request）的去重机会"),
				new AnalyticsFunnelResponse.FunnelStage(
						"APPROVED", "人工审批通过", s3,
						ratePercent(s3, s2),
						ratePercent(s3, s1),
						"/api/v1/analytics/funnel/details?stage=APPROVED",
						"上述建议中获得人工审批通过（approval.status = APPROVED）的去重机会"),
				new AnalyticsFunnelResponse.FunnelStage(
						"SENT", "实际发送成功", s4,
						ratePercent(s4, s3),
						ratePercent(s4, s1),
						"/api/v1/analytics/funnel/details?stage=SENT",
						"审批通过且实际外发成功（mail_message OUTBOUND SENT）的去重机会"),
				new AnalyticsFunnelResponse.FunnelStage(
						"REPLIED", "客户有效回复", s5,
						ratePercent(s5, s4),
						ratePercent(s5, s1),
						"/api/v1/analytics/funnel/details?stage=REPLIED",
						"上述成功外发线索中收到客户有效回信的去重机会（含跨周期后续回复）"));

		return new AnalyticsFunnelResponse(
				scope.startDate(),
				scope.endDate(),
				scope.zoneId().getId(),
				FUNNEL_LINKAGE_RULE,
				counts.excludedUnlinkedOutreach(),
				stages,
				clock.instant());
	}

	@Transactional(readOnly = true)
	public IPage<AnalyticsFunnelDetailResponse> getFunnelDetails(
			AuthPrincipal actor,
			String rawStage,
			AnalyticsRangePreset preset,
			LocalDate startDate,
			LocalDate endDate,
			UUID requestedOwnerId,
			int page,
			int size) {
		var scope = resolveScope(actor, preset, startDate, endDate, requestedOwnerId, "CNY");
		var stage = normalizeFunnelStage(rawStage);
		int safePage = Math.max(0, page);
		int safeSize = Math.max(1, Math.min(100, size));
		var pageResult = analyticsMapper.selectFunnelDetails(
				Page.of(safePage + 1L, safeSize),
				scope.organizationId(),
				scope.effectiveOwnerId(),
				stage,
				scope.startInstant(),
				scope.endInstant());
		var records = pageResult.getRecords().stream().map(AnalyticsService::toFunnelDetail).toList();
		return new Page<AnalyticsFunnelDetailResponse>(pageResult.getCurrent(), pageResult.getSize(), pageResult.getTotal())
				.setRecords(records);
	}

	@Transactional(readOnly = true)
	public AnalyticsAgentUsageResponse getAgentUsage(
			AuthPrincipal actor,
			AnalyticsRangePreset preset,
			LocalDate startDate,
			LocalDate endDate,
			UUID requestedOwnerId) {
		var scope = resolveScope(actor, preset, startDate, endDate, requestedOwnerId, "CNY");
		var aiRow = defaultAi(analyticsMapper.selectAiMetrics(
				scope.organizationId(), scope.effectiveOwnerId(), scope.startInstant(), scope.endInstant()));
		var models = analyticsMapper.selectModelUsageBreakdown(
				scope.organizationId(), scope.effectiveOwnerId(), scope.startInstant(), scope.endInstant()).stream()
				.map(m -> new AnalyticsAgentUsageResponse.ModelUsageBreakdown(
						m.provider(),
						m.model(),
						m.costCurrency(),
						m.callCount(),
						m.totalTokens(),
						m.avgLatencyMs(),
						m.estimatedCost() == null ? null : m.estimatedCost().setScale(4, RoundingMode.HALF_UP)))
				.toList();

		return new AnalyticsAgentUsageResponse(
				scope.startDate(),
				scope.endDate(),
				scope.zoneId().getId(),
				toAiUsageMetrics(aiRow),
				models,
				clock.instant());
	}

	public ForecastService.StreamingExport prepareAnalyticsExport(
			AuthPrincipal actor,
			AnalyticsRangePreset preset,
			LocalDate startDate,
			LocalDate endDate,
			UUID requestedOwnerId,
			String rawCurrency,
			String rawFormat) {
		var scope = resolveScope(actor, preset, startDate, endDate, requestedOwnerId, rawCurrency);
		var overview = getOverview(actor, preset, startDate, endDate, requestedOwnerId, scope.currency());
		var funnel = getFunnel(actor, preset, startDate, endDate, requestedOwnerId);
		var trends = getTrends(actor, preset, startDate, endDate, requestedOwnerId, scope.currency());
		var usage = getAgentUsage(actor, preset, startDate, endDate, requestedOwnerId);

		var now = clock.instant();
		var exportId = UUID.randomUUID().toString();
		var exportedAt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").format(now.atZone(scope.zoneId()));
		var rangeTag = DateTimeFormatter.BASIC_ISO_DATE.format(scope.startDate()) + "-" + DateTimeFormatter.BASIC_ISO_DATE.format(scope.endDate());
		boolean csv = "csv".equalsIgnoreCase(rawFormat);
		String formatName = csv ? "csv" : "xlsx";

		var overviewHeaders = List.of("分组", "指标", "数值", "口径说明");
		var overviewRows = new ArrayList<List<String>>();
		overviewRows.add(List.of("元数据", "导出时间", exportedAt + " (" + scope.zoneId().getId() + ")", "服务器实时聚合"));
		overviewRows.add(List.of("元数据", "统计区间", scope.startDate() + " ~ " + scope.endDate(), overview.preset()));
		overviewRows.add(List.of("元数据", "赢单统计币种", overview.sales().currency(),
				overview.sales().excludedOtherCurrencyWonCount() > 0
						? "已排除其他币种赢单 " + overview.sales().excludedOtherCurrencyWonCount() + " 笔"
						: "单一币种"));
		overviewRows.add(List.of("销售经营", "新增线索数", String.valueOf(overview.sales().newLeadsCount()), "区间内新建线索"));
		overviewRows.add(List.of("销售经营", "新增客户数", String.valueOf(overview.sales().newCustomersCount()), "区间内新建有效客户"));
		overviewRows.add(List.of("销售经营", "新增商机数", String.valueOf(overview.sales().newOpportunitiesCount()), "区间内新建商机"));
		overviewRows.add(List.of("销售经营", "已赢单金额 (" + overview.sales().currency() + ")", overview.sales().wonAmount().toPlainString(), "区间内进入 WON 状态且币种匹配的有效商机"));
		overviewRows.add(List.of("销售经营", "已输单数量", String.valueOf(overview.sales().lostCount()), "区间内进入 LOST 状态的商机"));
		overviewRows.add(List.of("销售经营", "已签合同金额", overview.sales().signedContractAmount().toPlainString(), "区间内已签约合同总额"));
		overviewRows.add(List.of("销售经营", "已回款金额", overview.sales().receivedAmount().toPlainString(), "区间内实收款项合计"));
		overviewRows.add(List.of("销售经营", "逾期回款金额", overview.sales().overdueReceivableAmount().toPlainString(), "截至当前已逾期未收金额"));
		overviewRows.add(List.of("AI 使用", "Agent 执行次数", String.valueOf(overview.aiUsage().agentRunCount()), "区间内发起的工作流运行次数"));
		overviewRows.add(List.of("AI 使用", "Agent 成功次数", String.valueOf(overview.aiUsage().agentSucceededCount()), "COMPLETED + PARTIALLY_COMPLETED"));
		overviewRows.add(List.of("AI 使用", "Agent 失败次数", String.valueOf(overview.aiUsage().agentFailedCount()), "FAILED"));
		overviewRows.add(List.of("AI 使用", "Agent 成功率", formatPercent(overview.aiUsage().agentSuccessRate()), "成功次数 / 总执行次数"));
		overviewRows.add(List.of("AI 使用", "工具调用次数", String.valueOf(overview.aiUsage().toolCallCount()), "tool_invocation 真实记录"));
		overviewRows.add(List.of("AI 使用", "审批请求/通过/拒绝",
				overview.aiUsage().approvalRequestedCount() + " / " + overview.aiUsage().approvalApprovedCount() + " / " + overview.aiUsage().approvalRejectedCount(),
				"approval 真实状态统计"));
		overviewRows.add(List.of("AI 使用", "Token 总用量", String.valueOf(overview.aiUsage().totalTokens()), "成功模型调用 input + output tokens"));
		overviewRows.add(List.of("销售触达", "跟进任务创建/完成",
				overview.outreach().followUpCreatedCount() + " / " + overview.outreach().followUpCompletedCount(), "follow_up 真实统计"));
		overviewRows.add(List.of("销售触达", "实际成功触达", String.valueOf(overview.outreach().successfulOutreachCount()), "仅统计 mail_message OUTBOUND SENT"));
		overviewRows.add(List.of("销售触达", "获回复外发数 / 总有效回复数",
				overview.outreach().repliedOutreachCount() + " / " + overview.outreach().validReplyCount(),
				overview.outreach().replyAttributionRule()));
		overviewRows.add(List.of("销售触达", "有效回复率", formatPercent(overview.outreach().replyRate()), "获回复外发数 / 实际成功触达数（恒 ≤ 100%）"));
		overviewRows.add(List.of("销售触达", "建议采纳率", formatPercent(overview.outreach().suggestionAdoptionRate()), "审批通过数 / 审批请求数"));
		overviewRows.add(List.of("效率与成本", "模型调用成本",
				formatEfficiencyCost(overview.efficiency()),
				overview.efficiency().explanation()));
		overviewRows.add(List.of("效率与成本", "节省工时 / ROI", "待配置人工基线", overview.efficiency().explanation()));

		var funnelHeaders = List.of("漏斗阶段", "去重机会数", "环节转化率", "总转化率", "口径说明");
		var funnelRows = funnel.stages().stream().map(s -> List.of(
				s.label(),
				String.valueOf(s.count()),
				formatPercent(s.stepConversionRate()),
				formatPercent(s.overallConversionRate()),
				s.description())).toList();

		var trendHeaders = List.of("日期", "实际成功触达", "客户有效回复", "Agent 执行次数", "已赢单金额 (" + scope.currency() + ")");
		var trendRows = trends.stream().map(t -> List.of(
				t.date().toString(),
				String.valueOf(t.outreachSentCount()),
				String.valueOf(t.validReplyCount()),
				String.valueOf(t.agentRunCount()),
				t.wonAmount().toPlainString())).toList();

		var modelHeaders = List.of("模型厂商", "模型名称", "计费币种", "调用次数", "Token 消耗", "平均耗时(ms)", "记录成本");
		var modelRows = usage.models().stream().map(m -> List.of(
				m.provider(),
				m.model(),
				m.costCurrency() == null ? "—" : m.costCurrency(),
				String.valueOf(m.callCount()),
				String.valueOf(m.totalTokens()),
				m.avgLatencyMs() == null ? "—" : String.valueOf(m.avgLatencyMs()),
				m.estimatedCost() == null ? "未配置单价" : m.estimatedCost().toPlainString())).toList();

		var filename = "效果分析_" + rangeTag + (csv ? ".csv" : ".xlsx");
		var mediaType = csv
				? "text/csv;charset=UTF-8"
				: "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
		var contentScope = csv
				? "CSV：包含效果分析四维指标总览表"
				: "XLSX：包含效果分析总览、动作转化漏斗、每日趋势与模型用量明细四个工作表";
		long expectedRows = csv
				? overviewRows.size()
				: (long) overviewRows.size() + funnelRows.size() + trendRows.size() + modelRows.size();

		var startMeta = new LinkedHashMap<String, Object>();
		startMeta.put("exportId", exportId);
		startMeta.put("format", formatName);
		startMeta.put("preset", scope.preset().name());
		startMeta.put("currency", scope.currency());
		startMeta.put("days", trends.size());
		startMeta.put("estimatedRowCount", expectedRows);
		ExportAuditSupport.recordSafely(auditLogService, LOGGER, new AuditLogCommand(
				scope.organizationId(), actor.memberId(), actor.email(),
				"ANALYTICS_EXPORT", "ANALYTICS", rangeTag, "STARTED",
				null, null, null,
				startMeta,
				now));

		StreamingResponseBody body = out -> {
			var writtenRows = new AtomicLong(0L);
			try {
				if (csv) {
					SpreadsheetCodec.writeCsvStream(out, overviewHeaders, consumer -> {
						for (var row : overviewRows) {
							consumer.accept(row);
							writtenRows.incrementAndGet();
						}
					});
				}
				else {
					SpreadsheetCodec.writeXlsxStream(out, List.of(
							countingSheet("效果分析总览", overviewHeaders, overviewRows, writtenRows),
							countingSheet("动作转化漏斗", funnelHeaders, funnelRows, writtenRows),
							countingSheet("每日趋势", trendHeaders, trendRows, writtenRows),
							countingSheet("模型用量明细", modelHeaders, modelRows, writtenRows)));
				}
				out.flush();
			}
			catch (Throwable error) {
				String result = ExportAuditSupport.isClientDisconnect(error) ? "INTERRUPTED" : "FAILED";
				var failMeta = new LinkedHashMap<String, Object>();
				failMeta.put("exportId", exportId);
				failMeta.put("format", formatName);
				failMeta.put("preset", scope.preset().name());
				failMeta.put("currency", scope.currency());
				failMeta.put("days", trends.size());
				failMeta.put("writtenRows", writtenRows.get());
				failMeta.put("reason", ExportAuditSupport.truncateReason(error, 300));
				ExportAuditSupport.recordSafely(auditLogService, LOGGER, new AuditLogCommand(
						scope.organizationId(), actor.memberId(), actor.email(),
						"ANALYTICS_EXPORT", "ANALYTICS", rangeTag, result,
						null, null, null,
						failMeta,
						clock.instant()));
				throw error;
			}

			var successMeta = new LinkedHashMap<String, Object>();
			successMeta.put("exportId", exportId);
			successMeta.put("format", formatName);
			successMeta.put("preset", scope.preset().name());
			successMeta.put("currency", scope.currency());
			successMeta.put("days", trends.size());
			successMeta.put("rowCount", writtenRows.get());
			successMeta.put("writtenRows", writtenRows.get());
			ExportAuditSupport.recordSafely(auditLogService, LOGGER, new AuditLogCommand(
					scope.organizationId(), actor.memberId(), actor.email(),
					"ANALYTICS_EXPORT", "ANALYTICS", rangeTag, "SUCCEEDED",
					null, null, null,
					successMeta,
					clock.instant()));
		};

		return new ForecastService.StreamingExport(filename, mediaType, overviewRows.size(), false, contentScope, body);
	}

	private static SpreadsheetCodec.StreamingSheet countingSheet(
			String name,
			List<String> headers,
			List<List<String>> rows,
			AtomicLong writtenRows) {
		return new SpreadsheetCodec.StreamingSheet(name, headers, consumer -> {
			if (rows != null) {
				for (var row : rows) {
					consumer.accept(row);
					writtenRows.incrementAndGet();
				}
			}
		});
	}

	public ForecastService.ExportArtifact exportAnalytics(
			AuthPrincipal actor,
			AnalyticsRangePreset preset,
			LocalDate startDate,
			LocalDate endDate,
			UUID requestedOwnerId,
			String rawFormat) {
		var streaming = prepareAnalyticsExport(actor, preset, startDate, endDate, requestedOwnerId, "CNY", rawFormat);
		try (var baos = new ByteArrayOutputStream()) {
			streaming.body().writeTo(baos);
			return new ForecastService.ExportArtifact(streaming.filename(), streaming.mediaType(), baos.toByteArray());
		}
		catch (IOException exception) {
			throw new IllegalStateException("导出效果分析失败", exception);
		}
	}

	private AnalyticsOverviewResponse.AiUsageMetrics toAiUsageMetrics(AnalyticsAiRow row) {
		return new AnalyticsOverviewResponse.AiUsageMetrics(
				row.agentRunCount(),
				row.agentSucceededCount(),
				row.agentFailedCount(),
				ratePercent(row.agentSucceededCount(), row.agentRunCount()),
				row.toolCallCount(),
				row.approvalRequestedCount(),
				row.approvalApprovedCount(),
				row.approvalRejectedCount(),
				row.totalTokens(),
				row.inputTokens(),
				row.outputTokens(),
				row.avgRunDurationMs());
	}

	private AnalyticsOverviewResponse.EfficiencyMetrics buildEfficiencyMetrics(
			AnalyticsAiRow ai,
			AnalyticsOutreachRow outreach,
			List<AnalyticsCurrencyCostRow> costRows) {
		var costByCurrency = costRows == null ? List.<AnalyticsOverviewResponse.CurrencyCostItem>of()
				: costRows.stream()
						.filter(r -> r.amount() != null && r.amount().compareTo(BigDecimal.ZERO) > 0)
						.map(r -> new AnalyticsOverviewResponse.CurrencyCostItem(
								r.currency(),
								r.amount().setScale(4, RoundingMode.HALF_UP),
								r.callCount()))
						.toList();

		if (ai.costCurrencyCount() > 1 || costByCurrency.size() > 1) {
			return new AnalyticsOverviewResponse.EfficiencyMetrics(
					null,
					null,
					"MULTI_CURRENCY",
					costByCurrency,
					null,
					null,
					null,
					"NOT_CONFIGURED",
					null,
					"NOT_CONFIGURED",
					"当前周期模型成本包含多种币种，为避免跨币种错误相加，请按币种分项查看；节省工时与 ROI 未配置人工基准，不编造估算值。");
		}

		boolean hasCost = ai.modelCostAmount() != null && ai.modelCostAmount().compareTo(BigDecimal.ZERO) > 0;
		var cost = hasCost ? ai.modelCostAmount().setScale(4, RoundingMode.HALF_UP) : null;
		var currency = hasCost && StringUtils.hasText(ai.costCurrency()) ? ai.costCurrency().strip().toUpperCase(Locale.ROOT) : null;
		var costPerRun = hasCost && ai.agentRunCount() > 0
				? cost.divide(BigDecimal.valueOf(ai.agentRunCount()), 4, RoundingMode.HALF_UP)
				: null;
		var costPerOutreach = hasCost && outreach.successfulOutreachCount() > 0
				? cost.divide(BigDecimal.valueOf(outreach.successfulOutreachCount()), 4, RoundingMode.HALF_UP)
				: null;
		var explanation = hasCost
				? "模型调用成本来自 model_call 真实单币种记录；因尚未配置人工工时基线与收益归因参数，节省工时与 ROI 显示为待配置，不编造估算值。"
				: "当前周期模型调用记录未采集单价成本，且未配置人工工时基线与收益归因参数；为保证数据真实性，成本、节省工时与 ROI 均如实标记为暂无可靠数据/待配置。";
		return new AnalyticsOverviewResponse.EfficiencyMetrics(
				cost,
				currency,
				hasCost ? "MEASURED" : "UNAVAILABLE",
				costByCurrency,
				costPerRun,
				costPerOutreach,
				null,
				"NOT_CONFIGURED",
				null,
				"NOT_CONFIGURED",
				explanation);
	}

	private static String formatEfficiencyCost(AnalyticsOverviewResponse.EfficiencyMetrics eff) {
		if ("MULTI_CURRENCY".equals(eff.costStatus()) && eff.costByCurrency() != null && !eff.costByCurrency().isEmpty()) {
			return eff.costByCurrency().stream()
					.map(c -> c.amount().toPlainString() + " " + c.currency())
					.reduce((a, b) -> a + " ; " + b)
					.orElse("多币种分项");
		}
		if (eff.modelCostAmount() == null) {
			return "暂无可靠数据";
		}
		return eff.modelCostAmount().toPlainString() + (eff.costCurrency() == null ? "" : " " + eff.costCurrency());
	}

	private QueryScope resolveScope(
			AuthPrincipal actor,
			AnalyticsRangePreset rawPreset,
			LocalDate startDate,
			LocalDate endDate,
			UUID requestedOwnerId,
			String rawCurrency) {
		var orgId = BusinessAccess.organizationId(actor);
		UUID effectiveOwnerId;
		if (canViewAllOwners(actor)) {
			if (requestedOwnerId != null && analyticsMapper.countActiveMember(orgId, requestedOwnerId) == 0) {
				throw new AccessDeniedException("无权查看该负责人或该成员不属于当前组织");
			}
			effectiveOwnerId = requestedOwnerId;
		}
		else {
			if (requestedOwnerId != null && !requestedOwnerId.equals(actor.memberId())) {
				throw new AccessDeniedException("当前角色仅可查看本人的效果分析数据");
			}
			effectiveOwnerId = actor.memberId();
		}

		var zoneId = resolveZone(orgId);
		var today = LocalDate.now(clock.withZone(zoneId));
		var preset = rawPreset == null ? AnalyticsRangePreset.LAST_30_DAYS : rawPreset;
		LocalDate resolvedStart;
		LocalDate resolvedEnd;
		switch (preset) {
			case TODAY -> {
				resolvedStart = today;
				resolvedEnd = today;
			}
			case LAST_7_DAYS -> {
				resolvedStart = today.minusDays(6);
				resolvedEnd = today;
			}
			case LAST_30_DAYS -> {
				resolvedStart = today.minusDays(29);
				resolvedEnd = today;
			}
			case THIS_MONTH -> {
				var ym = YearMonth.from(today);
				resolvedStart = ym.atDay(1);
				resolvedEnd = today;
			}
			case THIS_QUARTER -> {
				int startMonth = ((today.getMonthValue() - 1) / 3) * 3 + 1;
				resolvedStart = LocalDate.of(today.getYear(), startMonth, 1);
				resolvedEnd = today;
			}
			case CUSTOM -> {
				if (startDate == null || endDate == null || endDate.isBefore(startDate)) {
					throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "自定义时间区间必须包含有效的开始与结束日期");
				}
				if (ChronoUnit.DAYS.between(startDate, endDate) > MAX_RANGE_DAYS) {
					throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "自定义时间区间最长不超过 366 天");
				}
				resolvedStart = startDate;
				resolvedEnd = endDate;
			}
			default -> {
				resolvedStart = today.minusDays(29);
				resolvedEnd = today;
			}
		}

		return new QueryScope(
				orgId,
				effectiveOwnerId,
				preset,
				resolvedStart,
				resolvedEnd,
				today,
				resolvedStart.atStartOfDay(zoneId).toInstant(),
				resolvedEnd.plusDays(1).atStartOfDay(zoneId).toInstant(),
				zoneId,
				normalizeCurrency(rawCurrency));
	}

	private ZoneId resolveZone(UUID organizationId) {
		var tz = analyticsMapper.selectOrganizationTimezone(organizationId);
		if (!StringUtils.hasText(tz)) {
			return DEFAULT_ZONE;
		}
		try {
			return ZoneId.of(tz.strip());
		}
		catch (DateTimeException ignored) {
			return DEFAULT_ZONE;
		}
	}

	private static String normalizeCurrency(String raw) {
		if (!StringUtils.hasText(raw)) {
			return "CNY";
		}
		var normalized = raw.strip().toUpperCase(Locale.ROOT);
		if (!normalized.matches("^[A-Z]{3}$")) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "币种格式必须为 3 位大写字母，例如 CNY");
		}
		return normalized;
	}

	private static String normalizeFunnelStage(String raw) {
		if (!StringUtils.hasText(raw)) {
			return "IDENTIFIED";
		}
		var upper = raw.strip().toUpperCase(Locale.ROOT);
		return switch (upper) {
			case "IDENTIFIED", "SUGGESTED", "APPROVED", "SENT", "REPLIED" -> upper;
			default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "不支持的漏斗阶段：" + raw);
		};
	}

	private static AnalyticsFunnelDetailResponse toFunnelDetail(AnalyticsFunnelDetailRow r) {
		return new AnalyticsFunnelDetailResponse(
				r.runId(), r.customerId(), r.customerName(), r.ownerMemberId(), r.ownerName(),
				r.actionRequestId(), r.actionType(), r.approvalId(), r.approvalStatus(), r.approvedAt(),
				r.mailMessageId(), r.mailSubject(), r.sentAt(), r.repliedAt(), r.occurredAt());
	}

	private static boolean canViewAllOwners(AuthPrincipal actor) {
		return actor != null && actor.role() != null
				&& List.of("OWNER", "ADMIN", "MANAGER", "VIEWER").contains(actor.role());
	}

	private static AnalyticsSalesRow defaultSales(AnalyticsSalesRow row) {
		return row != null ? row : new AnalyticsSalesRow(0, 0, 0, BigDecimal.ZERO, 0, 0, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);
	}

	private static AnalyticsAiRow defaultAi(AnalyticsAiRow row) {
		return row != null ? row : new AnalyticsAiRow(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, null, null, null, 0);
	}

	private static AnalyticsOutreachRow defaultOutreach(AnalyticsOutreachRow row) {
		return row != null ? row : new AnalyticsOutreachRow(0, 0, 0, 0, 0);
	}

	private static BigDecimal scaleMoney(BigDecimal value) {
		return value == null ? BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP) : value.setScale(2, RoundingMode.HALF_UP);
	}

	private static BigDecimal ratePercent(long numerator, long denominator) {
		if (denominator <= 0) {
			return null;
		}
		return BigDecimal.valueOf(numerator).multiply(HUNDRED)
				.divide(BigDecimal.valueOf(denominator), 2, RoundingMode.HALF_UP);
	}

	private static String formatPercent(BigDecimal value) {
		return value == null ? "—" : value.setScale(2, RoundingMode.HALF_UP).toPlainString() + "%";
	}

	private record QueryScope(
			UUID organizationId,
			UUID effectiveOwnerId,
			AnalyticsRangePreset preset,
			LocalDate startDate,
			LocalDate endDate,
			LocalDate today,
			Instant startInstant,
			Instant endInstant,
			ZoneId zoneId,
			String currency) {
	}
}
