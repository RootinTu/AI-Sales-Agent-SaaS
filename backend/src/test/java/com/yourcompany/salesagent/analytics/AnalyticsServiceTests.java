package com.yourcompany.salesagent.analytics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.SocketException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.access.AccessDeniedException;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yourcompany.salesagent.audit.application.AuditLogCommand;
import com.yourcompany.salesagent.analytics.api.AnalyticsRangePreset;
import com.yourcompany.salesagent.analytics.application.AnalyticsService;
import com.yourcompany.salesagent.analytics.infrastructure.AnalyticsAiRow;
import com.yourcompany.salesagent.analytics.infrastructure.AnalyticsCurrencyCostRow;
import com.yourcompany.salesagent.analytics.infrastructure.AnalyticsFunnelCountsRow;
import com.yourcompany.salesagent.analytics.infrastructure.AnalyticsFunnelDetailRow;
import com.yourcompany.salesagent.analytics.infrastructure.AnalyticsMapper;
import com.yourcompany.salesagent.analytics.infrastructure.AnalyticsModelUsageRow;
import com.yourcompany.salesagent.analytics.infrastructure.AnalyticsOutreachRow;
import com.yourcompany.salesagent.analytics.infrastructure.AnalyticsSalesRow;
import com.yourcompany.salesagent.analytics.infrastructure.AnalyticsTrendRow;
import com.yourcompany.salesagent.audit.application.AuditLogService;
import com.yourcompany.salesagent.auth.security.AuthPrincipal;

class AnalyticsServiceTests {

	private AnalyticsMapper analyticsMapper;
	private AuditLogService auditLogService;
	private AnalyticsService analyticsService;

	private final UUID orgId = UUID.randomUUID();
	private final UUID adminId = UUID.randomUUID();
	private final UUID salesId = UUID.randomUUID();
	private final Clock fixedClock = Clock.fixed(Instant.parse("2026-12-22T08:00:00Z"), ZoneOffset.UTC);

	private AuthPrincipal admin;
	private AuthPrincipal sales;

	@BeforeEach
	void setUp() {
		analyticsMapper = mock(AnalyticsMapper.class);
		auditLogService = mock(AuditLogService.class);
		analyticsService = new AnalyticsService(analyticsMapper, auditLogService, fixedClock);
		admin = new AuthPrincipal(UUID.randomUUID(), UUID.randomUUID(), orgId, adminId, "admin@example.com", "管理员", "组织A", "ADMIN", Instant.parse("2026-12-31T00:00:00Z"));
		sales = new AuthPrincipal(UUID.randomUUID(), UUID.randomUUID(), orgId, salesId, "sales@example.com", "销售A", "组织A", "SALES", Instant.parse("2026-12-31T00:00:00Z"));
		when(analyticsMapper.selectOrganizationTimezone(orgId)).thenReturn("Asia/Shanghai");
		when(analyticsMapper.selectAvailableCurrencies(eq(orgId), any())).thenReturn(List.of("CNY", "USD"));
	}

	@Test
	void computesFourMetricGroupsHonestlyWithReplyRateNeverExceeding100Percent() {
		// 1 封成功外发收到 3 封客户回复：repliedOutreachCount = 1，validReplyCount = 3 -> 回复率 100.00%（绝非 300%）
		when(analyticsMapper.selectSalesMetrics(eq(orgId), eq(null), eq("CNY"), any(), any(), any(), any(), any()))
				.thenReturn(new AnalyticsSalesRow(12, 8, 5, new BigDecimal("350000"), 2, 2, new BigDecimal("300000"), new BigDecimal("180000"), new BigDecimal("40000")));
		when(analyticsMapper.selectAiMetrics(eq(orgId), eq(null), any(), any()))
				.thenReturn(new AnalyticsAiRow(20, 18, 2, 45, 16, 12, 4, 82000, 60000, 22000, 3200L, new BigDecimal("4.8000"), "USD", 1));
		when(analyticsMapper.selectModelCostByCurrency(eq(orgId), eq(null), any(), any()))
				.thenReturn(List.of(new AnalyticsCurrencyCostRow("USD", new BigDecimal("4.8000"), 20)));
		when(analyticsMapper.selectOutreachMetrics(eq(orgId), eq(null), any(), any()))
				.thenReturn(new AnalyticsOutreachRow(25, 19, 1, 1, 3));

		var overview = analyticsService.getOverview(admin, AnalyticsRangePreset.LAST_30_DAYS, null, null, null, "CNY");

		assertThat(overview.sales().currency()).isEqualTo("CNY");
		assertThat(overview.sales().excludedOtherCurrencyWonCount()).isEqualTo(2);
		assertThat(overview.sales().wonAmount()).isEqualByComparingTo("350000.00");
		assertThat(overview.aiUsage().agentSuccessRate()).isEqualByComparingTo("90.00");
		assertThat(overview.outreach().repliedOutreachCount()).isEqualTo(1);
		assertThat(overview.outreach().validReplyCount()).isEqualTo(3);
		assertThat(overview.outreach().replyRate()).isEqualByComparingTo("100.00");
		assertThat(overview.outreach().replyAttributionRule()).contains("0%–100%");
		assertThat(overview.efficiency().costStatus()).isEqualTo("MEASURED");
		assertThat(overview.efficiency().savedHours()).isNull();
		assertThat(overview.efficiency().savedHoursStatus()).isEqualTo("NOT_CONFIGURED");
		assertThat(overview.efficiency().roi()).isNull();
		assertThat(overview.efficiency().roiStatus()).isEqualTo("NOT_CONFIGURED");
	}

