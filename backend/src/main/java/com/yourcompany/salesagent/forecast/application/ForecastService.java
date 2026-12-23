package com.yourcompany.salesagent.forecast.application;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import org.apache.ibatis.exceptions.PersistenceException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yourcompany.salesagent.audit.application.AuditLogCommand;
import com.yourcompany.salesagent.audit.application.AuditLogService;
import com.yourcompany.salesagent.auth.security.AuthPrincipal;
import com.yourcompany.salesagent.auth.security.BusinessAccess;
import com.yourcompany.salesagent.forecast.api.ForecastOpportunityResponse;
import com.yourcompany.salesagent.forecast.api.ForecastOwnerRowResponse;
import com.yourcompany.salesagent.forecast.api.ForecastPeriodType;
import com.yourcompany.salesagent.forecast.api.ForecastSummaryResponse;
import com.yourcompany.salesagent.forecast.api.SalesTargetResponse;
import com.yourcompany.salesagent.forecast.api.SalesTargetUpsertRequest;
import com.yourcompany.salesagent.forecast.infrastructure.ForecastAggregateRow;
import com.yourcompany.salesagent.forecast.infrastructure.ForecastMapper;
import com.yourcompany.salesagent.forecast.infrastructure.ForecastOpportunityRow;
import com.yourcompany.salesagent.forecast.infrastructure.ForecastOwnerAggregateRow;
import com.yourcompany.salesagent.forecast.infrastructure.SalesTargetRow;
import com.yourcompany.salesagent.shared.spreadsheet.ExportAuditSupport;
import com.yourcompany.salesagent.shared.spreadsheet.SpreadsheetCodec;

@Service
public class ForecastService {

	public static final String COVERAGE_FORMULA = "未关闭有效管道总金额 / 剩余实际目标缺口（销售目标 - 已赢单金额）；目标未设置或已达成时不计算倍率";
	private static final Logger LOGGER = LoggerFactory.getLogger(ForecastService.class);
	private static final ZoneId DEFAULT_ZONE = ZoneId.of("Asia/Shanghai");
	private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
	private static final int EXPORT_BATCH_SIZE = 500;

	private final ForecastMapper forecastMapper;
	private final AuditLogService auditLogService;
	private final Clock clock;
	private final TransactionTemplate exportSnapshotTransactions;

	@Autowired
	public ForecastService(
			ForecastMapper forecastMapper,
			AuditLogService auditLogService,
			Clock clock,
			PlatformTransactionManager transactionManager) {
		this.forecastMapper = forecastMapper;
		this.auditLogService = auditLogService;
		this.clock = clock;
		if (transactionManager != null) {
			var template = new TransactionTemplate(transactionManager);
			template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
			template.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
			template.setReadOnly(true);
			this.exportSnapshotTransactions = template;
		}
		else {
			this.exportSnapshotTransactions = null;
		}
	}

	public ForecastService(ForecastMapper forecastMapper, AuditLogService auditLogService, Clock clock) {
		this(forecastMapper, auditLogService, clock, null);
	}

	@Transactional(readOnly = true)
	public ForecastSummaryResponse getSummary(
			AuthPrincipal actor,
			ForecastPeriodType periodType,
			String periodKey,
			LocalDate startDate,
			LocalDate endDate,
			UUID requestedOwnerId,
			String rawCurrency) {
		var scope = resolveQueryScope(actor, periodType, periodKey, startDate, endDate, requestedOwnerId, rawCurrency);
		return loadSummary(actor, scope);
	}

	private ForecastSummaryResponse loadSummary(AuthPrincipal actor, QueryScope scope) {
		var agg = defaultAggregate(forecastMapper.selectSummary(
				scope.organizationId(),
				scope.effectiveOwnerId(),
				scope.currency(),
				scope.startDate(),
				scope.endDate(),
				scope.startInstant(),
				scope.endInstant()));
		var availableCurrencies = forecastMapper.selectAvailableCurrencies(scope.organizationId(), scope.effectiveOwnerId());
		if (availableCurrencies == null || availableCurrencies.isEmpty()) {
			availableCurrencies = List.of(scope.currency());
		}

		var targetInfo = resolveTarget(scope);
		var won = scaleMoney(agg.wonAmount());
		var commit = scaleMoney(agg.commitAmount());
		var bestCase = scaleMoney(agg.bestCaseAmount());
		var openPipeline = scaleMoney(agg.openPipelineAmount());
		var weighted = scaleMoney(agg.weightedPipelineAmount());
		var lost = scaleMoney(agg.lostAmount());

		var target = targetInfo.amount();
		var actualAttainment = percent(won, target);
		var forecastAttainment = percent(won.add(commit), target);
		var remainingGap = target == null ? null : target.subtract(won).setScale(2, RoundingMode.HALF_UP);
		var forecastGap = target == null ? null : target.subtract(won.add(commit)).setScale(2, RoundingMode.HALF_UP);
		var coverage = coverageRatio(openPipeline, remainingGap);

		var targetPeriodType = scope.periodType() == ForecastPeriodType.CUSTOM
				? ForecastPeriodType.QUARTER
				: scope.periodType();
		var targetPeriodKey = scope.periodType() == ForecastPeriodType.CUSTOM
				? resolvePeriodKey(ForecastPeriodType.QUARTER, null, LocalDate.now(clock.withZone(scope.zoneId())))
				: scope.periodKey();

		return new ForecastSummaryResponse(
				scope.periodType().name(),
				scope.periodKey(),
				targetPeriodType.name(),
				targetPeriodKey,
				scope.startDate(),
				scope.endDate(),
				scope.zoneId().getId(),
				scope.currency(),
				availableCurrencies,
				agg.excludedOtherCurrencyCount(),
				target,
				targetInfo.source(),
				won,
				commit,
				bestCase,
				openPipeline,
				weighted,
				lost,
				actualAttainment,
				forecastAttainment,
				remainingGap,
				forecastGap,
				coverage,
				COVERAGE_FORMULA,
				agg.missingCloseDateOpenCount(),
				agg.missingWonDateCount(),
				agg.missingCurrencyCount(),
				BusinessAccess.isManager(actor),
				canViewAllOwners(actor),
				clock.instant());
	}

