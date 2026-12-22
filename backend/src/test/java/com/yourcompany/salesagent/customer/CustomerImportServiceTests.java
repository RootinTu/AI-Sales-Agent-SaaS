package com.yourcompany.salesagent.customer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.web.server.ResponseStatusException;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yourcompany.salesagent.audit.application.AuditLogService;
import com.yourcompany.salesagent.auth.security.AuthPrincipal;
import com.yourcompany.salesagent.customer.api.CustomerImportConfirmRequest;
import com.yourcompany.salesagent.customer.api.CustomerResponse;
import com.yourcompany.salesagent.customer.api.CustomerResponse.PrimaryContactResponse;
import com.yourcompany.salesagent.customer.api.CustomerUpsertRequest;
import com.yourcompany.salesagent.customer.application.CustomerImportService;
import com.yourcompany.salesagent.customer.application.CustomerService;
import com.yourcompany.salesagent.customer.application.CustomerValidationException;
import com.yourcompany.salesagent.customer.domain.CustomerSource;
import com.yourcompany.salesagent.customer.domain.CustomerStage;
import com.yourcompany.salesagent.customer.domain.CustomerStatus;
import com.yourcompany.salesagent.customer.infrastructure.CustomerImportJobRow;
import com.yourcompany.salesagent.customer.infrastructure.CustomerImportMapper;
import com.yourcompany.salesagent.customer.infrastructure.ExistingCustomerDuplicateRow;
import com.yourcompany.salesagent.customer.infrastructure.ImportMemberCandidateRow;
import com.yourcompany.salesagent.shared.spreadsheet.SpreadsheetCodec;

class CustomerImportServiceTests {

	private CustomerImportMapper importMapper;
	private CustomerService customerService;
	private AuditLogService auditLogService;
	private PlatformTransactionManager txManager;
	private CustomerImportService importService;

	private final UUID orgId = UUID.randomUUID();
	private final UUID otherOrgId = UUID.randomUUID();
	private final UUID adminId = UUID.randomUUID();
	private final UUID salesId = UUID.randomUUID();
	private final UUID sales2Id = UUID.randomUUID();
	private final Clock fixedClock = Clock.fixed(Instant.parse("2026-12-22T09:00:00Z"), ZoneOffset.UTC);

	private AuthPrincipal admin;
	private AuthPrincipal sales;
	private AuthPrincipal viewer;

	@BeforeEach
	void setUp() {
		importMapper = mock(CustomerImportMapper.class);
		customerService = mock(CustomerService.class);
		auditLogService = mock(AuditLogService.class);
		txManager = mock(PlatformTransactionManager.class);
		when(txManager.getTransaction(any(TransactionDefinition.class))).thenAnswer(inv -> new SimpleTransactionStatus());
		importService = new CustomerImportService(importMapper, customerService, auditLogService, txManager, fixedClock, 10 * 1024 * 1024L, 5000);

		admin = principal(orgId, adminId, "ADMIN", "王总");
		sales = principal(orgId, salesId, "SALES", "陈默");
		viewer = principal(orgId, UUID.randomUUID(), "VIEWER", "只读员");

		when(importMapper.selectActiveMembers(orgId)).thenReturn(List.of(
				new ImportMemberCandidateRow(adminId, "王总", "admin@example.com", "ADMIN"),
				new ImportMemberCandidateRow(salesId, "陈默", "chen@example.com", "SALES"),
				new ImportMemberCandidateRow(sales2Id, "李强", "li@example.com", "SALES")));
		when(importMapper.selectExistingCustomersForDuplicateCheck(orgId)).thenReturn(List.of());
		when(customerService.createCustomer(any(), any())).thenAnswer(inv -> {
			var req = (CustomerUpsertRequest) inv.getArgument(1);
			return sampleCustomer(UUID.randomUUID(), req.name(), req.ownerMemberId());
		});
	}