	@Test
	void isolatesMultiCurrencyModelCostsWithoutSummingAcrossCurrencies() {
		when(analyticsMapper.selectSalesMetrics(eq(orgId), eq(null), eq("CNY"), any(), any(), any(), any(), any()))
				.thenReturn(new AnalyticsSalesRow(0, 0, 0, BigDecimal.ZERO, 0, 0, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO));
		when(analyticsMapper.selectAiMetrics(eq(orgId), eq(null), any(), any()))
				.thenReturn(new AnalyticsAiRow(10, 10, 0, 20, 5, 5, 0, 10000, 6000, 4000, 1000L, null, null, 2));
		when(analyticsMapper.selectModelCostByCurrency(eq(orgId), eq(null), any(), any()))
				.thenReturn(List.of(
						new AnalyticsCurrencyCostRow("CNY", new BigDecimal("12.5000"), 6),
						new AnalyticsCurrencyCostRow("USD", new BigDecimal("2.1000"), 4)));
		when(analyticsMapper.selectOutreachMetrics(eq(orgId), eq(null), any(), any()))
				.thenReturn(new AnalyticsOutreachRow(0, 0, 0, 0, 0));

		var overview = analyticsService.getOverview(admin, AnalyticsRangePreset.LAST_7_DAYS, null, null, null, "CNY");

		assertThat(overview.efficiency().costStatus()).isEqualTo("MULTI_CURRENCY");
		assertThat(overview.efficiency().modelCostAmount()).isNull();
		assertThat(overview.efficiency().costCurrency()).isNull();
		assertThat(overview.efficiency().costByCurrency()).hasSize(2);
	}

	@Test
	void buildsTraceableFiveStageFunnelAndReturnsRealCorrelatedDrilldownDetails() {
		when(analyticsMapper.selectFunnelCounts(eq(orgId), eq(null), any(), any()))
				.thenReturn(new AnalyticsFunnelCountsRow(100, 50, 30, 20, 6, 7));

		var funnel = analyticsService.getFunnel(admin, AnalyticsRangePreset.LAST_30_DAYS, null, null, null);
		assertThat(funnel.stages()).hasSize(5);
		assertThat(funnel.stages().get(2).drilldownPath()).contains("/api/v1/analytics/funnel/details?stage=APPROVED");
		assertThat(funnel.excludedUnlinkedOutreachCount()).isEqualTo(7);

		var detailRow = new AnalyticsFunnelDetailRow(
				UUID.randomUUID(), UUID.randomUUID(), "云岚科技", salesId, "销售A",
				UUID.randomUUID(), "SEND_EMAIL", UUID.randomUUID(), "APPROVED", Instant.now(fixedClock),
				UUID.randomUUID(), "报价跟进", Instant.now(fixedClock), null, Instant.now(fixedClock));
		var page = new Page<AnalyticsFunnelDetailRow>(1, 20, 1).setRecords(List.of(detailRow));
		when(analyticsMapper.selectFunnelDetails(any(), eq(orgId), eq(null), eq("APPROVED"), any(), any())).thenReturn(page);

		var details = analyticsService.getFunnelDetails(admin, "APPROVED", AnalyticsRangePreset.LAST_30_DAYS, null, null, null, 0, 20);
		assertThat(details.getRecords()).hasSize(1);
		assertThat(details.getRecords().get(0).approvalStatus()).isEqualTo("APPROVED");
		assertThat(details.getRecords().get(0).customerName()).isEqualTo("云岚科技");
	}