	@Transactional(readOnly = true)
	public List<ForecastOwnerRowResponse> getOwners(
			AuthPrincipal actor,
			ForecastPeriodType periodType,
			String periodKey,
			LocalDate startDate,
			LocalDate endDate,
			UUID requestedOwnerId,
			String rawCurrency) {
		var scope = resolveQueryScope(actor, periodType, periodKey, startDate, endDate, requestedOwnerId, rawCurrency);
		return loadOwners(scope);
	}

	private List<ForecastOwnerRowResponse> loadOwners(QueryScope scope) {
		var aggregates = forecastMapper.selectOwnerAggregates(
				scope.organizationId(),
				scope.effectiveOwnerId(),
				scope.currency(),
				scope.startDate(),
				scope.endDate(),
				scope.startInstant(),
				scope.endInstant());
		var targets = scope.periodType() == ForecastPeriodType.CUSTOM
				? List.<SalesTargetRow>of()
				: forecastMapper.selectTargets(scope.organizationId(), scope.periodType().name(), scope.periodKey(), scope.currency());

		Map<UUID, SalesTargetRow> ownerTargets = new LinkedHashMap<>();
		for (var target : targets) {
			if ("OWNER".equals(target.scopeType()) && target.ownerMemberId() != null) {
				if (scope.effectiveOwnerId() == null || scope.effectiveOwnerId().equals(target.ownerMemberId())) {
					ownerTargets.put(target.ownerMemberId(), target);
				}
			}
		}

		Map<UUID, ForecastOwnerAggregateRow> byOwner = new LinkedHashMap<>();
		var result = new ArrayList<ForecastOwnerRowResponse>();
		for (var row : aggregates) {
			if (row.ownerMemberId() != null) {
				byOwner.put(row.ownerMemberId(), row);
			}
			var targetRow = row.ownerMemberId() == null ? null : ownerTargets.get(row.ownerMemberId());
			result.add(toOwnerResponse(row.ownerMemberId(), row.ownerName(), targetRow == null ? null : targetRow.targetAmount(), row));
		}
		// 已配置个人目标但本周期尚无商机的成员也应展示，方便发现 0 进度风险
		for (var entry : ownerTargets.entrySet()) {
			if (!byOwner.containsKey(entry.getKey())) {
				var targetRow = entry.getValue();
				result.add(toOwnerResponse(
						entry.getKey(),
						StringUtils.hasText(targetRow.ownerName()) ? targetRow.ownerName() : "成员",
						targetRow.targetAmount(),
						null));
			}
		}
		return result;
	}

	@Transactional(readOnly = true)
	public IPage<ForecastOpportunityResponse> getOpportunities(
			AuthPrincipal actor,
			ForecastPeriodType periodType,
			String periodKey,
			LocalDate startDate,
			LocalDate endDate,
			UUID requestedOwnerId,
			String rawCurrency,
			String rawBucket,
			int page,
			int size) {
		var scope = resolveQueryScope(actor, periodType, periodKey, startDate, endDate, requestedOwnerId, rawCurrency);
		var bucket = normalizeBucket(rawBucket);
		var rows = forecastMapper.selectOpportunities(
				Page.of(page + 1L, size),
				scope.organizationId(),
				scope.effectiveOwnerId(),
				scope.currency(),
				bucket,
				scope.startDate(),
				scope.endDate(),
				scope.startInstant(),
				scope.endInstant());
		var records = rows.getRecords().stream().map(ForecastService::toOpportunityResponse).toList();
		return new Page<ForecastOpportunityResponse>(rows.getCurrent(), rows.getSize(), rows.getTotal()).setRecords(records);
	}

	@Transactional(readOnly = true)
	public List<SalesTargetResponse> listTargets(
			AuthPrincipal actor,
			ForecastPeriodType periodType,
			String periodKey,
			String rawCurrency) {
		var orgId = BusinessAccess.organizationId(actor);
		var zoneId = resolveZone(orgId);
		var resolvedPeriodType = periodType == null || periodType == ForecastPeriodType.CUSTOM
				? ForecastPeriodType.QUARTER
				: periodType;
		var resolvedKey = resolvePeriodKey(resolvedPeriodType, periodKey, LocalDate.now(clock.withZone(zoneId)));
		var currency = normalizeCurrency(rawCurrency);
		var allTargets = forecastMapper.selectTargets(orgId, resolvedPeriodType.name(), resolvedKey, currency);
		if (!canViewAllOwners(actor)) {
			return allTargets.stream()
					.filter(row -> "OWNER".equals(row.scopeType()) && actor.memberId().equals(row.ownerMemberId()))
					.map(ForecastService::toTargetResponse)
					.toList();
		}
		return allTargets.stream().map(ForecastService::toTargetResponse).toList();
	}