	@SuppressWarnings("unchecked")
	private AtomicReference<CustomerImportJobRow> captureInsertedJob() {
		var ref = new AtomicReference<CustomerImportJobRow>();
		when(importMapper.insertJob(any(), any(), any(), any(), any(), anyInt(), anyInt(), anyInt(), anyInt(), anyInt(), any(), any(), any()))
				.thenAnswer(inv -> {
					ref.set(new CustomerImportJobRow(
							inv.getArgument(0), inv.getArgument(1), inv.getArgument(2),
							inv.getArgument(3), inv.getArgument(4), "PREVIEWED",
							inv.getArgument(5), inv.getArgument(6), inv.getArgument(7), inv.getArgument(8), inv.getArgument(9),
							0, 0, 0, 0,
							(Map<String, Object>) inv.getArgument(10), Map.of(), null, null, null,
							inv.getArgument(11), null, null, inv.getArgument(12), 0L));
					return 1;
				});
		when(importMapper.finishJob(any(), any(), any(), anyInt(), anyInt(), anyInt(), anyInt(), any(), any()))
				.thenAnswer(inv -> {
					var cur = ref.get();
					if (cur != null) {
						ref.set(new CustomerImportJobRow(
								cur.id(), cur.organizationId(), cur.createdByMemberId(),
								cur.filename(), cur.fileSha256(), inv.getArgument(2),
								cur.totalRows(), cur.validRows(), cur.exactDuplicateRows(), cur.suspectedDuplicateRows(), cur.errorRows(),
								inv.getArgument(3), inv.getArgument(4), inv.getArgument(5), inv.getArgument(6),
								cur.previewPayload(), (Map<String, Object>) inv.getArgument(7), cur.confirmIdempotencyKey(),
								cur.confirmRequestHash(), null,
								cur.createdAt(), Instant.now(fixedClock), inv.getArgument(8), cur.expiresAt(), cur.version() + 1));
					}
					return 1;
				});
		return ref;
	}

	@Test
	void preservesWonArchivedAndAllExistingFieldsWhenUpdatingWithBlankColumns() {
		// P0 #2 回归测试（Codex 复现场景）：已有客户为 WON + ARCHIVED + CRM + score=95 + estimatedValue=500000，
		// 导入行仅补充企业官网，其余列全部留空 -> 必须完整保留原有阶段/状态/来源/评分/价值/负责人/联系人！
		UUID existingId = UUID.randomUUID();
		var existingCustomer = new CustomerResponse(
				existingId, "老牌核心客户", null, "工业制造", "500-1000",
				CustomerStage.WON, CustomerStatus.ARCHIVED, CustomerSource.CRM,
				sales2Id, "李强", 95, new BigDecimal("500000"),
				"年度续约回访", Instant.parse("2026-12-30T02:00:00Z"), Instant.parse("2026-12-31T02:00:00Z"),
				new PrimaryContactResponse("老王", "old@core.com", "010-12345678"),
				Instant.now(fixedClock), Instant.now(fixedClock), 3L);

		when(importMapper.selectExistingCustomersForDuplicateCheck(orgId)).thenReturn(List.of(
				new ExistingCustomerDuplicateRow(
						existingId, "老牌核心客户", null, "工业制造", "500-1000",
						"WON", "ARCHIVED", "CRM", sales2Id, "李强", 95, new BigDecimal("500000"),
						"年度续约回访", Instant.parse("2026-12-31T02:00:00Z"), 3L,
						"老王", "old@core.com", "010-12345678")));
		when(customerService.findCustomer(admin, existingId)).thenReturn(existingCustomer);

		String csv = "客户名称,企业官网,客户阶段,客户状态,客户来源,负责人,客户评分,预计价值\n"
				+ "老牌核心客户,https://core.example.com,,,,,,\n";
		var storedJob = captureInsertedJob();
		var preview = importService.preview(admin, "patch_website.csv", csv.getBytes(StandardCharsets.UTF_8));
		assertThat(preview.exactDuplicateRows()).isEqualTo(1);
		assertThat(preview.rows().get(0).matchedCustomers().get(0).expectedVersion()).isEqualTo(3L);
		assertThat(preview.rows().get(0).fieldDiffs()).hasSize(1);
		assertThat(preview.rows().get(0).fieldDiffs().get(0).field()).isEqualTo("website");
		assertThat(preview.rows().get(0).fieldDiffs().get(0).beforeValue()).isEqualTo("（空）");
		assertThat(preview.rows().get(0).fieldDiffs().get(0).afterValue()).isEqualTo("https://core.example.com");

		when(importMapper.selectJob(orgId, preview.jobId())).thenAnswer(inv -> storedJob.get());
		when(importMapper.claimJobForConfirm(eq(orgId), eq(preview.jobId()), eq("idem-patch"), any(), any(), any())).thenReturn(1);
		var updatedReqRef = new AtomicReference<CustomerUpsertRequest>();
		when(customerService.updateCustomerWithExpectedVersion(eq(admin), eq(existingId), eq(3L), any())).thenAnswer(inv -> {
			updatedReqRef.set(inv.getArgument(3));
			return existingCustomer;
		});

		var result = importService.confirm(admin, new CustomerImportConfirmRequest(
				preview.jobId(), "idem-patch", List.of(), true, List.of(2)));
		assertThat(result.updatedCount()).isEqualTo(1);

		var merged = updatedReqRef.get();
		assertThat(merged.website()).isEqualTo("https://core.example.com");
		assertThat(merged.stage()).isEqualTo(CustomerStage.WON);
		assertThat(merged.status()).isEqualTo(CustomerStatus.ARCHIVED);
		assertThat(merged.source()).isEqualTo(CustomerSource.CRM);
		assertThat(merged.ownerMemberId()).isEqualTo(sales2Id);
		assertThat(merged.industry()).isEqualTo("工业制造");
		assertThat(merged.employeeRange()).isEqualTo("500-1000");
		assertThat(merged.score()).isEqualTo(95);
		assertThat(merged.estimatedValue()).isEqualByComparingTo("500000");
		assertThat(merged.nextAction()).isEqualTo("年度续约回访");
		assertThat(merged.primaryContactName()).isEqualTo("老王");
		assertThat(merged.primaryContactEmail()).isEqualTo("old@core.com");
		assertThat(merged.primaryContactPhone()).isEqualTo("010-12345678");
	}