	@Test
	void preventsSalesFromQueryingOtherOwnersAndExportsReportWithAudit() throws Exception {
		assertThatThrownBy(() -> analyticsService.getOverview(sales, AnalyticsRangePreset.LAST_7_DAYS, null, null, adminId))
				.isInstanceOf(AccessDeniedException.class);

		when(analyticsMapper.selectSalesMetrics(eq(orgId), eq(null), eq("CNY"), any(), any(), any(), any(), any()))
				.thenReturn(new AnalyticsSalesRow(1, 1, 1, BigDecimal.TEN, 0, 0, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO));
		when(analyticsMapper.selectAiMetrics(eq(orgId), eq(null), any(), any()))
				.thenReturn(new AnalyticsAiRow(2, 2, 0, 3, 1, 1, 0, 1000, 700, 300, 500L, null, null, 0));
		when(analyticsMapper.selectModelCostByCurrency(eq(orgId), eq(null), any(), any())).thenReturn(List.of());
		when(analyticsMapper.selectOutreachMetrics(eq(orgId), eq(null), any(), any()))
				.thenReturn(new AnalyticsOutreachRow(2, 1, 1, 1, 1));
		when(analyticsMapper.selectFunnelCounts(eq(orgId), eq(null), any(), any()))
				.thenReturn(new AnalyticsFunnelCountsRow(4, 2, 1, 1, 1, 0));
		when(analyticsMapper.selectDailyTrends(eq(orgId), eq(null), eq("CNY"), any(), any(), any(), any(), any()))
				.thenReturn(List.of(new AnalyticsTrendRow(LocalDate.of(2026, 12, 22), 1, 1, 2, BigDecimal.TEN)));
		when(analyticsMapper.selectModelUsageBreakdown(eq(orgId), eq(null), any(), any()))
				.thenReturn(List.of(new AnalyticsModelUsageRow("QWEN", "qwen-plus", "CNY", 2, 1000, 500L, null)));

		var streaming = analyticsService.prepareAnalyticsExport(admin, AnalyticsRangePreset.LAST_7_DAYS, null, null, null, "CNY", "xlsx");
		assertThat(streaming.filename()).contains("效果分析_").endsWith(".xlsx");
		var captor = ArgumentCaptor.forClass(AuditLogCommand.class);
		verify(auditLogService, org.mockito.Mockito.times(1)).record(captor.capture());
		assertThat(captor.getValue().result()).isEqualTo("STARTED");

		var out = new ByteArrayOutputStream();
		streaming.body().writeTo(out);
		assertThat(out.toByteArray().length).isGreaterThan(500);
		var doneCaptor = ArgumentCaptor.forClass(AuditLogCommand.class);
		verify(auditLogService, org.mockito.Mockito.times(2)).record(doneCaptor.capture());
		assertThat(doneCaptor.getAllValues().get(0).result()).isEqualTo("STARTED");
		assertThat(doneCaptor.getAllValues().get(1).result()).isEqualTo("SUCCEEDED");

		org.mockito.Mockito.reset(auditLogService);
		var interrupted = analyticsService.prepareAnalyticsExport(admin, AnalyticsRangePreset.LAST_7_DAYS, null, null, null, "CNY", "csv");
		var brokenOut = new OutputStream() {
			@Override
			public void write(int b) throws IOException {
				throw new SocketException("Broken pipe");
			}
		};
		assertThatThrownBy(() -> interrupted.body().writeTo(brokenOut)).isInstanceOf(SocketException.class);
		var errCaptor = ArgumentCaptor.forClass(AuditLogCommand.class);
		verify(auditLogService, org.mockito.Mockito.times(2)).record(errCaptor.capture());
		assertThat(errCaptor.getAllValues().stream().map(AuditLogCommand::result).toList())
				.containsExactly("STARTED", "INTERRUPTED");
	}
}
