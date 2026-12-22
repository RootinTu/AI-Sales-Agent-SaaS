package com.yourcompany.salesagent.forecast;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.security.access.AccessDeniedException;

import com.yourcompany.salesagent.audit.application.AuditLogService;
import com.yourcompany.salesagent.auth.security.AuthPrincipal;
import com.yourcompany.salesagent.forecast.api.ForecastPeriodType;
import com.yourcompany.salesagent.forecast.api.SalesTargetUpsertRequest;
import com.yourcompany.salesagent.forecast.application.ForecastService;
import com.yourcompany.salesagent.forecast.infrastructure.ForecastAggregateRow;
import com.yourcompany.salesagent.forecast.infrastructure.ForecastMapper;
import com.yourcompany.salesagent.forecast.infrastructure.ForecastOpportunityRow;
import com.yourcompany.salesagent.forecast.infrastructure.ForecastOwnerAggregateRow;
import com.yourcompany.salesagent.forecast.infrastructure.SalesTargetRow;
import com.yourcompany.salesagent.shared.spreadsheet.SpreadsheetCodec;

class ForecastServiceTests {

	private ForecastMapper forecastMapper;
	private AuditLogService auditLogService;
	private ForecastService forecastService;

	private final UUID orgId = UUID.randomUUID();
	private final UUID adminMemberId = UUID.randomUUID();
	private final UUID salesMemberId = UUID.randomUUID();
	private final UUID otherSalesId = UUID.randomUUID();
	private final Clock fixedClock = Clock.fixed(Instant.parse("2026-12-22T07:00:00Z"), ZoneOffset.UTC);

	private AuthPrincipal admin;
	private AuthPrincipal sales;
	private AuthPrincipal viewer;

	@BeforeEach
	void setUp() {
		forecastMapper = mock(ForecastMapper.class);
		auditLogService = mock(AuditLogService.class);
		forecastService = new ForecastService(forecastMapper, auditLogService, fixedClock);
		admin = principal(orgId, adminMemberId, "ADMIN");
		sales = principal(orgId, salesMemberId, "SALES");
		viewer = principal(orgId, UUID.randomUUID(), "VIEWER");
		when(forecastMapper.selectOrganizationTimezone(orgId)).thenReturn("Asia/Shanghai");
		when(forecastMapper.selectAvailableCurrencies(eq(orgId), any())).thenReturn(List.of("CNY"));
	}

	@Test
	void calculatesMandatoryScenarioAccuratelyExcludingLost() {
		var agg = new ForecastAggregateRow(
				new BigDecimal("200000.00"),
				new BigDecimal("300000.00"),
				new BigDecimal("500000.00"),
				new BigDecimal("600000.00"),
				new BigDecimal("370000.00"),
				new BigDecimal("500000.00"),
				0, 0, 0, 0);
		when(forecastMapper.selectSummary(eq(orgId), eq(null), eq("CNY"), any(), any(), any(), any())).thenReturn(agg);
		when(forecastMapper.selectTargets(orgId, "QUARTER", "2026-Q4", "CNY"))
				.thenReturn(List.of(
						teamTarget(new BigDecimal("1000000.00"), 1L),
						ownerTarget(salesMemberId, new BigDecimal("600000.00"), 0L)));

		var summary = forecastService.getSummary(admin, ForecastPeriodType.QUARTER, "2026-Q4", null, null, null, "CNY");

		assertThat(summary.targetAmount()).isEqualByComparingTo("1000000.00");
		assertThat(summary.targetSource()).isEqualTo("TEAM_CONFIGURED");
		assertThat(summary.wonAmount()).isEqualByComparingTo("200000.00");
		assertThat(summary.commitAmount()).isEqualByComparingTo("300000.00");
		assertThat(summary.bestCaseAmount()).isEqualByComparingTo("500000.00");
		assertThat(summary.weightedPipelineAmount()).isEqualByComparingTo("370000.00");
		assertThat(summary.lostAmount()).isEqualByComparingTo("500000.00");
		assertThat(summary.actualAttainmentRate()).isEqualByComparingTo("20.00");
		assertThat(summary.forecastAttainmentRate()).isEqualByComparingTo("50.00");
		assertThat(summary.remainingTargetGap()).isEqualByComparingTo("800000.00");
		assertThat(summary.forecastGap()).isEqualByComparingTo("500000.00");
		assertThat(summary.pipelineCoverageRatio()).isEqualByComparingTo("0.75");
	}