	@Test
	void keepsCompletedStatusWhenAuditFailsAfterBusinessCommitAndRollsBackOnMidTxFailure() {
		// P1 #3 回归测试：业务与 COMPLETED 同事务提交成功后，即便审计日志抛异常，也绝不能将任务回写 FAILED！
		var storedJob = captureInsertedJob();
		var preview = importService.preview(admin, "ok.csv", "客户名称\n星河客户\n".getBytes(StandardCharsets.UTF_8));
		when(importMapper.selectJob(orgId, preview.jobId())).thenAnswer(inv -> storedJob.get());
		when(importMapper.claimJobForConfirm(eq(orgId), eq(preview.jobId()), eq("idem-audit-err"), any(), any(), any())).thenReturn(1);
		doThrow(new RuntimeException("audit table temporarily unavailable")).when(auditLogService).record(any());

		var result = importService.confirm(admin, new CustomerImportConfirmRequest(preview.jobId(), "idem-audit-err", List.of(), false, List.of()));
		assertThat(result.status()).isEqualTo("COMPLETED");
		assertThat(result.importedCount()).isEqualTo(1);
		verify(importMapper, never()).finishJob(eq(orgId), eq(preview.jobId()), eq("FAILED"), anyInt(), anyInt(), anyInt(), anyInt(), any(), any());

		// 事务内异常（提交前失败）：必须标记 FAILED 并抛出异常
		var storedJob2 = captureInsertedJob();
		var preview2 = importService.preview(admin, "fail.csv", "客户名称\n崩溃客户\n".getBytes(StandardCharsets.UTF_8));
		when(importMapper.selectJob(orgId, preview2.jobId())).thenAnswer(inv -> storedJob2.get());
		when(importMapper.claimJobForConfirm(eq(orgId), eq(preview2.jobId()), eq("idem-tx-err"), any(), any(), any())).thenReturn(1);
		doThrow(new RuntimeException("db constraint failure")).when(customerService).createCustomer(eq(admin), any());

		assertThatThrownBy(() -> importService.confirm(admin, new CustomerImportConfirmRequest(preview2.jobId(), "idem-tx-err", List.of(), false, List.of())))
				.hasMessageContaining("db constraint failure");
		verify(importMapper).finishJob(eq(orgId), eq(preview2.jobId()), eq("FAILED"), eq(0), eq(0), eq(1), eq(1), any(), any());
	}

