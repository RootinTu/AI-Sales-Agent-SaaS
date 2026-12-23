package com.yourcompany.salesagent.forecast;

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
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;

import com.yourcompany.salesagent.audit.application.AuditLogCommand;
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
	void enforcesStrictTargetOptimisticLockingAndUniqueKeyConflictSemantics() {
		// 1. 库无记录且无版本 -> 创建成功
		var createReq = new SalesTargetUpsertRequest("TEAM", null, "QUARTER", "2026-Q4", new BigDecimal("1000000"), "CNY", null);
		when(forecastMapper.selectTargetByUniqueKey(orgId, "TEAM", null, "QUARTER", "2026-Q4", "CNY"))
				.thenReturn(null, teamTarget(new BigDecimal("1000000"), 0L));
		when(forecastMapper.insertTarget(any(), eq(orgId), eq("TEAM"), eq(null), eq("QUARTER"), eq("2026-Q4"), any(), any(), any(), eq("CNY"), eq(adminMemberId), any()))
				.thenReturn(1);
		var created = forecastService.upsertTarget(admin, createReq);
		assertThat(created.version()).isZero();

		// 2. 库无记录但携带版本号 -> 409 冲突
		org.mockito.Mockito.reset(forecastMapper);
		when(forecastMapper.selectOrganizationTimezone(orgId)).thenReturn("Asia/Shanghai");
		when(forecastMapper.selectTargetByUniqueKey(orgId, "TEAM", null, "QUARTER", "2026-Q4", "CNY")).thenReturn(null);
		var staleCreateReq = new SalesTargetUpsertRequest("TEAM", null, "QUARTER", "2026-Q4", new BigDecimal("1000000"), "CNY", 1L);
		assertThatThrownBy(() -> forecastService.upsertTarget(admin, staleCreateReq))
				.isInstanceOf(OptimisticLockingFailureException.class);

		// 3. 并发创建命中唯一键冲突 -> 409 冲突
		when(forecastMapper.insertTarget(any(), eq(orgId), eq("TEAM"), eq(null), eq("QUARTER"), eq("2026-Q4"), any(), any(), any(), eq("CNY"), eq(adminMemberId), any()))
				.thenThrow(new DuplicateKeyException("duplicate key value violates unique constraint uq_sales_target_team"));
		assertThatThrownBy(() -> forecastService.upsertTarget(admin, createReq))
				.isInstanceOf(OptimisticLockingFailureException.class)
				.hasMessageContaining("并发创建");

		// 4. 库已有记录但请求未携带版本号 -> 409 冲突（绝不自动采用库内最新版本）
		var existing = teamTarget(new BigDecimal("800000"), 2L);
		when(forecastMapper.selectTargetByUniqueKey(orgId, "TEAM", null, "QUARTER", "2026-Q4", "CNY")).thenReturn(existing);
		assertThatThrownBy(() -> forecastService.upsertTarget(admin, createReq))
				.isInstanceOf(OptimisticLockingFailureException.class)
				.hasMessageContaining("已由其他成员创建");
		verify(forecastMapper, org.mockito.Mockito.never()).updateTarget(any(), any(), any(), any(), any(Long.class), any());

		// 5. 过期版本号 -> 409 冲突
		var wrongVerReq = new SalesTargetUpsertRequest("TEAM", null, "QUARTER", "2026-Q4", new BigDecimal("1200000"), "CNY", 1L);
		assertThatThrownBy(() -> forecastService.upsertTarget(admin, wrongVerReq))
				.isInstanceOf(OptimisticLockingFailureException.class);

		// 6. 版本一致但 DB 并发更新影响 0 行 -> 409 冲突
		when(forecastMapper.updateTarget(eq(orgId), eq(existing.id()), any(), eq(adminMemberId), eq(2L), any())).thenReturn(0);
		var raceUpdateReq = new SalesTargetUpsertRequest("TEAM", null, "QUARTER", "2026-Q4", new BigDecimal("1200000"), "CNY", 2L);
		assertThatThrownBy(() -> forecastService.upsertTarget(admin, raceUpdateReq))
				.isInstanceOf(OptimisticLockingFailureException.class);
	}

	@Test
	void forwardsFilterBucketAndOwnerOnExportAndTracksAuditLifecycle() throws Exception {
		var agg = new ForecastAggregateRow(
				new BigDecimal("200000"), new BigDecimal("300000"), new BigDecimal("500000"),
				new BigDecimal("600000"), new BigDecimal("370000"), new BigDecimal("500000"), 0, 0, 0, 0);
		when(forecastMapper.countActiveMember(orgId, salesMemberId)).thenReturn(1);
		when(forecastMapper.selectSummary(eq(orgId), eq(salesMemberId), eq("CNY"), any(), any(), any(), any())).thenReturn(agg);
		when(forecastMapper.selectTargets(orgId, "QUARTER", "2026-Q4", "CNY")).thenReturn(List.of());
		when(forecastMapper.selectOwnerAggregates(eq(orgId), eq(salesMemberId), eq("CNY"), any(), any(), any(), any())).thenReturn(List.of());
		when(forecastMapper.countOpportunitiesForExport(eq(orgId), eq(salesMemberId), eq("CNY"), eq("LOST"), any(), any(), any(), any()))
				.thenReturn(1L);
		when(forecastMapper.selectOpportunitiesForExport(eq(orgId), eq(salesMemberId), eq("CNY"), eq("LOST"), any(), any(), any(), any(), eq(500), eq(0)))
				.thenReturn(List.of(sampleOpp("已输单商机")));

		var streaming = forecastService.prepareForecastExport(
				admin, ForecastPeriodType.QUARTER, "2026-Q4", null, null, salesMemberId, "CNY", "LOST", "csv");
		assertThat(streaming.filename()).contains("_LOST_");

		// 写入前仅记录 STARTED
		var captor = ArgumentCaptor.forClass(AuditLogCommand.class);
		verify(auditLogService, org.mockito.Mockito.times(1)).record(captor.capture());
		assertThat(captor.getValue().result()).isEqualTo("STARTED");
		assertThat(captor.getValue().metadata()).containsEntry("bucket", "LOST").containsEntry("ownerId", salesMemberId.toString());

		var out = new ByteArrayOutputStream();
		streaming.body().writeTo(out);
		var doneCaptor = ArgumentCaptor.forClass(AuditLogCommand.class);
		verify(auditLogService, org.mockito.Mockito.times(2)).record(doneCaptor.capture());
		assertThat(doneCaptor.getAllValues().get(0).result()).isEqualTo("STARTED");
		assertThat(doneCaptor.getAllValues().get(1).result()).isEqualTo("SUCCEEDED");
		assertThat(doneCaptor.getAllValues().get(1).metadata()).containsEntry("writtenRows", 1L);

		// 客户端中断记录 INTERRUPTED
		org.mockito.Mockito.reset(auditLogService);
		var interrupted = forecastService.prepareForecastExport(
				admin, ForecastPeriodType.QUARTER, "2026-Q4", null, null, salesMemberId, "CNY", "LOST", "csv");
		var brokenOut = new OutputStream() {
			@Override
			public void write(int b) throws IOException {
				throw new SocketException("Connection reset");
			}
		};
		assertThatThrownBy(() -> interrupted.body().writeTo(brokenOut)).isInstanceOf(SocketException.class);
		var errCaptor = ArgumentCaptor.forClass(AuditLogCommand.class);
		verify(auditLogService, org.mockito.Mockito.times(2)).record(errCaptor.capture());
		assertThat(errCaptor.getAllValues().stream().map(AuditLogCommand::result).toList())
				.containsExactly("STARTED", "INTERRUPTED");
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
		verify(auditLogService, org.mockito.Mockito.times(4)).record(any());
	}

	@Test
	void readsAllThreeXlsxSheetsInsideSingleRepeatableReadSnapshotTransaction() throws Exception {
		var txState = new java.util.concurrent.atomic.AtomicInteger(0);
		var startedDefinitions = new ArrayList<TransactionDefinition>();
		var committed = new java.util.concurrent.atomic.AtomicInteger(0);
		var rolledBack = new java.util.concurrent.atomic.AtomicInteger(0);
		var txManager = new AbstractPlatformTransactionManager() {
			@Override
			protected Object doGetTransaction() {
				return new Object();
			}

			@Override
			protected void doBegin(Object transaction, TransactionDefinition definition) {
				txState.incrementAndGet();
				startedDefinitions.add(definition);
			}

			@Override
			protected void doCommit(DefaultTransactionStatus status) {
				txState.decrementAndGet();
				committed.incrementAndGet();
			}

			@Override
			protected void doRollback(DefaultTransactionStatus status) {
				txState.decrementAndGet();
				rolledBack.incrementAndGet();
			}
		};

		var txForecastService = new ForecastService(forecastMapper, auditLogService, fixedClock, txManager);
		var callsInsideTx = new ArrayList<String>();
		when(forecastMapper.selectSummary(eq(orgId), eq(null), eq("CNY"), any(), any(), any(), any())).thenAnswer(inv -> {
			assertThat(txState.get()).as("selectSummary must execute inside active snapshot tx").isEqualTo(1);
			callsInsideTx.add("summary");
			return new ForecastAggregateRow(
					new BigDecimal("200000"), new BigDecimal("300000"), new BigDecimal("500000"),
					new BigDecimal("600000"), new BigDecimal("370000"), BigDecimal.ZERO, 0, 0, 0, 0);
		});
		when(forecastMapper.selectOwnerAggregates(eq(orgId), eq(null), eq("CNY"), any(), any(), any(), any())).thenAnswer(inv -> {
			assertThat(txState.get()).as("selectOwnerAggregates must execute inside active snapshot tx").isEqualTo(1);
			callsInsideTx.add("owners");
			return List.of(new ForecastOwnerAggregateRow(
					salesMemberId, "陈默", new BigDecimal("200000"), new BigDecimal("300000"),
					new BigDecimal("500000"), new BigDecimal("600000"), new BigDecimal("370000"), 1));
		});
		when(forecastMapper.selectTargets(orgId, "QUARTER", "2026-Q4", "CNY")).thenReturn(List.of());
		when(forecastMapper.countOpportunitiesForExport(eq(orgId), eq(null), eq("CNY"), eq("ALL"), any(), any(), any(), any())).thenReturn(1L);
		when(forecastMapper.selectOpportunitiesForExport(eq(orgId), eq(null), eq("CNY"), eq("ALL"), any(), any(), any(), any(), eq(500), eq(0)))
				.thenAnswer(inv -> {
					assertThat(txState.get()).as("selectOpportunitiesForExport must execute inside active snapshot tx").isEqualTo(1);
					callsInsideTx.add("opportunities");
					return List.of(sampleOpp("快照内商机"));
				});

		var streaming = txForecastService.prepareForecastExport(
				admin, ForecastPeriodType.QUARTER, "2026-Q4", null, null, null, "CNY", "ALL", "xlsx");
		assertThat(startedDefinitions).isEmpty();
		streaming.body().writeTo(new ByteArrayOutputStream());

		assertThat(startedDefinitions).hasSize(1);
		assertThat(startedDefinitions.get(0).getIsolationLevel()).isEqualTo(TransactionDefinition.ISOLATION_REPEATABLE_READ);
		assertThat(startedDefinitions.get(0).getPropagationBehavior()).isEqualTo(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
		assertThat(startedDefinitions.get(0).isReadOnly()).isTrue();
		assertThat(callsInsideTx).containsExactly("summary", "owners", "opportunities");
		assertThat(committed.get()).isEqualTo(1);
		assertThat(rolledBack.get()).isZero();

		// 写出期间客户端断连 -> 事务回滚，审计仍记录 INTERRUPTED，原样抛出 SocketException
		org.mockito.Mockito.reset(auditLogService);
		var brokenStreaming = txForecastService.prepareForecastExport(
				admin, ForecastPeriodType.QUARTER, "2026-Q4", null, null, null, "CNY", "ALL", "xlsx");
		assertThatThrownBy(() -> brokenStreaming.body().writeTo(new OutputStream() {
			@Override
			public void write(int b) throws IOException {
				throw new SocketException("Connection reset");
			}
		})).isInstanceOf(SocketException.class);
		assertThat(rolledBack.get()).isEqualTo(1);
		var errCaptor = ArgumentCaptor.forClass(AuditLogCommand.class);
		verify(auditLogService, org.mockito.Mockito.times(2)).record(errCaptor.capture());
		assertThat(errCaptor.getAllValues().stream().map(AuditLogCommand::result).toList())
				.containsExactly("STARTED", "INTERRUPTED");
	}

	@Test
	void resolvesConsistentTargetPeriodKeyUsingOrganizationTimezoneAcrossBoundaries() {
		var zeroAgg = new ForecastAggregateRow(
				BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
				BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, 0, 0, 0, 0);
		when(forecastMapper.selectSummary(eq(orgId), eq(null), eq("CNY"), any(), any(), any(), any())).thenReturn(zeroAgg);
		when(forecastMapper.selectTargets(eq(orgId), any(), any(), eq("CNY"))).thenReturn(List.of());

		// 跨季度边界：2026-10-01T01:00:00Z -> Asia/Shanghai 为 2026-Q4，America/New_York 为 2026-Q3
		var quarterBoundaryClock = Clock.fixed(Instant.parse("2026-10-01T01:00:00Z"), ZoneOffset.UTC);
		var shService = new ForecastService(forecastMapper, auditLogService, quarterBoundaryClock);
		when(forecastMapper.selectOrganizationTimezone(orgId)).thenReturn("Asia/Shanghai");
		var shCustom = shService.getSummary(
				admin, ForecastPeriodType.CUSTOM, null, LocalDate.of(2026, 9, 1), LocalDate.of(2026, 9, 30), null, "CNY");
		assertThat(shCustom.targetPeriodType()).isEqualTo("QUARTER");
		assertThat(shCustom.targetPeriodKey()).isEqualTo("2026-Q4");
		shService.listTargets(admin, ForecastPeriodType.QUARTER, null, "CNY");
		verify(forecastMapper).selectTargets(orgId, "QUARTER", "2026-Q4", "CNY");

		when(forecastMapper.selectOrganizationTimezone(orgId)).thenReturn("America/New_York");
		var nyCustom = shService.getSummary(
				admin, ForecastPeriodType.CUSTOM, null, LocalDate.of(2026, 9, 1), LocalDate.of(2026, 9, 30), null, "CNY");
		assertThat(nyCustom.targetPeriodType()).isEqualTo("QUARTER");
		assertThat(nyCustom.targetPeriodKey()).isEqualTo("2026-Q3");
		shService.listTargets(admin, ForecastPeriodType.QUARTER, null, "CNY");
		verify(forecastMapper).selectTargets(orgId, "QUARTER", "2026-Q3", "CNY");

		// 跨年边界：2026-12-31T20:00:00Z -> Asia/Shanghai 进入 2027-Q1 / 2027，America/New_York 仍在 2026-Q4 / 2026
		var yearBoundaryClock = Clock.fixed(Instant.parse("2026-12-31T20:00:00Z"), ZoneOffset.UTC);
		var yearService = new ForecastService(forecastMapper, auditLogService, yearBoundaryClock);
		when(forecastMapper.selectOrganizationTimezone(orgId)).thenReturn("Asia/Shanghai");
		var shYearCustom = yearService.getSummary(
				admin, ForecastPeriodType.CUSTOM, null, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31), null, "CNY");
		assertThat(shYearCustom.targetPeriodKey()).isEqualTo("2027-Q1");
		var shYearStd = yearService.getSummary(admin, ForecastPeriodType.YEAR, null, null, null, null, "CNY");
		assertThat(shYearStd.periodKey()).isEqualTo("2027");
		assertThat(shYearStd.targetPeriodKey()).isEqualTo("2027");

		when(forecastMapper.selectOrganizationTimezone(orgId)).thenReturn("America/New_York");
		var nyYearCustom = yearService.getSummary(
				admin, ForecastPeriodType.CUSTOM, null, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31), null, "CNY");
		assertThat(nyYearCustom.targetPeriodKey()).isEqualTo("2026-Q4");
		var nyYearStd = yearService.getSummary(admin, ForecastPeriodType.YEAR, null, null, null, null, "CNY");
		assertThat(nyYearStd.periodKey()).isEqualTo("2026");
		assertThat(nyYearStd.targetPeriodKey()).isEqualTo("2026");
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