	@Test
	void fallsBackToSumOfOwnerTargetsWithoutDoubleCountingWhenTeamTargetUnset() {
		var agg = new ForecastAggregateRow(
				new BigDecimal("250000"), new BigDecimal("150000"), new BigDecimal("300000"),
				new BigDecimal("400000"), new BigDecimal("210000"), BigDecimal.ZERO, 0, 0, 0, 0);
		when(forecastMapper.selectSummary(eq(orgId), eq(null), eq("CNY"), any(), any(), any(), any())).thenReturn(agg);
		when(forecastMapper.selectTargets(orgId, "QUARTER", "2026-Q4", "CNY"))
				.thenReturn(List.of(
						ownerTarget(salesMemberId, new BigDecimal("300000.00"), 0L),
						ownerTarget(otherSalesId, new BigDecimal("200000.00"), 0L)));

		var summary = forecastService.getSummary(admin, ForecastPeriodType.QUARTER, "2026-Q4", null, null, null, "CNY");

		assertThat(summary.targetSource()).isEqualTo("SUM_OF_OWNERS");
		assertThat(summary.targetAmount()).isEqualByComparingTo("500000.00");
		assertThat(summary.actualAttainmentRate()).isEqualByComparingTo("50.00");
		assertThat(summary.forecastAttainmentRate()).isEqualByComparingTo("80.00");
	}

	@Test
	void handlesUnsetTargetAndOverachievementWithoutNaNOrInfinity() {
		var agg = new ForecastAggregateRow(
				new BigDecimal("1250000"), new BigDecimal("100000"), new BigDecimal("200000"),
				new BigDecimal("300000"), new BigDecimal("150000"), BigDecimal.ZERO, 1, 2, 1, 3);
		when(forecastMapper.selectSummary(eq(orgId), eq(null), eq("USD"), any(), any(), any(), any())).thenReturn(agg);
		when(forecastMapper.selectAvailableCurrencies(eq(orgId), eq(null))).thenReturn(List.of("CNY", "USD"));
		when(forecastMapper.selectTargets(orgId, "YEAR", "2026", "USD")).thenReturn(List.of());

		var unset = forecastService.getSummary(admin, ForecastPeriodType.YEAR, "2026", null, null, null, "USD");
		assertThat(unset.targetAmount()).isNull();
		assertThat(unset.targetSource()).isEqualTo("UNSET");
		assertThat(unset.actualAttainmentRate()).isNull();
		assertThat(unset.forecastAttainmentRate()).isNull();
		assertThat(unset.remainingTargetGap()).isNull();
		assertThat(unset.pipelineCoverageRatio()).isNull();
		assertThat(unset.excludedOtherCurrencyCount()).isEqualTo(3);

		when(forecastMapper.selectTargets(orgId, "YEAR", "2026", "USD"))
				.thenReturn(List.of(teamTarget(new BigDecimal("1000000.00"), 0L)));
		var over = forecastService.getSummary(admin, ForecastPeriodType.YEAR, "2026", null, null, null, "USD");
		assertThat(over.actualAttainmentRate()).isEqualByComparingTo("125.00");
		assertThat(over.forecastAttainmentRate()).isEqualByComparingTo("135.00");
		assertThat(over.remainingTargetGap()).isEqualByComparingTo("-250000.00");
		assertThat(over.pipelineCoverageRatio()).isNull();
	}

	@Test
	void enforcesRoleIsolationAndTargetManagementPermissions() {
		assertThatThrownBy(() -> forecastService.getSummary(
				sales, ForecastPeriodType.QUARTER, "2026-Q4", null, null, otherSalesId, "CNY"))
				.isInstanceOf(AccessDeniedException.class);

		var request = new SalesTargetUpsertRequest("TEAM", null, "QUARTER", "2026-Q4", new BigDecimal("1000000"), "CNY", null);
		assertThatThrownBy(() -> forecastService.upsertTarget(sales, request))
				.isInstanceOf(AccessDeniedException.class);
		assertThatThrownBy(() -> forecastService.upsertTarget(viewer, request))
				.isInstanceOf(AccessDeniedException.class);
	}

	@Test
	void detectsOptimisticLockConflictWhenUpdatingTarget() {
		var existing = teamTarget(new BigDecimal("800000"), 2L);
		when(forecastMapper.selectTargetByUniqueKey(orgId, "TEAM", null, "QUARTER", "2026-Q4", "CNY")).thenReturn(existing);
		when(forecastMapper.updateTarget(eq(orgId), eq(existing.id()), any(), eq(adminMemberId), eq(2L), any())).thenReturn(0);

		var request = new SalesTargetUpsertRequest("TEAM", null, "QUARTER", "2026-Q4", new BigDecimal("1200000"), "CNY", 2L);
		assertThatThrownBy(() -> forecastService.upsertTarget(admin, request))
				.isInstanceOf(OptimisticLockingFailureException.class);
	}