	@Test
	void supports5000RowsServerSidePreviewPaginationBeyondRow200AndConfirmsSuspectedRow() {
		UUID existingId = UUID.randomUUID();
		when(importMapper.selectExistingCustomersForDuplicateCheck(orgId)).thenReturn(List.of(
				new ExistingCustomerDuplicateRow(existingId, "远景智造有限公司", "PROPOSAL", sales2Id, "李强", null, null)));

		var sb = new StringBuilder("客户名称,联系人邮箱,联系人电话\n");
		for (int i = 1; i <= 5000; i++) {
			if (i == 3500) {
				sb.append("远景智造,suspect@example.com,010-90003500\n"); // 第 3501 行：疑似重复（远超过前 200 行）
			}
			else {
				sb.append("批量客户").append(i).append(",c").append(i).append("@example.com,010-8000").append(i).append('\n');
			}
		}
		var storedJob = captureInsertedJob();

		var preview = importService.preview(admin, "batch_5000.csv", sb.toString().getBytes(StandardCharsets.UTF_8));
		assertThat(preview.totalRows()).isEqualTo(5000);
		assertThat(preview.validRows()).isEqualTo(4999);
		assertThat(preview.suspectedDuplicateRows()).isEqualTo(1);

		when(importMapper.selectJob(orgId, preview.jobId())).thenAnswer(inv -> storedJob.get());

		// 服务端全量状态筛选 + 分页：能直接定位到第 3501 行的疑似重复客户
		var suspectedPage = importService.listPreviewRows(admin, preview.jobId(), "SUSPECTED_DUPLICATE", 0, 50);
		assertThat(suspectedPage.totalElements()).isEqualTo(1);
		assertThat(suspectedPage.content().get(0).lineNumber()).isEqualTo(3501);
		assertThat(suspectedPage.content().get(0).customerName()).isEqualTo("远景智造");

		when(importMapper.claimJobForConfirm(eq(orgId), eq(preview.jobId()), eq("idem-5000"), any(), any(), any())).thenReturn(1);
		var result = importService.confirm(admin, new CustomerImportConfirmRequest(
				preview.jobId(), "idem-5000", List.of(3501), false, List.of()));
		assertThat(result.importedCount()).isEqualTo(5000);
		assertThat(result.failedCount()).isZero();
	}

	@Test
	void validatesSingleBatchBomCsvPhoneLeadingZeroAndExcelSerialDate() {
		String csv = "\uFEFF客户名称,所属行业,客户阶段,客户状态,客户来源,负责人,客户评分,预计价值,下次跟进时间,联系人姓名,联系人邮箱,联系人电话\n"
				+ "星河制造有限公司,工业制造,需求确认,有效,批量导入,陈默,88,150000,46000,张经理,zhang@example.com,021-58881234\n"
				+ ",软件,需求确认,有效,批量导入,陈默,80,10000,2026-12-30,李总,li@example.com,+86-13800138000\n"
				+ "坏邮箱公司,软件,需求确认,有效,批量导入,陈默,80,-50,bad-date,赵总,not-an-email,13900139000\n";

		var storedJob = captureInsertedJob();

		var preview = importService.preview(admin, "customers.csv", csv.getBytes(StandardCharsets.UTF_8));
		assertThat(preview.totalRows()).isEqualTo(3);
		assertThat(preview.validRows()).isEqualTo(1);
		assertThat(preview.errorRows()).isEqualTo(2);
		assertThat(preview.rows().get(0).primaryContactPhone()).isEqualTo("021-58881234");
		verify(customerService, never()).createCustomer(any(), any());

		when(importMapper.selectJob(orgId, preview.jobId())).thenAnswer(inv -> storedJob.get());
		when(importMapper.claimJobForConfirm(eq(orgId), eq(preview.jobId()), eq("idem-1"), any(), any(), any())).thenReturn(1);

		var job = importService.confirm(admin, new CustomerImportConfirmRequest(preview.jobId(), "idem-1", List.of(), false, List.of()));
		assertThat(job.status()).isEqualTo("COMPLETED");
		assertThat(job.importedCount()).isEqualTo(1);
		assertThat(job.skippedCount()).isEqualTo(2);
		verify(customerService, times(1)).createCustomer(eq(admin), any());
	}