	@Transactional
	public SalesTargetResponse upsertTarget(AuthPrincipal actor, SalesTargetUpsertRequest request) {
		BusinessAccess.requireManager(actor);
		var orgId = actor.organizationId();
		var scopeType = request.scopeType().strip().toUpperCase(Locale.ROOT);
		var ownerId = "TEAM".equals(scopeType) ? null : request.ownerMemberId();
		if ("OWNER".equals(scopeType)) {
			if (ownerId == null) {
				throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "个人目标必须指定销售负责人");
			}
			if (forecastMapper.countActiveMember(orgId, ownerId) == 0) {
				throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "负责人不属于当前组织或账号已停用");
			}
		}
		var periodType = ForecastPeriodType.valueOf(request.periodType().strip().toUpperCase(Locale.ROOT));
		var bounds = parseStandardPeriodKey(periodType, request.periodKey());
		var currency = normalizeCurrency(request.currency());
		var amount = request.targetAmount().setScale(2, RoundingMode.HALF_UP);
		var now = clock.instant();

		var existing = forecastMapper.selectTargetByUniqueKey(orgId, scopeType, ownerId, periodType.name(), bounds.periodKey(), currency);
		UUID targetId;
		String auditAction;
		BigDecimal previousAmount = null;
		if (existing == null) {
			if (request.version() != null) {
				throw new OptimisticLockingFailureException("销售目标记录不存在或版本已失效，请刷新后重试");
			}
			targetId = UUID.randomUUID();
			auditAction = "SALES_TARGET_CREATE";
			try {
				forecastMapper.insertTarget(
						targetId, orgId, scopeType, ownerId,
						periodType.name(), bounds.periodKey(), bounds.startDate(), bounds.endDate(),
						amount, currency, actor.memberId(), now);
			}
			catch (DataIntegrityViolationException | PersistenceException conflictError) {
				if (isUniqueConstraintViolation(conflictError)) {
					throw new OptimisticLockingFailureException("该周期销售目标刚被其他成员并发创建，请刷新核对最新金额后再修改", conflictError);
				}
				throw conflictError;
			}
		}
		else {
			if (request.version() == null) {
				throw new OptimisticLockingFailureException("该周期销售目标已由其他成员创建，请刷新核对最新金额后再修改");
			}
			if (!request.version().equals(existing.version())) {
				throw new OptimisticLockingFailureException("销售目标已被其他成员修改，请刷新后重试");
			}
			targetId = existing.id();
			auditAction = "SALES_TARGET_UPDATE";
			previousAmount = existing.targetAmount();
			int updated = forecastMapper.updateTarget(orgId, targetId, amount, actor.memberId(), request.version(), now);
			if (updated == 0) {
				throw new OptimisticLockingFailureException("销售目标已被其他成员修改，请刷新后重试");
			}
		}

		var saved = forecastMapper.selectTargetByUniqueKey(orgId, scopeType, ownerId, periodType.name(), bounds.periodKey(), currency);
		var auditMeta = new LinkedHashMap<String, Object>();
		auditMeta.put("scopeType", scopeType);
		if (ownerId != null) auditMeta.put("ownerMemberId", ownerId.toString());
		auditMeta.put("periodType", periodType.name());
		auditMeta.put("periodKey", bounds.periodKey());
		auditMeta.put("currency", currency);
		auditMeta.put("targetAmount", amount);
		if (previousAmount != null) auditMeta.put("previousTargetAmount", previousAmount);
		auditLogService.record(new AuditLogCommand(
				orgId, actor.memberId(), actor.email(), auditAction, "SALES_TARGET",
				targetId.toString(), "SUCCEEDED", null, null, null, auditMeta, now));
		return toTargetResponse(saved);
	}

	public StreamingExport prepareForecastExport(
			AuthPrincipal actor,
			ForecastPeriodType periodType,
			String periodKey,
			LocalDate startDate,
			LocalDate endDate,
			UUID requestedOwnerId,
			String rawCurrency,
			String rawFormat) {
		return prepareForecastExport(actor, periodType, periodKey, startDate, endDate, requestedOwnerId, rawCurrency, "ALL", rawFormat);
	}

	public StreamingExport prepareForecastExport(
			AuthPrincipal actor,
			ForecastPeriodType periodType,
			String periodKey,
			LocalDate startDate,
			LocalDate endDate,
			UUID requestedOwnerId,
			String rawCurrency,
			String rawBucket,
			String rawFormat) {
		var scope = resolveQueryScope(actor, periodType, periodKey, startDate, endDate, requestedOwnerId, rawCurrency);
		var bucket = normalizeBucket(rawBucket);
		var bucketLabel = bucketLabel(bucket);
		long estimatedOpportunities = forecastMapper.countOpportunitiesForExport(
				scope.organizationId(),
				scope.effectiveOwnerId(),
				scope.currency(),
				bucket,
				scope.startDate(),
				scope.endDate(),
				scope.startInstant(),
				scope.endInstant());

		var now = clock.instant();
		var exportId = UUID.randomUUID().toString();
		var stamp = DateTimeFormatter.ofPattern("yyyyMMdd").format(now.atZone(scope.zoneId()));
		var exportedAtText = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").format(now.atZone(scope.zoneId()));
		boolean csv = "csv".equalsIgnoreCase(rawFormat);
		String formatName = csv ? "csv" : "xlsx";
		boolean filteredBucket = !"ALL".equals(bucket);
		String scopeFilterNote = (scope.effectiveOwnerId() == null ? "全部授权负责人" : "指定负责人")
				+ " · 商机分桶：" + bucketLabel;

		var summaryHeaders = List.of("统计项", "数值", "说明");
		var ownerHeaders = List.of("销售负责人", "目标金额", "已赢单", "承诺金额", "最佳情况", "未关闭管道", "加权管道", "实际完成率", "预测完成率", "剩余缺口", "商机数");
		var oppHeaders = List.of("商机名称", "客户名称", "负责人", "阶段", "状态", "预测分类", "金额", "币种", "成交概率(%)", "加权金额", "预计成交日", "实际成交时间");

		var safeKey = scope.periodKey().replaceAll("[^0-9A-Za-z_-]", "");
		var fileSuffix = filteredBucket ? "_" + bucket : "";
		var filename = "销售预测_" + safeKey + fileSuffix + "_" + stamp + (csv ? ".csv" : ".xlsx");
		var mediaType = csv
				? "text/csv;charset=UTF-8"
				: "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
		var contentScope = csv
				? "CSV：" + scopeFilterNote
				: "XLSX：包含销售预测汇总、团队成员预测及" + scopeFilterNote + "商机明细三个工作表";

		var startMeta = new LinkedHashMap<String, Object>();
		startMeta.put("exportId", exportId);
		startMeta.put("format", formatName);
		startMeta.put("currency", scope.currency());
		startMeta.put("bucket", bucket);
		if (scope.effectiveOwnerId() != null) {
			startMeta.put("ownerId", scope.effectiveOwnerId().toString());
		}
		startMeta.put("estimatedRowCount", estimatedOpportunities);
		startMeta.put("truncated", false);
		ExportAuditSupport.recordSafely(auditLogService, LOGGER, new AuditLogCommand(
				scope.organizationId(), actor.memberId(), actor.email(),
				"FORECAST_EXPORT", "FORECAST", scope.periodKey(), "STARTED",
				null, null, null,
				startMeta,
				now));

		StreamingResponseBody body = out -> {
			var writtenRows = new AtomicLong(0L);
			var snapshotOppCount = new AtomicLong(estimatedOpportunities);
			try {
				// 汇总、团队成员预测、预计行数与商机明细全部放入同一个 REPEATABLE_READ 只读快照事务中读取，防止跨表撕裂
				runInExportSnapshot(() -> {
					try {
						if (csv) {
							long count = forecastMapper.countOpportunitiesForExport(
									scope.organizationId(),
									scope.effectiveOwnerId(),
									scope.currency(),
									bucket,
									scope.startDate(),
									scope.endDate(),
									scope.startInstant(),
									scope.endInstant());
							snapshotOppCount.set(count);
							SpreadsheetCodec.writeCsvStream(out, oppHeaders, rowConsumer ->
									streamOpportunities(scope, bucket, rowConsumer, writtenRows));
						}
						else {
							var summary = loadSummary(actor, scope);
							var owners = loadOwners(scope);
							long count = forecastMapper.countOpportunitiesForExport(
									scope.organizationId(),
									scope.effectiveOwnerId(),
									scope.currency(),
									bucket,
									scope.startDate(),
									scope.endDate(),
									scope.startInstant(),
									scope.endInstant());
							snapshotOppCount.set(count);
							var summaryRows = buildExportSummaryRows(summary, exportedAtText, scope, bucketLabel, scopeFilterNote, count);
							var ownerRows = buildExportOwnerRows(owners);
							SpreadsheetCodec.writeXlsxStream(out, List.of(
									SpreadsheetCodec.StreamingSheet.ofStatic("销售预测汇总", summaryHeaders, summaryRows),
									SpreadsheetCodec.StreamingSheet.ofStatic("团队成员预测", ownerHeaders, ownerRows),
									new SpreadsheetCodec.StreamingSheet("商机明细", oppHeaders, rowConsumer ->
											streamOpportunities(scope, bucket, rowConsumer, writtenRows))));
						}
						out.flush();
					}
					catch (IOException ioError) {
						throw new UncheckedIOException(ioError);
					}
				});
			}
			catch (Throwable rawError) {
				Throwable error = rawError instanceof UncheckedIOException wrapped && wrapped.getCause() != null
						? wrapped.getCause()
						: rawError;
				String result = ExportAuditSupport.isClientDisconnect(error) ? "INTERRUPTED" : "FAILED";
				var failMeta = new LinkedHashMap<String, Object>();
				failMeta.put("exportId", exportId);
				failMeta.put("format", formatName);
				failMeta.put("currency", scope.currency());
				failMeta.put("bucket", bucket);
				if (scope.effectiveOwnerId() != null) {
					failMeta.put("ownerId", scope.effectiveOwnerId().toString());
				}
				failMeta.put("estimatedRowCount", snapshotOppCount.get());
				failMeta.put("writtenRows", writtenRows.get());
				failMeta.put("truncated", false);
				failMeta.put("reason", ExportAuditSupport.truncateReason(error, 300));
				ExportAuditSupport.recordSafely(auditLogService, LOGGER, new AuditLogCommand(
						scope.organizationId(), actor.memberId(), actor.email(),
						"FORECAST_EXPORT", "FORECAST", scope.periodKey(), result,
						null, null, null,
						failMeta,
						clock.instant()));
				if (error instanceof IOException ioError) {
					throw ioError;
				}
				if (error instanceof RuntimeException runtimeError) {
					throw runtimeError;
				}
				if (error instanceof Error fatalError) {
					throw fatalError;
				}
				throw new IllegalStateException("导出销售预测失败", error);
			}

			var successMeta = new LinkedHashMap<String, Object>();
			successMeta.put("exportId", exportId);
			successMeta.put("format", formatName);
			successMeta.put("currency", scope.currency());
			successMeta.put("bucket", bucket);
			if (scope.effectiveOwnerId() != null) {
				successMeta.put("ownerId", scope.effectiveOwnerId().toString());
			}
			successMeta.put("estimatedRowCount", snapshotOppCount.get());
			successMeta.put("rowCount", writtenRows.get());
			successMeta.put("writtenRows", writtenRows.get());
			successMeta.put("truncated", false);
			ExportAuditSupport.recordSafely(auditLogService, LOGGER, new AuditLogCommand(
					scope.organizationId(), actor.memberId(), actor.email(),
					"FORECAST_EXPORT", "FORECAST", scope.periodKey(), "SUCCEEDED",
					null, null, null,
					successMeta,
					clock.instant()));
		};

		return new StreamingExport(filename, mediaType, estimatedOpportunities, false, contentScope, body);
	}

	private static List<List<String>> buildExportSummaryRows(
			ForecastSummaryResponse summary,
			String exportedAtText,
			QueryScope scope,
			String bucketLabel,
			String scopeFilterNote,
			long opportunityCount) {
		var summaryRows = new ArrayList<List<String>>();
		summaryRows.add(List.of("导出时间", exportedAtText + " (" + scope.zoneId().getId() + ")", "服务器实时聚合"));
		summaryRows.add(List.of("统计周期", summary.periodKey() + "（" + summary.startDate() + " ~ " + summary.endDate() + "）", summary.periodType()));
		summaryRows.add(List.of("统计币种", summary.currency(), summary.excludedOtherCurrencyCount() > 0 ? "已排除其他币种商机 " + summary.excludedOtherCurrencyCount() + " 条" : "单一币种"));
		summaryRows.add(List.of("商机明细筛选口径", bucketLabel, scopeFilterNote));
		summaryRows.add(List.of("预计导出商机数", String.valueOf(opportunityCount), "基于一致性快照完整流式导出，无截断"));
		summaryRows.add(List.of("销售目标", formatAmountOrUnset(summary.targetAmount()), summary.targetSource()));
		summaryRows.add(List.of("已赢单金额", formatMoney(summary.wonAmount()), "周期内进入 WON 状态的有效商机"));
		summaryRows.add(List.of("承诺金额 (COMMIT)", formatMoney(summary.commitAmount()), "预计成交在周期内且未关闭的 COMMIT 商机"));
		summaryRows.add(List.of("最佳情况 (BEST_CASE+COMMIT)", formatMoney(summary.bestCaseAmount()), "包含 COMMIT 与 BEST_CASE 未关闭商机"));
		summaryRows.add(List.of("加权销售管道", formatMoney(summary.weightedPipelineAmount()), "SUM(金额 × 概率 / 100)"));
		summaryRows.add(List.of("实际目标完成率", formatPercent(summary.actualAttainmentRate()), "已赢单金额 / 销售目标"));
		summaryRows.add(List.of("预测目标完成率", formatPercent(summary.forecastAttainmentRate()), "(已赢单 + 承诺) / 销售目标"));
		summaryRows.add(List.of("剩余实际目标缺口", formatAmountOrUnset(summary.remainingTargetGap()), "销售目标 - 已赢单金额"));
		summaryRows.add(List.of("管道覆盖率", summary.pipelineCoverageRatio() == null ? "不适用" : summary.pipelineCoverageRatio() + "x", summary.pipelineCoverageFormula()));
		return summaryRows;
	}

	private static List<List<String>> buildExportOwnerRows(List<ForecastOwnerRowResponse> owners) {
		return owners.stream().map(o -> List.of(
				o.ownerName(),
				formatAmountOrUnset(o.targetAmount()),
				formatMoney(o.wonAmount()),
				formatMoney(o.commitAmount()),
				formatMoney(o.bestCaseAmount()),
				formatMoney(o.openPipelineAmount()),
				formatMoney(o.weightedPipelineAmount()),
				formatPercent(o.actualAttainmentRate()),
				formatPercent(o.forecastAttainmentRate()),
				formatAmountOrUnset(o.remainingTargetGap()),
				String.valueOf(o.opportunityCount()))).toList();
	}

	private void runInExportSnapshot(Runnable task) {
		if (exportSnapshotTransactions != null) {
			exportSnapshotTransactions.executeWithoutResult(tx -> task.run());
		}
		else {
			task.run();
		}
	}

	private void streamOpportunities(
			QueryScope scope,
			String bucket,
			java.util.function.Consumer<List<String>> rowConsumer,
			AtomicLong writtenRows) {
		var timeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
		int offset = 0;
		while (true) {
			var batch = forecastMapper.selectOpportunitiesForExport(
					scope.organizationId(),
					scope.effectiveOwnerId(),
					scope.currency(),
					bucket,
					scope.startDate(),
					scope.endDate(),
					scope.startInstant(),
					scope.endInstant(),
					EXPORT_BATCH_SIZE,
					offset);
			if (batch == null || batch.isEmpty()) {
				break;
			}
			for (var raw : batch) {
				var o = toOpportunityResponse(raw);
				rowConsumer.accept(List.of(
						o.name(),
						o.company(),
						o.ownerName(),
						o.stage(),
						o.status(),
						o.forecastCategory(),
						formatMoney(o.amount()),
						o.currency(),
						String.valueOf(o.probability()),
						formatMoney(o.weightedAmount()),
						o.expectedCloseDate() == null ? "" : o.expectedCloseDate().toString(),
						o.closedAt() == null ? "" : timeFormatter.format(o.closedAt().atZone(scope.zoneId()))));
				writtenRows.incrementAndGet();
			}
			if (batch.size() < EXPORT_BATCH_SIZE) {
				break;
			}
			offset += batch.size();
		}
	}

	public ExportArtifact exportForecast(
			AuthPrincipal actor,
			ForecastPeriodType periodType,
			String periodKey,
			LocalDate startDate,
			LocalDate endDate,
			UUID requestedOwnerId,
			String rawCurrency,
			String rawFormat) {
		return exportForecast(actor, periodType, periodKey, startDate, endDate, requestedOwnerId, rawCurrency, "ALL", rawFormat);
	}

	public ExportArtifact exportForecast(
			AuthPrincipal actor,
			ForecastPeriodType periodType,
			String periodKey,
			LocalDate startDate,
			LocalDate endDate,
			UUID requestedOwnerId,
			String rawCurrency,
			String rawBucket,
			String rawFormat) {
		var streaming = prepareForecastExport(actor, periodType, periodKey, startDate, endDate, requestedOwnerId, rawCurrency, rawBucket, rawFormat);
		try (var baos = new ByteArrayOutputStream()) {
			streaming.body().writeTo(baos);
			return new ExportArtifact(streaming.filename(), streaming.mediaType(), baos.toByteArray());
		}
		catch (java.io.IOException exception) {
			throw new IllegalStateException("导出销售预测失败", exception);
		}
	}

	private TargetResolution resolveTarget(QueryScope scope) {
		if (scope.periodType() == ForecastPeriodType.CUSTOM) {
			return new TargetResolution(null, "CUSTOM_PERIOD_UNSET");
		}
		var targets = forecastMapper.selectTargets(scope.organizationId(), scope.periodType().name(), scope.periodKey(), scope.currency());
		if (scope.effectiveOwnerId() != null) {
			for (var t : targets) {
				if ("OWNER".equals(t.scopeType()) && scope.effectiveOwnerId().equals(t.ownerMemberId())) {
					return new TargetResolution(scaleMoney(t.targetAmount()), "OWNER_CONFIGURED");
				}
			}
			return new TargetResolution(null, "UNSET");
		}
		// 团队范围：优先采用显式 TEAM 目标；若未配置 TEAM 目标，则按全部 OWNER 目标汇总，绝不重复叠加。
		for (var t : targets) {
			if ("TEAM".equals(t.scopeType())) {
				return new TargetResolution(scaleMoney(t.targetAmount()), "TEAM_CONFIGURED");
			}
		}
		var ownerSum = BigDecimal.ZERO;
		int ownerCount = 0;
		for (var t : targets) {
			if ("OWNER".equals(t.scopeType()) && t.targetAmount() != null) {
				ownerSum = ownerSum.add(t.targetAmount());
				ownerCount++;
			}
		}
		if (ownerCount > 0) {
			return new TargetResolution(scaleMoney(ownerSum), "SUM_OF_OWNERS");
		}
		return new TargetResolution(null, "UNSET");
	}

	private QueryScope resolveQueryScope(
			AuthPrincipal actor,
			ForecastPeriodType rawPeriodType,
			String rawPeriodKey,
			LocalDate startDate,
			LocalDate endDate,
			UUID requestedOwnerId,
			String rawCurrency) {
		var orgId = BusinessAccess.organizationId(actor);
		UUID effectiveOwnerId;
		if (canViewAllOwners(actor)) {
			if (requestedOwnerId != null && forecastMapper.countActiveMember(orgId, requestedOwnerId) == 0) {
				throw new AccessDeniedException("无权查看该负责人或该成员不属于当前组织");
			}
			effectiveOwnerId = requestedOwnerId;
		}
		else {
			// 普通销售（SALES）仅可查看本人的预测数据，不可查看他人或全团队明细
			if (requestedOwnerId != null && !requestedOwnerId.equals(actor.memberId())) {
				throw new AccessDeniedException("当前角色仅可查看本人的销售预测数据");
			}
			effectiveOwnerId = actor.memberId();
		}

		var zoneId = resolveZone(orgId);
		var today = LocalDate.now(clock.withZone(zoneId));
		var periodType = rawPeriodType == null ? ForecastPeriodType.QUARTER : rawPeriodType;
		PeriodBounds bounds;
		if (periodType == ForecastPeriodType.CUSTOM) {
			if (startDate == null || endDate == null || endDate.isBefore(startDate)) {
				throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "自定义周期必须提供有效的开始日期和结束日期");
			}
			bounds = new PeriodBounds(startDate + "_" + endDate, startDate, endDate);
		}
		else {
			var key = resolvePeriodKey(periodType, rawPeriodKey, today);
			bounds = parseStandardPeriodKey(periodType, key);
		}
		var startInstant = bounds.startDate().atStartOfDay(zoneId).toInstant();
		var endInstant = bounds.endDate().plusDays(1).atStartOfDay(zoneId).toInstant();
		return new QueryScope(
				orgId,
				effectiveOwnerId,
				periodType,
				bounds.periodKey(),
				bounds.startDate(),
				bounds.endDate(),
				startInstant,
				endInstant,
				zoneId,
				normalizeCurrency(rawCurrency));
	}

	private ZoneId resolveZone(UUID organizationId) {
		var tz = forecastMapper.selectOrganizationTimezone(organizationId);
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

	private static boolean canViewAllOwners(AuthPrincipal actor) {
		return actor != null && actor.role() != null
				&& List.of("OWNER", "ADMIN", "MANAGER", "VIEWER").contains(actor.role());
	}

	static String resolvePeriodKey(ForecastPeriodType periodType, String rawPeriodKey, LocalDate today) {
		if (StringUtils.hasText(rawPeriodKey)) {
			return rawPeriodKey.strip().toUpperCase(Locale.ROOT);
		}
		return switch (periodType) {
			case MONTH -> String.format("%04d-%02d", today.getYear(), today.getMonthValue());
			case QUARTER -> String.format("%04d-Q%d", today.getYear(), (today.getMonthValue() - 1) / 3 + 1);
			case YEAR -> String.format("%04d", today.getYear());
			case CUSTOM -> today.toString();
		};
	}

	static PeriodBounds parseStandardPeriodKey(ForecastPeriodType periodType, String rawKey) {
		var key = rawKey == null ? "" : rawKey.strip().toUpperCase(Locale.ROOT);
		try {
			return switch (periodType) {
				case MONTH -> {
					var ym = YearMonth.parse(key);
					yield new PeriodBounds(ym.toString(), ym.atDay(1), ym.atEndOfMonth());
				}
				case QUARTER -> {
					var parts = key.split("-Q");
					if (parts.length != 2) {
						throw new IllegalArgumentException("bad quarter");
					}
					int year = Integer.parseInt(parts[0]);
					int quarter = Integer.parseInt(parts[1]);
					if (quarter < 1 || quarter > 4) {
						throw new IllegalArgumentException("bad quarter number");
					}
					int startMonth = (quarter - 1) * 3 + 1;
					var start = LocalDate.of(year, startMonth, 1);
					var end = YearMonth.of(year, startMonth + 2).atEndOfMonth();
					yield new PeriodBounds(String.format("%04d-Q%d", year, quarter), start, end);
				}
				case YEAR -> {
					int year = Integer.parseInt(key);
					if (year < 2000 || year > 2100) {
						throw new IllegalArgumentException("bad year");
					}
					yield new PeriodBounds(String.valueOf(year), LocalDate.of(year, 1, 1), LocalDate.of(year, 12, 31));
				}
				case CUSTOM -> throw new IllegalArgumentException("CUSTOM 不支持目标周期");
			};
		}
		catch (RuntimeException exception) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "目标周期格式不正确（例如 2026-12 / 2026-Q4 / 2026）");
		}
	}

	private static String normalizeCurrency(String rawCurrency) {
		if (!StringUtils.hasText(rawCurrency)) {
			return "CNY";
		}
		var normalized = rawCurrency.strip().toUpperCase(Locale.ROOT);
		if (!normalized.matches("^[A-Z]{3}$")) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "非法币种代码：" + rawCurrency);
		}
		return normalized;
	}

	private static String normalizeBucket(String rawBucket) {
		if (!StringUtils.hasText(rawBucket)) {
			return "ALL";
		}
		var normalized = rawBucket.strip().toUpperCase(Locale.ROOT);
		return switch (normalized) {
			case "WON", "COMMIT", "BEST_CASE", "PIPELINE", "OPEN", "LOST", "ALL" -> normalized;
			default -> "ALL";
		};
	}

	private static String bucketLabel(String bucket) {
		return switch (bucket) {
			case "WON" -> "已赢单";
			case "COMMIT" -> "承诺预测";
			case "BEST_CASE" -> "最佳情况（含承诺）";
			case "PIPELINE" -> "普通管道";
			case "OPEN" -> "全部未关闭管道";
			case "LOST" -> "已输单（不计入预测）";
			default -> "全部计入预测商机";
		};
	}

	private static boolean isUniqueConstraintViolation(Throwable error) {
		if (error instanceof DuplicateKeyException) {
			return true;
		}
		var current = error;
		int depth = 0;
		while (current != null && depth < 12) {
			if (current instanceof java.sql.SQLException sqlEx && "23505".equals(sqlEx.getSQLState())) {
				return true;
			}
			var message = current.getMessage();
			if (message != null) {
				var lower = message.toLowerCase(Locale.ROOT);
				if (lower.contains("uq_sales_target_") || lower.contains("duplicate key")) {
					return true;
				}
			}
			current = current.getCause();
			depth++;
		}
		return false;
	}

	private static ForecastAggregateRow defaultAggregate(ForecastAggregateRow row) {
		if (row != null) {
			return row;
		}
		return new ForecastAggregateRow(
				BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
				BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
				0, 0, 0, 0);
	}

	private static ForecastOwnerRowResponse toOwnerResponse(
			UUID ownerId,
			String ownerName,
			BigDecimal targetAmount,
			ForecastOwnerAggregateRow row) {
		var won = row == null ? BigDecimal.ZERO.setScale(2) : scaleMoney(row.wonAmount());
		var commit = row == null ? BigDecimal.ZERO.setScale(2) : scaleMoney(row.commitAmount());
		var bestCase = row == null ? BigDecimal.ZERO.setScale(2) : scaleMoney(row.bestCaseAmount());
		var openPipeline = row == null ? BigDecimal.ZERO.setScale(2) : scaleMoney(row.openPipelineAmount());
		var weighted = row == null ? BigDecimal.ZERO.setScale(2) : scaleMoney(row.weightedPipelineAmount());
		var target = targetAmount == null ? null : scaleMoney(targetAmount);
		var remainingGap = target == null ? null : target.subtract(won).setScale(2, RoundingMode.HALF_UP);
		var forecastGap = target == null ? null : target.subtract(won.add(commit)).setScale(2, RoundingMode.HALF_UP);
		return new ForecastOwnerRowResponse(
				ownerId,
				StringUtils.hasText(ownerName) ? ownerName : "未分配",
				target,
				target != null,
				won,
				commit,
				bestCase,
				openPipeline,
				weighted,
				percent(won, target),
				percent(won.add(commit), target),
				remainingGap,
				forecastGap,
				coverageRatio(openPipeline, remainingGap),
				row == null ? 0 : row.opportunityCount());
	}

	private static ForecastOpportunityResponse toOpportunityResponse(ForecastOpportunityRow row) {
		var amount = scaleMoney(row.amount());
		int probability = row.probability() == null ? 0 : row.probability();
		var weighted = "OPEN".equals(row.status())
				? amount.multiply(BigDecimal.valueOf(probability)).divide(HUNDRED, 2, RoundingMode.HALF_UP)
				: BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
		return new ForecastOpportunityResponse(
				row.id(),
				row.customerId(),
				row.company(),
				row.name(),
				row.ownerMemberId(),
				row.ownerName(),
				row.stage(),
				row.status(),
				row.forecastCategory(),
				amount,
				row.currency(),
				probability,
				weighted,
				row.expectedCloseDate(),
				row.closedAt(),
				row.nextStep());
	}

	private static SalesTargetResponse toTargetResponse(SalesTargetRow row) {
		return new SalesTargetResponse(
				row.id(),
				row.scopeType(),
				row.ownerMemberId(),
				row.ownerName(),
				row.periodType(),
				row.periodKey(),
				row.periodStart(),
				row.periodEnd(),
				scaleMoney(row.targetAmount()),
				row.currency(),
				row.updatedAt(),
				row.version());
	}

	private static BigDecimal scaleMoney(BigDecimal value) {
		return value == null ? BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP) : value.setScale(2, RoundingMode.HALF_UP);
	}

	private static BigDecimal percent(BigDecimal numerator, BigDecimal denominator) {
		if (denominator == null || denominator.compareTo(BigDecimal.ZERO) <= 0) {
			return null;
		}
		return numerator.multiply(HUNDRED).divide(denominator, 2, RoundingMode.HALF_UP);
	}

	private static BigDecimal coverageRatio(BigDecimal openPipeline, BigDecimal remainingGap) {
		if (remainingGap == null || remainingGap.compareTo(BigDecimal.ZERO) <= 0) {
			return null;
		}
		return openPipeline.divide(remainingGap, 2, RoundingMode.HALF_UP);
	}

	private static String formatMoney(BigDecimal value) {
		return value == null ? "0.00" : value.setScale(2, RoundingMode.HALF_UP).toPlainString();
	}

	private static String formatAmountOrUnset(BigDecimal value) {
		return value == null ? "未设置目标" : formatMoney(value);
	}

	private static String formatPercent(BigDecimal value) {
		return value == null ? "未设置目标" : value.setScale(2, RoundingMode.HALF_UP).toPlainString() + "%";
	}

	record PeriodBounds(String periodKey, LocalDate startDate, LocalDate endDate) {
	}

	private record TargetResolution(BigDecimal amount, String source) {
	}

	private record QueryScope(
			UUID organizationId,
			UUID effectiveOwnerId,
			ForecastPeriodType periodType,
			String periodKey,
			LocalDate startDate,
			LocalDate endDate,
			Instant startInstant,
			Instant endInstant,
			ZoneId zoneId,
			String currency) {
	}

	public record ExportArtifact(String filename, String mediaType, byte[] bytes) {
	}

	public record StreamingExport(
			String filename,
			String mediaType,
			long totalRows,
			boolean truncated,
			String contentScope,
			StreamingResponseBody body) {
	}
}