	@Test
	void streamsFullOpportunitiesAcrossMultipleBatchesWithoutTruncation() {
		var agg = new ForecastAggregateRow(
				new BigDecimal("200000"), new BigDecimal("300000"), new BigDecimal("500000"),
				new BigDecimal("600000"), new BigDecimal("370000"), BigDecimal.ZERO, 0, 0, 0, 0);
		when(forecastMapper.selectSummary(eq(orgId), eq(null), eq("CNY"), any(), any(), any(), any())).thenReturn(agg);
		when(forecastMapper.selectTargets(orgId, "QUARTER", "2026-Q4", "CNY"))
				.thenReturn(List.of(teamTarget(new BigDecimal("1000000"), 0L)));
		when(forecastMapper.selectOwnerAggregates(eq(orgId), eq(null), eq("CNY"), any(), any(), any(), any()))
				.thenReturn(List.of(new ForecastOwnerAggregateRow(
						salesMemberId, "陈默", new BigDecimal("200000"), new BigDecimal("300000"),
						new BigDecimal("500000"), new BigDecimal("600000"), new BigDecimal("370000"), 520)));
		when(forecastMapper.countOpportunitiesForExport(eq(orgId), eq(null), eq("CNY"), eq("ALL"), any(), any(), any(), any()))
				.thenReturn(520L);

		var batch1 = new ArrayList<ForecastOpportunityRow>();
		for (int i = 0; i < 500; i++) {
			batch1.add(sampleOpp("商机-" + i));
		}
		var batch2 = new ArrayList<ForecastOpportunityRow>();
		for (int i = 500; i < 520; i++) {
			batch2.add(sampleOpp("商机-" + i));
		}
		when(forecastMapper.selectOpportunitiesForExport(eq(orgId), eq(null), eq("CNY"), eq("ALL"), any(), any(), any(), any(), eq(500), eq(0)))
				.thenReturn(batch1);
		when(forecastMapper.selectOpportunitiesForExport(eq(orgId), eq(null), eq("CNY"), eq("ALL"), any(), any(), any(), any(), eq(500), eq(500)))
				.thenReturn(batch2);

		var csvArtifact = forecastService.exportForecast(admin, ForecastPeriodType.QUARTER, "2026-Q4", null, null, null, "CNY", "csv");
		var parsedCsv = SpreadsheetCodec.readTable(csvArtifact.filename(), csvArtifact.bytes(), 1000, 4000);
		assertThat(parsedCsv.rows()).hasSize(520);

		var xlsxArtifact = forecastService.exportForecast(admin, ForecastPeriodType.QUARTER, "2026-Q4", null, null, null, "CNY", "xlsx");
		var parsedXlsx = SpreadsheetCodec.readTable(xlsxArtifact.filename(), xlsxArtifact.bytes(), 100, 4000);
		assertThat(parsedXlsx.headers()).containsExactly("统计项", "数值", "说明");
		verify(auditLogService, org.mockito.Mockito.times(2)).record(any());
	}

	private ForecastOpportunityRow sampleOpp(String name) {
		return new ForecastOpportunityRow(
				UUID.randomUUID(), UUID.randomUUID(), "客户", name, salesMemberId, "陈默",
				"PROPOSAL", "OPEN", "COMMIT", BigDecimal.valueOf(1000), "CNY", 80,
				LocalDate.of(2026, 12, 25), null, "推进签约");
	}

	private SalesTargetRow teamTarget(BigDecimal amount, long version) {
		return new SalesTargetRow(
				UUID.randomUUID(), orgId, "TEAM", null, null,
				"QUARTER", "2026-Q4", LocalDate.of(2026, 10, 1), LocalDate.of(2026, 12, 31),
				amount, "CNY", Instant.now(fixedClock), Instant.now(fixedClock), version);
	}

	private SalesTargetRow ownerTarget(UUID memberId, BigDecimal amount, long version) {
		return new SalesTargetRow(
				UUID.randomUUID(), orgId, "OWNER", memberId, "销售",
				"QUARTER", "2026-Q4", LocalDate.of(2026, 10, 1), LocalDate.of(2026, 12, 31),
				amount, "CNY", Instant.now(fixedClock), Instant.now(fixedClock), version);
	}

	private static AuthPrincipal principal(UUID orgId, UUID memberId, String role) {
		return new AuthPrincipal(
				UUID.randomUUID(), UUID.randomUUID(), orgId, memberId,
				role.toLowerCase() + "@example.com", "测试" + role, "测试组织", role,
				Instant.parse("2026-12-31T00:00:00Z"));
	}
}