	@Test
	void streamsFullCustomerExportAcrossMultipleBatchesAndSanitizesFormulaInjection() {
		var batch1 = new ArrayList<CustomerResponse>();
		for (int i = 0; i < 500; i++) {
			batch1.add(sampleCustomer(UUID.randomUUID(), i == 0 ? "=cmd|' /C calc'!A0" : "客户-" + i, adminId));
		}
		var batch2 = new ArrayList<CustomerResponse>();
		for (int i = 500; i < 620; i++) {
			batch2.add(sampleCustomer(UUID.randomUUID(), "客户-" + i, adminId));
		}
		when(customerService.findCustomers(eq(admin), any(), any(), any(), eq(0), eq(500)))
				.thenReturn(new Page<CustomerResponse>(1, 500, 620).setRecords(batch1));
		when(customerService.findCustomers(eq(admin), any(), any(), any(), eq(1), eq(500)))
				.thenReturn(new Page<CustomerResponse>(2, 500, 620).setRecords(batch2));

		var streaming = importService.prepareCustomerExport(admin, "", null, CustomerStatus.ACTIVE, "csv");
		assertThat(streaming.truncated()).isFalse();
		assertThat(streaming.totalRows()).isEqualTo(620);

		var csvExport = importService.exportCustomers(admin, "", null, CustomerStatus.ACTIVE, "csv");
		String csvText = new String(csvExport.bytes(), StandardCharsets.UTF_8);
		assertThat(csvText).contains("'=cmd|' /C calc'!A0");
		var parsed = SpreadsheetCodec.readTable(csvExport.filename(), csvExport.bytes(), 1000, 4000);
		assertThat(parsed.rows()).hasSize(620);
	}

	@Test
	void rejectsBadFilesDuplicateHeadersMissingNameColumnUnauthorizedOwnerIdempotencyAndViewerRole() {
		assertThatThrownBy(() -> importService.preview(viewer, "a.csv", "客户名称\nA".getBytes(StandardCharsets.UTF_8)))
				.isInstanceOf(AccessDeniedException.class);
		assertThatThrownBy(() -> importService.preview(admin, "empty.csv", new byte[0]))
				.isInstanceOf(CustomerValidationException.class);
		assertThatThrownBy(() -> importService.preview(admin, "bad.exe", "MZ".getBytes(StandardCharsets.UTF_8)))
				.isInstanceOf(CustomerValidationException.class);
		assertThatThrownBy(() -> importService.preview(admin, "no_name.csv", "所属行业,联系人邮箱\n制造,a@b.com".getBytes(StandardCharsets.UTF_8)))
				.isInstanceOf(CustomerValidationException.class);
		assertThatThrownBy(() -> importService.preview(admin, "dup_header.csv", "客户名称,客户名称\nA,B".getBytes(StandardCharsets.UTF_8)))
				.isInstanceOf(CustomerValidationException.class);

		captureInsertedJob();
		var salesPreview = importService.preview(sales, "sales.csv", "客户名称,负责人\n客户甲,李强\n客户乙,不存在的人".getBytes(StandardCharsets.UTF_8));
		assertThat(salesPreview.errorRows()).isEqualTo(2);

		UUID jobId = UUID.randomUUID();
		var completedJob = new CustomerImportJobRow(
				jobId, orgId, adminId, "a.csv", "hash", "COMPLETED",
				1, 1, 0, 0, 0, 1, 0, 0, 0,
				Map.of("rows", List.of()), Map.of("message", "ok"), "idem-repeat", null, null,
				Instant.now(fixedClock), Instant.now(fixedClock), Instant.now(fixedClock),
				Instant.now(fixedClock).plusSeconds(3600), 1L);
		when(importMapper.selectJobByConfirmKey(orgId, "idem-repeat")).thenReturn(completedJob);
		var replay = importService.confirm(admin, new CustomerImportConfirmRequest(jobId, "idem-repeat", List.of(), false, List.of()));
		assertThat(replay.importedCount()).isEqualTo(1);

		var previewJob = new CustomerImportJobRow(
				jobId, orgId, adminId, "a.csv", "hash", "PREVIEWED",
				1, 1, 0, 0, 0, 0, 0, 0, 0,
				Map.of("rows", List.of()), Map.of(), null, null, null,
				Instant.now(fixedClock), null, null,
				Instant.now(fixedClock).plusSeconds(3600), 0L);
		when(importMapper.selectJob(orgId, jobId)).thenReturn(previewJob);
		when(importMapper.claimJobForConfirm(eq(orgId), eq(jobId), eq("idem-race"), any(), any(), any())).thenReturn(0);
		assertThatThrownBy(() -> importService.confirm(admin, new CustomerImportConfirmRequest(jobId, "idem-race", List.of(), false, List.of())))
				.isInstanceOf(ResponseStatusException.class);

		var otherOrgUser = principal(otherOrgId, UUID.randomUUID(), "ADMIN", "外租户");
		when(importMapper.selectJob(otherOrgId, jobId)).thenReturn(null);
		assertThatThrownBy(() -> importService.getJob(otherOrgUser, jobId))
				.isInstanceOf(ResponseStatusException.class);
	}

	@Test
	void enforcesRound3ConsistencyCrossJobIdempotencyVersionConflictFinishJobGuardSuspectedRecheckAndLeasePurge() {
		// 1. 幂等键跨任务复用与变更参数复用必须返回 409 Conflict
		UUID jobA = UUID.randomUUID();
		UUID jobB = UUID.randomUUID();
		var completedJobA = new CustomerImportJobRow(
				jobA, orgId, adminId, "a.csv", "hash", "COMPLETED",
				1, 1, 0, 0, 0, 1, 0, 0, 0,
				Map.of("rows", List.of()), Map.of("message", "ok"), "idem-bound", "deadbeef".repeat(8), null,
				Instant.now(fixedClock), Instant.now(fixedClock), Instant.now(fixedClock),
				Instant.now(fixedClock).plusSeconds(3600), 1L);
		when(importMapper.selectJobByConfirmKey(orgId, "idem-bound")).thenReturn(completedJobA);

		assertThatThrownBy(() -> importService.confirm(admin, new CustomerImportConfirmRequest(jobB, "idem-bound", List.of(), false, List.of())))
				.isInstanceOf(ResponseStatusException.class)
				.hasMessageContaining("409 CONFLICT")
				.hasMessageContaining("禁止跨任务复用");
		assertThatThrownBy(() -> importService.confirm(admin, new CustomerImportConfirmRequest(jobA, "idem-bound", List.of(2), true, List.of(2))))
				.isInstanceOf(ResponseStatusException.class)
				.hasMessageContaining("409 CONFLICT")
				.hasMessageContaining("确认参数已发生变化");

		// 2. 预览与确认之间客户被他人修改 -> 抛出 OptimisticLockingFailureException 阻止静默覆盖
		UUID targetId = UUID.randomUUID();
		when(importMapper.selectExistingCustomersForDuplicateCheck(orgId)).thenReturn(List.of(
				new ExistingCustomerDuplicateRow(
						targetId, "冲突客户", null, "SaaS", "50-200",
						"WON", "ARCHIVED", "CRM", sales2Id, "李强", 90, new BigDecimal("200000"),
						"回访", null, 3L, "老王", "conflict@core.com", "010-88887777")));
		var storedConflictJob = captureInsertedJob();
		var conflictPreview = importService.preview(admin, "conflict.csv", "客户名称,企业官网\n冲突客户,https://new.example.com\n".getBytes(StandardCharsets.UTF_8));
		when(importMapper.selectJob(orgId, conflictPreview.jobId())).thenAnswer(inv -> storedConflictJob.get());
		when(importMapper.claimJobForConfirm(eq(orgId), eq(conflictPreview.jobId()), eq("idem-ver"), any(), any(), any())).thenReturn(1);
		// 模拟预览后另一用户修改并递增 version 3 -> 4
		when(customerService.findCustomer(admin, targetId)).thenReturn(new CustomerResponse(
				targetId, "冲突客户", "https://concurrent.example.com", "SaaS", "50-200",
				CustomerStage.WON, CustomerStatus.ARCHIVED, CustomerSource.CRM,
				sales2Id, "李强", 90, new BigDecimal("200000"),
				"回访", null, null, new PrimaryContactResponse("老王", "conflict@core.com", "010-88887777"),
				Instant.now(fixedClock), Instant.now(fixedClock), 4L));

		assertThatThrownBy(() -> importService.confirm(admin, new CustomerImportConfirmRequest(
				conflictPreview.jobId(), "idem-ver", List.of(), true, List.of(2))))
				.isInstanceOf(OptimisticLockingFailureException.class)
				.hasMessageContaining("版本冲突");
		verify(customerService, never()).updateCustomerWithExpectedVersion(eq(admin), eq(targetId), any(Long.class), any());

		// 3. 已批准 SUSPECTED_DUPLICATE 在确认前变为精确重复 -> 阻止重复创建
		UUID fuzzyId = UUID.randomUUID();
		when(importMapper.selectExistingCustomersForDuplicateCheck(orgId)).thenReturn(List.of(
				new ExistingCustomerDuplicateRow(fuzzyId, "远景智造有限公司", "PROPOSAL", sales2Id, "李强", null, null)));
		var storedSuspectJob = captureInsertedJob();
		var suspectPreview = importService.preview(admin, "suspect.csv", "客户名称,联系人邮箱\n远景智造,new@yj.com\n".getBytes(StandardCharsets.UTF_8));
		assertThat(suspectPreview.suspectedDuplicateRows()).isEqualTo(1);
		when(importMapper.selectJob(orgId, suspectPreview.jobId())).thenAnswer(inv -> storedSuspectJob.get());
		when(importMapper.claimJobForConfirm(eq(orgId), eq(suspectPreview.jobId()), eq("idem-suspect"), any(), any(), any())).thenReturn(1);
		// 确认前数据库出现了与该行完全同名的精确重复客户
		when(importMapper.selectExistingCustomersForDuplicateCheck(orgId)).thenReturn(List.of(
				new ExistingCustomerDuplicateRow(fuzzyId, "远景智造有限公司", "PROPOSAL", sales2Id, "李强", null, null),
				new ExistingCustomerDuplicateRow(UUID.randomUUID(), "远景智造", "LEAD", sales2Id, "李强", "new@yj.com", null)));

		var suspectResult = importService.confirm(admin, new CustomerImportConfirmRequest(
				suspectPreview.jobId(), "idem-suspect", List.of(2), false, List.of()));
		assertThat(suspectResult.importedCount()).isZero();
		assertThat(suspectResult.skippedCount()).isEqualTo(1);
		verify(customerService, never()).createCustomer(eq(admin), any());

		// 4. finishJob 影响行数 != 1 时必须抛异常回滚整个业务事务
		when(importMapper.selectExistingCustomersForDuplicateCheck(orgId)).thenReturn(List.of());
		var storedZeroJob = captureInsertedJob();
		var zeroPreview = importService.preview(admin, "zero.csv", "客户名称\n零更新回滚客户\n".getBytes(StandardCharsets.UTF_8));
		when(importMapper.selectJob(orgId, zeroPreview.jobId())).thenAnswer(inv -> storedZeroJob.get());
		when(importMapper.claimJobForConfirm(eq(orgId), eq(zeroPreview.jobId()), eq("idem-zero"), any(), any(), any())).thenReturn(1);
		when(importMapper.finishJob(eq(orgId), eq(zeroPreview.jobId()), eq("COMPLETED"), anyInt(), anyInt(), anyInt(), anyInt(), any(), any()))
				.thenReturn(0);

		assertThatThrownBy(() -> importService.confirm(admin, new CustomerImportConfirmRequest(
				zeroPreview.jobId(), "idem-zero", List.of(), false, List.of())))
				.isInstanceOf(IllegalStateException.class)
				.hasMessageContaining("影响行数=0");

		// 5. purgeExpiredJobs 先回收超租约 PROCESSING 再清理非 PROCESSING 过期任务
		when(importMapper.reclaimExpiredProcessingJobs(any())).thenReturn(1);
		when(importMapper.deleteExpiredJobs(any())).thenReturn(2);
		importService.purgeExpiredJobs();
		verify(importMapper).reclaimExpiredProcessingJobs(fixedClock.instant());
		verify(importMapper).deleteExpiredJobs(fixedClock.instant());
	}

	private CustomerResponse sampleCustomer(UUID id, String name, UUID ownerId) {
		return new CustomerResponse(
				id, name, "https://example.com", "SaaS", "50-200",
				CustomerStage.QUALIFIED, CustomerStatus.ACTIVE, CustomerSource.IMPORT,
				ownerId, "负责人", 80, BigDecimal.valueOf(10000),
				"跟进", null, null,
				new PrimaryContactResponse("张经理", "a@example.com", "021-58881234"),
				Instant.now(fixedClock), Instant.now(fixedClock), 0L);
	}

	private static AuthPrincipal principal(UUID orgId, UUID memberId, String role, String name) {
		return new AuthPrincipal(
				UUID.randomUUID(), UUID.randomUUID(), orgId, memberId,
				role.toLowerCase() + "@example.com", name, "测试组织", role,
				Instant.parse("2026-12-31T00:00:00Z"));
	}
}
