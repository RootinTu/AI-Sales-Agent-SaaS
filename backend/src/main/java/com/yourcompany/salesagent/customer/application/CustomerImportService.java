package com.yourcompany.salesagent.customer.application;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import com.yourcompany.salesagent.audit.application.AuditLogCommand;
import com.yourcompany.salesagent.audit.application.AuditLogService;
import com.yourcompany.salesagent.auth.security.AuthPrincipal;
import com.yourcompany.salesagent.auth.security.BusinessAccess;
import com.yourcompany.salesagent.customer.api.CustomerImportConfirmRequest;
import com.yourcompany.salesagent.customer.api.CustomerImportJobResponse;
import com.yourcompany.salesagent.customer.api.CustomerImportPreviewResponse;
import com.yourcompany.salesagent.customer.api.CustomerImportPreviewResponse.FieldDiff;
import com.yourcompany.salesagent.customer.api.CustomerImportPreviewResponse.MatchedCustomerSummary;
import com.yourcompany.salesagent.customer.api.CustomerImportPreviewResponse.PreviewRow;
import com.yourcompany.salesagent.customer.api.CustomerResponse;
import com.yourcompany.salesagent.customer.api.CustomerUpsertRequest;
import com.yourcompany.salesagent.customer.domain.CustomerSource;
import com.yourcompany.salesagent.customer.domain.CustomerStage;
import com.yourcompany.salesagent.customer.domain.CustomerStatus;
import com.yourcompany.salesagent.customer.infrastructure.CustomerImportJobRow;
import com.yourcompany.salesagent.customer.infrastructure.CustomerImportMapper;
import com.yourcompany.salesagent.customer.infrastructure.ExistingCustomerDuplicateRow;
import com.yourcompany.salesagent.customer.infrastructure.ImportMemberCandidateRow;
import com.yourcompany.salesagent.forecast.application.ForecastService.ExportArtifact;
import com.yourcompany.salesagent.forecast.application.ForecastService.StreamingExport;
import com.yourcompany.salesagent.shared.api.PageResponse;
import com.yourcompany.salesagent.shared.spreadsheet.SpreadsheetCodec;

@Service
public class CustomerImportService {

	private static final Logger LOGGER = LoggerFactory.getLogger(CustomerImportService.class);
	private static final Duration JOB_TTL = Duration.ofHours(2);
	private static final Duration PROCESSING_LEASE = Duration.ofMinutes(10);
	private static final int LEASE_HEARTBEAT_INTERVAL = 200;
	private static final ZoneId DEFAULT_ZONE = ZoneId.of("Asia/Shanghai");
	private static final int PREVIEW_RESPONSE_LIMIT = 50;
	private static final int EXPORT_BATCH_SIZE = 500;
	private static final Pattern EMAIL_PATTERN = Pattern.compile("^[A-Za-z0-9._%+\\-]+@[A-Za-z0-9.\\-]+\\.[A-Za-z]{2,}$");
	private static final Pattern COMPANY_SUFFIX = Pattern.compile(
			"(股份有限公司|有限责任公司|有限公司|集团有限公司|集团|科技有限公司|科技|实业有限公司|贸易有限公司|[\\s\\p{Punct}（）()【】\\[\\]·—\\-])");

	private static final List<String> TEMPLATE_HEADERS = List.of(
			"客户名称", "企业官网", "所属行业", "企业规模", "客户阶段", "客户状态", "客户来源",
			"负责人", "客户评分", "预计价值", "下一步动作", "下次跟进时间",
			"联系人姓名", "联系人邮箱", "联系人电话");

	private static final Map<String, String> HEADER_ALIASES = buildHeaderAliases();

	private final CustomerImportMapper importMapper;
	private final CustomerService customerService;
	private final AuditLogService auditLogService;
	private final TransactionTemplate transactions;
	private final TransactionTemplate requiresNewTransactions;
	private final Clock clock;
	private final long maxFileBytes;
	private final int maxRows;

	public CustomerImportService(
			CustomerImportMapper importMapper,
			CustomerService customerService,
			AuditLogService auditLogService,
			PlatformTransactionManager transactionManager,
			Clock clock,
			@Value("${app.customer-import.max-file-bytes:10485760}") long maxFileBytes,
			@Value("${app.customer-import.max-rows:5000}") int maxRows) {
		this.importMapper = importMapper;
		this.customerService = customerService;
		this.auditLogService = auditLogService;
		this.transactions = new TransactionTemplate(transactionManager);
		this.requiresNewTransactions = new TransactionTemplate(transactionManager);
		this.requiresNewTransactions.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
		this.clock = clock;
		this.maxFileBytes = maxFileBytes;
		this.maxRows = maxRows;
	}

	public ExportArtifact generateTemplate(AuthPrincipal actor, String rawFormat) {
		BusinessAccess.organizationId(actor);
		boolean csv = "csv".equalsIgnoreCase(rawFormat);
		var sampleRows = List.of(
				List.of(
						"示例科技有限公司",
						"https://example.com",
						"工业制造",
						"100-500人",
						"需求确认",
						"有效",
						"批量导入",
						actor.displayName() == null ? "" : actor.displayName(),
						"85",
						"120000",
						"下周三安排产品演示",
						"2026-12-30 10:00",
						"张经理",
						"zhang@example.com",
						"021-58881234"));
		byte[] bytes;
		if (csv) {
			bytes = SpreadsheetCodec.writeCsv(TEMPLATE_HEADERS, sampleRows);
		}
		else {
			var guideHeaders = List.of("列名", "是否必填", "格式与取值说明");
			var guideRows = List.of(
					List.of("客户名称", "必填", "最多 255 字符，系统会校验文件内及组织库重复"),
					List.of("企业官网", "选填", "最多 500 字符"),
					List.of("所属行业", "选填", "最多 120 字符"),
					List.of("企业规模", "选填", "最多 40 字符，如 50-200人"),
					List.of("客户阶段", "选填", "初步接触(LEAD)/需求确认(QUALIFIED)/需求调研(DISCOVERY)/产品试用(DEMO)/方案确认(PROPOSAL)/商务谈判(NEGOTIATION)/已成交(WON)/已流失(LOST)，默认初步接触"),
					List.of("客户状态", "选填", "有效(ACTIVE)/已归档(ARCHIVED)，默认有效"),
					List.of("客户来源", "选填", "手工录入(MANUAL)/批量导入(IMPORT)/CRM(CRM)/对话(CHAT)/API(API)，默认批量导入"),
					List.of("负责人", "选填", "填写当前组织有效成员姓名或邮箱；同名成员请填邮箱；留空默认当前导入人"),
					List.of("客户评分", "选填", "0-100 整数"),
					List.of("预计价值", "选填", "非负数字，如 120000 或 120000.50"),
					List.of("下一步动作", "选填", "最多 500 字符"),
					List.of("下次跟进时间", "选填", "支持 Excel 日期或 yyyy-MM-dd / yyyy-MM-dd HH:mm"),
					List.of("联系人姓名", "选填", "最多 220 字符"),
					List.of("联系人邮箱", "选填", "标准邮箱格式，最多 320 字符"),
					List.of("联系人电话", "选填", "请按文本格式填写以保留前导 0 和国际区号，如 +86-13800138000"));
			bytes = SpreadsheetCodec.writeXlsx(List.of(
					new SpreadsheetCodec.SheetData("客户导入模板", TEMPLATE_HEADERS, sampleRows),
					new SpreadsheetCodec.SheetData("填写说明", guideHeaders, guideRows)));
		}
		var filename = csv ? "客户导入模板.csv" : "客户导入模板.xlsx";
		var mediaType = csv
				? "text/csv;charset=UTF-8"
				: "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
		return new ExportArtifact(filename, mediaType, bytes);
	}

	public CustomerImportPreviewResponse preview(AuthPrincipal actor, String rawFilename, byte[] fileBytes) {
		BusinessAccess.requireWriter(actor);
		var orgId = actor.organizationId();
		if (fileBytes == null || fileBytes.length == 0) {
			throw new CustomerValidationException("上传文件不能为空");
		}
		if (fileBytes.length > maxFileBytes) {
			throw new CustomerValidationException("导入文件超过大小限制（最大 " + (maxFileBytes / (1024 * 1024)) + "MB）");
		}
		var filename = sanitizeFilename(rawFilename);
		SpreadsheetCodec.ParsedTable table;
		try {
			table = SpreadsheetCodec.readTable(filename, fileBytes, maxRows, SpreadsheetCodec.DEFAULT_MAX_CELL_LENGTH);
		}
		catch (IllegalArgumentException exception) {
			throw new CustomerValidationException(exception.getMessage());
		}
		if (table.rows().isEmpty()) {
			throw new CustomerValidationException("导入文件中没有可处理的数据行");
		}

		Map<String, Integer> columnIndex = resolveAndValidateHeaders(table.headers());
		var members = importMapper.selectActiveMembers(orgId);
		var existingCustomers = importMapper.selectExistingCustomersForDuplicateCheck(orgId);
		var duplicateIndex = DuplicateIndex.from(existingCustomers);

		var parsedRows = new ArrayList<Map<String, Object>>();
		var previewRows = new ArrayList<PreviewRow>();
		var seenNamesInFile = new HashMap<String, Integer>();
		var seenEmailsInFile = new HashMap<String, Integer>();
		var seenPhonesInFile = new HashMap<String, Integer>();

		int validCount = 0;
		int exactDupCount = 0;
		int suspectedDupCount = 0;
		int errorCount = 0;

		for (var rawRow : table.rows()) {
			int lineNo = rawRow.lineNumber();
			var cells = rawRow.cells();

			var name = cellValue(cells, columnIndex.get("name"));
			var website = cellValue(cells, columnIndex.get("website"));
			var industry = cellValue(cells, columnIndex.get("industry"));
			var employeeRange = cellValue(cells, columnIndex.get("employeeRange"));
			var rawStage = cellValue(cells, columnIndex.get("stage"));
			var rawStatus = cellValue(cells, columnIndex.get("status"));
			var rawSource = cellValue(cells, columnIndex.get("source"));
			var rawOwner = cellValue(cells, columnIndex.get("owner"));
			var rawScore = cellValue(cells, columnIndex.get("score"));
			var rawEstimated = cellValue(cells, columnIndex.get("estimatedValue"));
			var nextAction = cellValue(cells, columnIndex.get("nextAction"));
			var rawFollowUp = cellValue(cells, columnIndex.get("nextFollowUpAt"));
			var contactName = cellValue(cells, columnIndex.get("primaryContactName"));
			var contactEmail = cellValue(cells, columnIndex.get("primaryContactEmail"));
			var contactPhone = cellValue(cells, columnIndex.get("primaryContactPhone"));

			var validationError = validateAndParseRow(
					actor, members, name, website, industry, employeeRange,
					rawStage, rawStatus, rawSource, rawOwner, rawScore, rawEstimated,
					nextAction, rawFollowUp, contactName, contactEmail, contactPhone);

			if (validationError.errorField() != null) {
				errorCount++;
				var rowRecord = buildStoredRow(
						lineNo, "ERROR", name, website, industry, employeeRange,
						null, null, null, null, null, null, null,
						nextAction, null, contactName, contactEmail, contactPhone,
						validationError.errorField(), validationError.errorReason(), List.of(), List.of());
				parsedRows.add(rowRecord);
				if (previewRows.size() < PREVIEW_RESPONSE_LIMIT) {
					previewRows.add(new PreviewRow(
							lineNo, "ERROR", name, industry, rawStage, rawOwner,
							contactName, contactEmail, contactPhone,
							validationError.errorField(), validationError.errorReason(), List.of(), List.of()));
				}
				continue;
			}

			var parsed = validationError.parsed();
			var normalizedName = normalizeExactName(parsed.name());
			var fuzzyName = normalizeFuzzyName(parsed.name());
			var normalizedEmail = normalizeEmail(parsed.primaryContactEmail());
			var normalizedPhone = normalizePhone(parsed.primaryContactPhone());

			String status = "VALID";
			String errorField = null;
			String errorReason = null;
			var matches = new ArrayList<MatchedCustomerSummary>();

			// 1. 检查文件内部重复
			Integer fileDupLine = seenNamesInFile.get(normalizedName);
			if (fileDupLine != null) {
				status = "EXACT_DUPLICATE";
				errorField = "客户名称";
				errorReason = "与导入文件第 " + fileDupLine + " 行客户名称重复";
			}
			else if (normalizedEmail != null && seenEmailsInFile.containsKey(normalizedEmail)) {
				status = "EXACT_DUPLICATE";
				errorField = "联系人邮箱";
				errorReason = "与导入文件第 " + seenEmailsInFile.get(normalizedEmail) + " 行联系人邮箱重复";
			}
			else if (normalizedPhone != null && seenPhonesInFile.containsKey(normalizedPhone)) {
				status = "EXACT_DUPLICATE";
				errorField = "联系人电话";
				errorReason = "与导入文件第 " + seenPhonesInFile.get(normalizedPhone) + " 行联系人电话重复";
			}

			// 2. 检查当前组织已有客户重复
			if ("VALID".equals(status)) {
				var exactDbMatches = duplicateIndex.findExact(normalizedName, normalizedEmail, normalizedPhone);
				if (exactDbMatches.size() == 1) {
					status = "EXACT_DUPLICATE";
					matches.addAll(exactDbMatches);
					errorField = "客户名称";
					errorReason = "与组织已有客户确定重复：" + exactDbMatches.get(0).name() + "（" + exactDbMatches.get(0).matchReason() + "）";
				}
				else if (exactDbMatches.size() > 1) {
					status = "SUSPECTED_DUPLICATE";
					matches.addAll(exactDbMatches);
					errorField = "重复校验";
					errorReason = "匹配到多个组织已有客户（" + exactDbMatches.size() + " 条），请人工确认";
				}
				else {
					var fuzzyMatches = duplicateIndex.findFuzzy(fuzzyName);
					if (!fuzzyMatches.isEmpty()) {
						status = "SUSPECTED_DUPLICATE";
						matches.addAll(fuzzyMatches);
						errorField = "客户名称";
						errorReason = "与组织已有客户名称高度相似，请人工确认是否仍需导入";
					}
				}
			}

			seenNamesInFile.putIfAbsent(normalizedName, lineNo);
			if (normalizedEmail != null) seenEmailsInFile.putIfAbsent(normalizedEmail, lineNo);
			if (normalizedPhone != null) seenPhonesInFile.putIfAbsent(normalizedPhone, lineNo);

			switch (status) {
				case "VALID" -> validCount++;
				case "EXACT_DUPLICATE" -> exactDupCount++;
				case "SUSPECTED_DUPLICATE" -> suspectedDupCount++;
				default -> errorCount++;
			}

			List<FieldDiff> fieldDiffs = List.of();
			if ("EXACT_DUPLICATE".equals(status) && matches.size() == 1) {
				var existingRow = duplicateIndex.findById(matches.get(0).id());
				if (existingRow != null) {
					fieldDiffs = computeFieldDiffs(existingRow, parsed);
				}
			}

			parsedRows.add(buildStoredRow(
					lineNo, status, parsed.name(), parsed.website(), parsed.industry(), parsed.employeeRange(),
					parsed.stage() == null ? null : parsed.stage().name(),
					parsed.status() == null ? null : parsed.status().name(),
					parsed.source() == null ? null : parsed.source().name(),
					parsed.ownerMemberId() == null ? null : parsed.ownerMemberId().toString(),
					parsed.ownerName(), parsed.score(), parsed.estimatedValue(),
					parsed.nextAction(), parsed.nextFollowUpAt() == null ? null : parsed.nextFollowUpAt().toString(),
					parsed.primaryContactName(), parsed.primaryContactEmail(), parsed.primaryContactPhone(),
					errorField, errorReason, matches, fieldDiffs));

			if (previewRows.size() < PREVIEW_RESPONSE_LIMIT) {
				previewRows.add(new PreviewRow(
						lineNo, status, parsed.name(), parsed.industry(),
						parsed.stage() == null ? null : parsed.stage().name(), parsed.ownerName(),
						parsed.primaryContactName(), parsed.primaryContactEmail(), parsed.primaryContactPhone(),
						errorField, errorReason, matches, fieldDiffs));
			}
		}

		var jobId = UUID.randomUUID();
		var now = clock.instant();
		var expiresAt = now.plus(JOB_TTL);
		var sha256 = sha256Hex(fileBytes);
		Map<String, Object> payload = new LinkedHashMap<>();
		payload.put("rows", parsedRows);

		int totalRows = table.rows().size();
		int finalValid = validCount;
		int finalExact = exactDupCount;
		int finalSuspected = suspectedDupCount;
		int finalErrors = errorCount;
		transactions.executeWithoutResult(tx -> importMapper.insertJob(
				jobId, orgId, actor.memberId(), filename, sha256,
				totalRows, finalValid, finalExact, finalSuspected, finalErrors,
				payload, now, expiresAt));

		return new CustomerImportPreviewResponse(
				jobId, filename, sha256, "PREVIEWED",
				totalRows, validCount, exactDupCount, suspectedDupCount, errorCount,
				PREVIEW_RESPONSE_LIMIT, expiresAt, previewRows);
	}

	@SuppressWarnings("unchecked")
	public CustomerImportJobResponse confirm(AuthPrincipal actor, CustomerImportConfirmRequest request) {
		BusinessAccess.requireWriter(actor);
		var orgId = actor.organizationId();
		var now = clock.instant();

		var confirmKey = StringUtils.hasText(request.idempotencyKey())
				? request.idempotencyKey().strip()
				: "job:" + request.jobId();
		var confirmRequestHash = computeConfirmRequestHash(request);

		// 幂等性校验：幂等键必须严格绑定 jobId 和确认请求内容；跨任务或变更参数复用必须返回 409 Conflict
		var existingByKey = importMapper.selectJobByConfirmKey(orgId, confirmKey);
		if (existingByKey != null) {
			if (!Objects.equals(existingByKey.id(), request.jobId())) {
				throw new ResponseStatusException(HttpStatus.CONFLICT, "该幂等键已被其他导入任务占用，禁止跨任务复用");
			}
			verifyJobAccess(actor, existingByKey);
			if (existingByKey.confirmRequestHash() != null && !existingByKey.confirmRequestHash().equals(confirmRequestHash)) {
				throw new ResponseStatusException(HttpStatus.CONFLICT, "该幂等键对应的确认参数已发生变化，禁止修改参数后复用同一幂等键");
			}
			if ("COMPLETED".equals(existingByKey.status())) {
				return toJobResponse(existingByKey);
			}
			if ("PROCESSING".equals(existingByKey.status())) {
				throw new ResponseStatusException(HttpStatus.CONFLICT, "该导入任务正在执行中，请勿重复提交");
			}
			throw new ResponseStatusException(HttpStatus.CONFLICT, "该幂等键对应的导入任务已结束（状态：" + existingByKey.status() + "），请重新预检后发起新导入");
		}

		var job = importMapper.selectJob(orgId, request.jobId());
		if (job == null) {
			throw new ResponseStatusException(HttpStatus.NOT_FOUND, "未找到导入预览任务，请重新上传文件");
		}
		verifyJobAccess(actor, job);
		if ("COMPLETED".equals(job.status())) {
			throw new ResponseStatusException(HttpStatus.CONFLICT, "该导入任务已完成，请勿重复确认");
		}
		if ("PROCESSING".equals(job.status())) {
			throw new ResponseStatusException(HttpStatus.CONFLICT, "该导入任务正在执行中，请勿重复提交");
		}
		if (job.expiresAt() != null && !job.expiresAt().isAfter(now)) {
			throw new ResponseStatusException(HttpStatus.CONFLICT, "导入预览已过期，请重新上传文件并预检");
		}

		var leaseUntil = now.plus(PROCESSING_LEASE);
		Integer claimed = requiresNewTransactions.execute(tx -> importMapper.claimJobForConfirm(
				orgId, job.id(), confirmKey, confirmRequestHash, now, leaseUntil));
		if (claimed == null || claimed == 0) {
			throw new ResponseStatusException(HttpStatus.CONFLICT, "该导入任务已被处理或已过期，请刷新后确认");
		}

		var rawRows = job.previewPayload() == null ? List.<Map<String, Object>>of()
				: castMapList(job.previewPayload().get("rows"));
		var approvedSuspected = new HashSet<Integer>(
				request.importSuspectedRowNumbers() == null ? List.of() : request.importSuspectedRowNumbers());
		var updateRowSet = new HashSet<Integer>(
				request.updateRowNumbers() == null ? List.of() : request.updateRowNumbers());

		var activeMembers = importMapper.selectActiveMembers(orgId);
		var validMemberIds = new HashSet<UUID>();
		for (var m : activeMembers) {
			validMemberIds.add(m.id());
		}

		ConfirmOutcome committedOutcome = null;
		Instant completedAt = null;
		String finalMessage = null;
		boolean businessCommitted = false;
		try {
			// 在同一个数据库事务内：
			// 1. 获取组织级咨询锁，串行化并发导入任务，防止并发竞态创建重复客户；
			// 2. 校验已有客户版本冲突，禁止静默覆盖预览后被他人修改的客户字段；
			// 3. 对所有新增行（含已批准的 SUSPECTED_DUPLICATE）重新执行精确重复校验；
			// 4. 校验 finishJob 影响行数必须等于 1，否则抛出异常回滚全部客户写入。
			committedOutcome = transactions.execute(tx -> {
				importMapper.lockOrganizationForImport(orgId);
				var liveExisting = DuplicateIndex.from(importMapper.selectExistingCustomersForDuplicateCheck(orgId));
				int imported = 0;
				int updated = 0;
				int skipped = 0;
				int failed = 0;
				int processed = 0;
				var runtimeIssues = new ArrayList<Map<String, Object>>();

				for (var row : rawRows) {
					processed++;
					if (processed % LEASE_HEARTBEAT_INTERVAL == 0) {
						try {
							requiresNewTransactions.executeWithoutResult(ltx -> importMapper.refreshJobLease(
									orgId, job.id(), clock.instant().plus(PROCESSING_LEASE)));
						}
						catch (RuntimeException leaseError) {
							LOGGER.warn("Failed to renew lease for import job {}: {}", job.id(), leaseError.getMessage());
						}
					}

					int lineNo = toInt(row.get("lineNumber"), 0);
					String rowStatus = String.valueOf(row.getOrDefault("status", "ERROR"));
					String name = asString(row.get("name"));

					if ("ERROR".equals(rowStatus)) {
						skipped++;
						continue;
					}
					if ("SUSPECTED_DUPLICATE".equals(rowStatus) && !approvedSuspected.contains(lineNo)) {
						skipped++;
						continue;
					}
					if ("EXACT_DUPLICATE".equals(rowStatus)) {
						if (request.updateExisting() && updateRowSet.contains(lineNo)) {
							var matchedList = castMapList(row.get("matchedCustomers"));
							if (matchedList.size() == 1 && matchedList.get(0).get("id") != null) {
								var matchedEntry = matchedList.get(0);
								var targetCustomerId = UUID.fromString(String.valueOf(matchedEntry.get("id")));
								Long expectedVersion = toNullableLong(matchedEntry.get("expectedVersion"));
								var currentCustomer = customerService.findCustomer(actor, targetCustomerId);
								if (expectedVersion != null && currentCustomer.version() != expectedVersion) {
									throw new OptimisticLockingFailureException(
											"第 " + lineNo + " 行客户「" + currentCustomer.name() + "」在预览后已被其他成员修改（版本冲突），已阻止静默覆盖，请重新预检");
								}
								var merged = mergeNonEmptyForUpdate(currentCustomer, row);
								long versionToLock = expectedVersion != null ? expectedVersion : currentCustomer.version();
								customerService.updateCustomerWithExpectedVersion(actor, targetCustomerId, versionToLock, merged);
								updated++;
								continue;
							}
						}
						skipped++;
						continue;
					}

					// VALID 以及已批准的 SUSPECTED_DUPLICATE：写入前一律再次校验最新权限、负责人有效性及精确重复
					var ownerId = parseUuid(asString(row.get("ownerMemberId")));
					if (ownerId != null && !validMemberIds.contains(ownerId)) {
						failed++;
						runtimeIssues.add(Map.of("lineNumber", lineNo, "customerName", name == null ? "" : name,
								"field", "负责人", "reason", "执行前复核失败：负责人已停用或不属于当前组织"));
						continue;
					}
					if (ownerId != null && !BusinessAccess.isManager(actor) && !ownerId.equals(actor.memberId())) {
						failed++;
						runtimeIssues.add(Map.of("lineNumber", lineNo, "customerName", name == null ? "" : name,
								"field", "负责人", "reason", "执行前复核失败：当前角色无权分配给其他负责人"));
						continue;
					}
					var liveExact = liveExisting.findExact(
							normalizeExactName(name),
							normalizeEmail(asString(row.get("primaryContactEmail"))),
							normalizePhone(asString(row.get("primaryContactPhone"))));
					if (!liveExact.isEmpty()) {
						skipped++;
						runtimeIssues.add(Map.of("lineNumber", lineNo, "customerName", name == null ? "" : name,
								"field", "客户名称", "reason", "执行前复核发现已存在精确重复客户，已阻止重复创建"));
						continue;
					}

					var upsert = toCreateRequest(row);
					var created = customerService.createCustomer(actor, upsert);
					liveExisting.addCreated(created);
					imported++;
				}

				var txCompletedAt = clock.instant();
				var message = String.format("导入完成：新增 %d 条，更新 %d 条，跳过 %d 条，失败 %d 条",
						imported, updated, skipped, failed);
				var summaryMap = new LinkedHashMap<String, Object>();
				summaryMap.put("message", message);
				summaryMap.put("runtimeIssues", runtimeIssues);

				int updatedJobs = importMapper.finishJob(
						orgId, job.id(), "COMPLETED",
						imported, updated, skipped, failed,
						summaryMap, txCompletedAt);
				if (updatedJobs != 1) {
					throw new IllegalStateException("导入任务终态更新失败（影响行数=" + updatedJobs + "），全部客户写入已回滚");
				}

				return new ConfirmOutcome(imported, updated, skipped, failed, runtimeIssues, txCompletedAt, message);
			});
			businessCommitted = true;
			completedAt = committedOutcome.completedAt();
			finalMessage = committedOutcome.message();
		}
		catch (RuntimeException exception) {
			LOGGER.warn("Customer bulk import transaction rolled back for job {}: {}", job.id(), exception.getMessage());
			var failSummary = Map.<String, Object>of("message", "导入事务已回滚，未产生部分写入：" + exception.getMessage());
			try {
				requiresNewTransactions.executeWithoutResult(tx -> importMapper.finishJob(
						orgId, job.id(), "FAILED", 0, 0, job.totalRows(), job.totalRows(), failSummary, clock.instant()));
			}
			catch (RuntimeException finishError) {
				LOGGER.error("Failed to mark rolled-back import job {} as FAILED: {}", job.id(), finishError.getMessage());
			}
			try {
				auditLogService.record(new AuditLogCommand(
						orgId, actor.memberId(), actor.email(),
						"CUSTOMER_BULK_IMPORT", "CUSTOMER_IMPORT", job.id().toString(), "FAILED",
						null, null, null,
						Map.of("fileSha256", job.fileSha256(), "reason", truncate(exception.getMessage(), 300)),
						clock.instant()));
			}
			catch (RuntimeException auditError) {
				LOGGER.warn("Failed to record failure audit for import job {}: {}", job.id(), auditError.getMessage());
			}
			throw exception;
		}

		// 业务与 COMPLETED 状态已提交后，审计日志与结果回查采用容错策略，绝不再将已提交任务误标为 FAILED
		if (businessCommitted && committedOutcome != null) {
			try {
				auditLogService.record(new AuditLogCommand(
						orgId, actor.memberId(), actor.email(),
						"CUSTOMER_BULK_IMPORT", "CUSTOMER_IMPORT", job.id().toString(), "SUCCEEDED",
						null, null, null,
						Map.of(
								"fileSha256", job.fileSha256(),
								"totalRows", job.totalRows(),
								"importedCount", committedOutcome.imported(),
								"updatedCount", committedOutcome.updated(),
								"skippedCount", committedOutcome.skipped(),
								"failedCount", committedOutcome.failed()),
						completedAt));
			}
			catch (RuntimeException auditError) {
				LOGGER.warn("Import job {} committed successfully, but audit log write failed: {}", job.id(), auditError.getMessage());
			}

			try {
				var refreshed = importMapper.selectJob(orgId, job.id());
				if (refreshed != null) {
					return toJobResponse(refreshed);
				}
			}
			catch (RuntimeException readError) {
				LOGGER.warn("Import job {} committed successfully, fallback to in-memory response: {}", job.id(), readError.getMessage());
			}
			return new CustomerImportJobResponse(
					job.id(), job.filename(), job.fileSha256(), "COMPLETED",
					job.totalRows(), job.validRows(), job.exactDuplicateRows(), job.suspectedDuplicateRows(), job.errorRows(),
					committedOutcome.imported(), committedOutcome.updated(), committedOutcome.skipped(), committedOutcome.failed(),
					finalMessage, job.createdAt(), now, completedAt, job.expiresAt());
		}
		throw new IllegalStateException("导入任务未产生预期结果");
	}

	public PageResponse<PreviewRow> listPreviewRows(
			AuthPrincipal actor,
			UUID jobId,
			String rawStatus,
			int page,
			int size) {
		var orgId = BusinessAccess.organizationId(actor);
		var job = importMapper.selectJob(orgId, jobId);
		if (job == null) {
			throw new ResponseStatusException(HttpStatus.NOT_FOUND, "未找到导入任务");
		}
		verifyJobAccess(actor, job);

		var filterStatus = StringUtils.hasText(rawStatus) ? rawStatus.strip().toUpperCase(Locale.ROOT) : "ALL";
		var rawRows = job.previewPayload() == null ? List.<Map<String, Object>>of()
				: castMapList(job.previewPayload().get("rows"));

		var matched = new ArrayList<Map<String, Object>>();
		for (var row : rawRows) {
			String rowStatus = String.valueOf(row.getOrDefault("status", ""));
			if ("ALL".equals(filterStatus) || filterStatus.equals(rowStatus)) {
				matched.add(row);
			}
		}

		int safePage = Math.max(0, page);
		int safeSize = Math.max(1, Math.min(200, size));
		int total = matched.size();
		int totalPages = total == 0 ? 0 : (int) Math.ceil((double) total / safeSize);
		int from = Math.min(safePage * safeSize, total);
		int to = Math.min(from + safeSize, total);

		var items = new ArrayList<PreviewRow>(to - from);
		for (int i = from; i < to; i++) {
			items.add(toPreviewRow(matched.get(i)));
		}

		return new PageResponse<>(
				items,
				safePage,
				safeSize,
				total,
				totalPages,
				safePage == 0,
				totalPages == 0 || safePage + 1 >= totalPages);
	}

	public CustomerImportJobResponse getJob(AuthPrincipal actor, UUID jobId) {
		var orgId = BusinessAccess.organizationId(actor);
		var job = importMapper.selectJob(orgId, jobId);
		if (job == null) {
			throw new ResponseStatusException(HttpStatus.NOT_FOUND, "未找到导入任务");
		}
		verifyJobAccess(actor, job);
		return toJobResponse(job);
	}

	public ExportArtifact exportJobErrors(AuthPrincipal actor, UUID jobId, String rawFormat) {
		var orgId = BusinessAccess.organizationId(actor);
		var job = importMapper.selectJob(orgId, jobId);
		if (job == null) {
			throw new ResponseStatusException(HttpStatus.NOT_FOUND, "未找到导入任务");
		}
		verifyJobAccess(actor, job);
		var rawRows = job.previewPayload() == null ? List.<Map<String, Object>>of()
				: castMapList(job.previewPayload().get("rows"));
		var runtimeIssues = job.resultSummary() == null ? List.<Map<String, Object>>of()
				: castMapList(job.resultSummary().get("runtimeIssues"));

		var headers = List.of("行号", "状态", "客户名称", "错误/冲突字段", "原因说明", "联系人邮箱", "联系人电话");
		var rows = new ArrayList<List<String>>();
		for (var row : rawRows) {
			var status = String.valueOf(row.getOrDefault("status", ""));
			if ("VALID".equals(status)) {
				continue;
			}
			rows.add(List.of(
					String.valueOf(row.getOrDefault("lineNumber", "")),
					statusLabel(status),
					nonNull(asString(row.get("name"))),
					nonNull(asString(row.get("errorField"))),
					nonNull(asString(row.get("errorReason"))),
					nonNull(asString(row.get("primaryContactEmail"))),
					nonNull(asString(row.get("primaryContactPhone")))));
		}
		for (var issue : runtimeIssues) {
			rows.add(List.of(
					String.valueOf(issue.getOrDefault("lineNumber", "")),
					"执行失败/跳过",
					nonNull(asString(issue.get("customerName"))),
					nonNull(asString(issue.get("field"))),
					nonNull(asString(issue.get("reason"))),
					"", ""));
		}

		boolean csv = "csv".equalsIgnoreCase(rawFormat);
		var stamp = DateTimeFormatter.ofPattern("yyyyMMdd").format(clock.instant().atZone(DEFAULT_ZONE));
		byte[] bytes = csv
				? SpreadsheetCodec.writeCsv(headers, rows)
				: SpreadsheetCodec.writeXlsx(List.of(new SpreadsheetCodec.SheetData("导入错误与跳过明细", headers, rows)));
		var filename = "客户导入错误明细_" + stamp + (csv ? ".csv" : ".xlsx");
		var mediaType = csv
				? "text/csv;charset=UTF-8"
				: "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
		return new ExportArtifact(filename, mediaType, bytes);
	}

	public StreamingExport prepareCustomerExport(
			AuthPrincipal actor,
			String keyword,
			CustomerStage stage,
			CustomerStatus status,
			String rawFormat) {
		var orgId = BusinessAccess.organizationId(actor);
		var now = clock.instant();
		var stamp = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss").format(now.atZone(DEFAULT_ZONE));
		var exportedAt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").format(now.atZone(DEFAULT_ZONE));
		var safeKeyword = keyword == null ? "" : keyword;

		// 先探测首屏获取精确总行数（同时作为流式输出第一批），避免全量累积到内存 List
		var firstBatch = customerService.findCustomers(actor, safeKeyword, stage, status, 0, EXPORT_BATCH_SIZE);
		long totalRows = firstBatch == null ? 0L : Math.max(firstBatch.getTotal(), firstBatch.getRecords().size());

		var headers = new ArrayList<>(TEMPLATE_HEADERS);
		headers.add("最近更新时间");
		boolean csv = "csv".equalsIgnoreCase(rawFormat);

		java.util.function.Consumer<java.util.function.Consumer<List<String>>> customerStreamer = rowConsumer -> {
			int page = 0;
			var currentBatch = firstBatch;
			while (currentBatch != null && !currentBatch.getRecords().isEmpty()) {
				for (var c : currentBatch.getRecords()) {
					rowConsumer.accept(List.of(
							nonNull(c.name()),
							nonNull(c.website()),
							nonNull(c.industry()),
							nonNull(c.employeeRange()),
							c.stage() == null ? "" : c.stage().name(),
							c.status() == null ? "" : c.status().name(),
							c.source() == null ? "" : c.source().name(),
							nonNull(c.ownerName()),
							c.score() == null ? "" : String.valueOf(c.score()),
							c.estimatedValue() == null ? "" : c.estimatedValue().stripTrailingZeros().toPlainString(),
							nonNull(c.nextAction()),
							c.nextFollowUpAt() == null ? "" : DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").format(c.nextFollowUpAt().atZone(DEFAULT_ZONE)),
							c.primaryContact() == null ? "" : nonNull(c.primaryContact().name()),
							c.primaryContact() == null ? "" : nonNull(c.primaryContact().email()),
							c.primaryContact() == null ? "" : nonNull(c.primaryContact().phone()),
							c.updatedAt() == null ? "" : DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").format(c.updatedAt().atZone(DEFAULT_ZONE))));
				}
				if (currentBatch.getCurrent() >= currentBatch.getPages()
						|| currentBatch.getRecords().size() < EXPORT_BATCH_SIZE) {
					break;
				}
				page++;
				currentBatch = customerService.findCustomers(actor, safeKeyword, stage, status, page, EXPORT_BATCH_SIZE);
			}
		};

		var metaHeaders = List.of("导出项", "说明");
		var metaRows = List.of(
				List.of("导出时间", exportedAt + " (" + DEFAULT_ZONE.getId() + ")"),
				List.of("关键词筛选", StringUtils.hasText(safeKeyword) ? safeKeyword.strip() : "全部"),
				List.of("阶段筛选", stage == null ? "全部" : stage.name()),
				List.of("状态筛选", status == null ? "全部" : status.name()),
				List.of("匹配总条数", String.valueOf(totalRows)),
				List.of("导出完整性", "已流式导出授权范围内全部匹配记录，无行数截断"));

		StreamingResponseBody body = out -> {
			if (csv) {
				SpreadsheetCodec.writeCsvStream(out, headers, customerStreamer);
			}
			else {
				SpreadsheetCodec.writeXlsxStream(out, List.of(
						new SpreadsheetCodec.StreamingSheet("客户列表", headers, customerStreamer),
						SpreadsheetCodec.StreamingSheet.ofStatic("导出说明", metaHeaders, metaRows)));
			}
		};

		var filename = "客户列表_" + stamp + (csv ? ".csv" : ".xlsx");
		var mediaType = csv
				? "text/csv;charset=UTF-8"
				: "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
		var contentScope = csv
				? "CSV：包含授权范围内全部匹配客户列表"
				: "XLSX：包含全部匹配客户列表与导出说明两个工作表";

		auditLogService.record(new AuditLogCommand(
				orgId, actor.memberId(), actor.email(),
				"CUSTOMER_EXPORT", "CUSTOMER", "EXPORT", "SUCCEEDED",
				null, null, null,
				Map.of("format", csv ? "csv" : "xlsx", "rowCount", totalRows, "truncated", false),
				now));

		return new StreamingExport(filename, mediaType, totalRows, false, contentScope, body);
	}

	public ExportArtifact exportCustomers(
			AuthPrincipal actor,
			String keyword,
			CustomerStage stage,
			CustomerStatus status,
			String rawFormat) {
		var streaming = prepareCustomerExport(actor, keyword, stage, status, rawFormat);
		try (var baos = new ByteArrayOutputStream()) {
			streaming.body().writeTo(baos);
			return new ExportArtifact(streaming.filename(), streaming.mediaType(), baos.toByteArray());
		}
		catch (IOException exception) {
			throw new IllegalStateException("导出客户列表失败", exception);
		}
	}

	@Scheduled(fixedDelayString = "${app.customer-import.cleanup-interval-ms:3600000}", initialDelayString = "120000")
	public void purgeExpiredJobs() {
		try {
			var now = clock.instant();
			int reclaimed = importMapper.reclaimExpiredProcessingJobs(now);
			if (reclaimed > 0) {
				LOGGER.warn("Reclaimed {} stale PROCESSING customer import jobs whose lease expired", reclaimed);
			}
			int deleted = importMapper.deleteExpiredJobs(now);
			if (deleted > 0) {
				LOGGER.info("Purged {} expired non-processing customer import jobs", deleted);
			}
		}
		catch (RuntimeException exception) {
			LOGGER.warn("Failed to purge expired customer import jobs", exception);
		}
	}

	private void verifyJobAccess(AuthPrincipal actor, CustomerImportJobRow job) {
		if (!Objects.equals(job.organizationId(), actor.organizationId())) {
			throw new AccessDeniedException("无权访问其他组织的导入任务");
		}
		boolean isAdmin = List.of("OWNER", "ADMIN").contains(actor.role());
		if (!isAdmin && !Objects.equals(job.createdByMemberId(), actor.memberId())) {
			throw new AccessDeniedException("仅任务发起人或管理员可操作该导入任务");
		}
	}

	private Map<String, Integer> resolveAndValidateHeaders(List<String> headers) {
		var mapped = new LinkedHashMap<String, Integer>();
		var seenRawHeaders = new HashSet<String>();
		for (int i = 0; i < headers.size(); i++) {
			var raw = headers.get(i) == null ? "" : headers.get(i).strip();
			if (raw.isEmpty()) {
				continue;
			}
			var normalized = raw.toLowerCase(Locale.ROOT);
			if (!seenRawHeaders.add(normalized)) {
				throw new CustomerValidationException("表头存在重复列名：「" + raw + "」，请去重后重新上传");
			}
			var field = HEADER_ALIASES.get(normalized);
			if (field != null) {
				if (mapped.containsKey(field)) {
					throw new CustomerValidationException("表头存在指向同一字段的重复列：「" + raw + "」");
				}
				mapped.put(field, i);
			}
		}
		if (!mapped.containsKey("name")) {
			throw new CustomerValidationException("缺少必填列「客户名称」，请先下载标准导入模板");
		}
		return mapped;
	}

	private RowValidationResult validateAndParseRow(
			AuthPrincipal actor,
			List<ImportMemberCandidateRow> members,
			String name,
			String website,
			String industry,
			String employeeRange,
			String rawStage,
			String rawStatus,
			String rawSource,
			String rawOwner,
			String rawScore,
			String rawEstimated,
			String nextAction,
			String rawFollowUp,
			String contactName,
			String contactEmail,
			String contactPhone) {
		if (!StringUtils.hasText(name)) {
			return RowValidationResult.error("客户名称", "客户名称不能为空");
		}
		var trimmedName = name.strip();
		if (trimmedName.length() > 255) {
			return RowValidationResult.error("客户名称", "客户名称不能超过 255 个字符");
		}
		if (website != null && website.length() > 500) {
			return RowValidationResult.error("企业官网", "企业官网不能超过 500 个字符");
		}
		if (industry != null && industry.length() > 120) {
			return RowValidationResult.error("所属行业", "所属行业不能超过 120 个字符");
		}
		if (employeeRange != null && employeeRange.length() > 40) {
			return RowValidationResult.error("企业规模", "企业规模不能超过 40 个字符");
		}
		if (nextAction != null && nextAction.length() > 500) {
			return RowValidationResult.error("下一步动作", "下一步动作不能超过 500 个字符");
		}
		if (contactName != null && contactName.length() > 220) {
			return RowValidationResult.error("联系人姓名", "联系人姓名不能超过 220 个字符");
		}
		if (StringUtils.hasText(contactEmail)) {
			if (contactEmail.length() > 320 || !EMAIL_PATTERN.matcher(contactEmail).matches()) {
				return RowValidationResult.error("联系人邮箱", "邮箱格式不正确：" + contactEmail);
			}
		}
		if (StringUtils.hasText(contactPhone) && contactPhone.length() > 50) {
			return RowValidationResult.error("联系人电话", "联系人电话不能超过 50 个字符");
		}

		CustomerStage stage;
		try {
			stage = parseStage(rawStage);
		}
		catch (IllegalArgumentException exception) {
			return RowValidationResult.error("客户阶段", exception.getMessage());
		}

		CustomerStatus status;
		try {
			status = parseStatus(rawStatus);
		}
		catch (IllegalArgumentException exception) {
			return RowValidationResult.error("客户状态", exception.getMessage());
		}

		CustomerSource source;
		try {
			source = parseSource(rawSource);
		}
		catch (IllegalArgumentException exception) {
			return RowValidationResult.error("客户来源", exception.getMessage());
		}

		Integer score = null;
		if (StringUtils.hasText(rawScore)) {
			try {
				var dec = new BigDecimal(rawScore);
				if (dec.stripTrailingZeros().scale() > 0) {
					return RowValidationResult.error("客户评分", "客户评分必须为 0 到 100 的整数");
				}
				int val = dec.intValueExact();
				if (val < 0 || val > 100) {
					return RowValidationResult.error("客户评分", "客户评分需在 0 到 100 之间");
				}
				score = val;
			}
			catch (RuntimeException exception) {
				return RowValidationResult.error("客户评分", "客户评分格式不正确：" + rawScore);
			}
		}

		BigDecimal estimatedValue = null;
		if (StringUtils.hasText(rawEstimated)) {
			try {
				var cleanedAmount = rawEstimated.replace(",", "").replace("¥", "").replace("￥", "").strip();
				var dec = new BigDecimal(cleanedAmount);
				if (dec.compareTo(BigDecimal.ZERO) < 0) {
					return RowValidationResult.error("预计价值", "预计价值不能为负数");
				}
				estimatedValue = dec;
			}
			catch (NumberFormatException exception) {
				return RowValidationResult.error("预计价值", "预计价值不是有效数字：" + rawEstimated);
			}
		}

		Instant nextFollowUpAt = null;
		if (StringUtils.hasText(rawFollowUp)) {
			try {
				nextFollowUpAt = SpreadsheetCodec.parseFlexibleInstant(rawFollowUp, DEFAULT_ZONE);
			}
			catch (IllegalArgumentException exception) {
				return RowValidationResult.error("下次跟进时间", exception.getMessage());
			}
		}

		UUID ownerMemberId = actor.memberId();
		String ownerName = actor.displayName();
		if (StringUtils.hasText(rawOwner)) {
			var ownerRes = resolveOwner(actor, members, rawOwner.strip());
			if (ownerRes.error() != null) {
				return RowValidationResult.error("负责人", ownerRes.error());
			}
			ownerMemberId = ownerRes.member().id();
			ownerName = ownerRes.member().displayName();
		}

		// 若填写了邮箱或电话但未填联系人姓名，仍可校验通过；若希望保存联系人且未填姓名，保持与单客户创建一致（primaryContactName 为空不创建联系人）
		return RowValidationResult.ok(new ParsedCustomerData(
				trimmedName, trimToNull(website), trimToNull(industry), trimToNull(employeeRange),
				stage, status, source, ownerMemberId, ownerName, score, estimatedValue,
				trimToNull(nextAction), nextFollowUpAt,
				trimToNull(contactName), trimToNull(contactEmail), trimToNull(contactPhone)));
	}

	private OwnerResolution resolveOwner(AuthPrincipal actor, List<ImportMemberCandidateRow> members, String rawOwner) {
		var lower = rawOwner.toLowerCase(Locale.ROOT);
		var exactEmailMatches = members.stream()
				.filter(m -> m.email() != null && m.email().strip().toLowerCase(Locale.ROOT).equals(lower))
				.toList();
		List<ImportMemberCandidateRow> matched = !exactEmailMatches.isEmpty()
				? exactEmailMatches
				: members.stream()
						.filter(m -> m.displayName() != null && m.displayName().strip().toLowerCase(Locale.ROOT).equals(lower))
						.toList();
		if (matched.isEmpty()) {
			return new OwnerResolution(null, "负责人「" + rawOwner + "」不存在或已停用");
		}
		if (matched.size() > 1) {
			return new OwnerResolution(null, "存在多位同名负责人「" + rawOwner + "」，请改填成员邮箱唯一指定");
		}
		var target = matched.get(0);
		if (!BusinessAccess.isManager(actor) && !target.id().equals(actor.memberId())) {
			return new OwnerResolution(null, "当前销售角色无权将客户分配给其他负责人「" + rawOwner + "」");
		}
		return new OwnerResolution(target, null);
	}

	private static CustomerUpsertRequest toCreateRequest(Map<String, Object> row) {
		var rawScore = row.get("score");
		Integer score = rawScore instanceof Number n ? n.intValue() : null;
		var rawEstimated = row.get("estimatedValue");
		BigDecimal estimated = rawEstimated == null ? null : new BigDecimal(String.valueOf(rawEstimated));
		var rawFollowUp = asString(row.get("nextFollowUpAt"));
		Instant followUpAt = StringUtils.hasText(rawFollowUp) ? Instant.parse(rawFollowUp) : null;
		var rawStage = asString(row.get("stage"));
		var rawCustomerStatus = asString(row.get("customerStatus"));
		var rawSource = asString(row.get("source"));
		return new CustomerUpsertRequest(
				asString(row.get("name")),
				asString(row.get("website")),
				asString(row.get("industry")),
				asString(row.get("employeeRange")),
				StringUtils.hasText(rawStage) ? CustomerStage.valueOf(rawStage) : CustomerStage.LEAD,
				StringUtils.hasText(rawCustomerStatus) ? CustomerStatus.valueOf(rawCustomerStatus) : CustomerStatus.ACTIVE,
				StringUtils.hasText(rawSource) ? CustomerSource.valueOf(rawSource) : CustomerSource.IMPORT,
				parseUuid(asString(row.get("ownerMemberId"))),
				score,
				estimated,
				asString(row.get("nextAction")),
				followUpAt,
				asString(row.get("primaryContactName")),
				asString(row.get("primaryContactEmail")),
				asString(row.get("primaryContactPhone")));
	}

	/**
	 * 显式更新已有客户：严格区分“导入文件未填写（null/空）”与“显式提供值”。
	 * 任何未填写字段一律保留原有值，绝不回填 LEAD/ACTIVE/IMPORT 默认值，且绝不自动变更已有客户负责人。
	 */
	public static CustomerUpsertRequest mergeNonEmptyForUpdate(CustomerResponse existing, Map<String, Object> row) {
		var existingContact = existing.primaryContact();
		var rawStage = asString(row.get("stage"));
		var rawCustomerStatus = asString(row.get("customerStatus"));
		var rawSource = asString(row.get("source"));
		var rawScore = row.get("score");
		Integer incomingScore = rawScore instanceof Number n ? n.intValue() : null;
		var rawEstimated = row.get("estimatedValue");
		BigDecimal incomingEstimated = rawEstimated == null ? null : new BigDecimal(String.valueOf(rawEstimated));
		var rawFollowUp = asString(row.get("nextFollowUpAt"));
		Instant incomingFollowUp = StringUtils.hasText(rawFollowUp) ? Instant.parse(rawFollowUp) : null;

		var incomingWebsite = asString(row.get("website"));
		var incomingIndustry = asString(row.get("industry"));
		var incomingEmployeeRange = asString(row.get("employeeRange"));
		var incomingNextAction = asString(row.get("nextAction"));
		var incomingContactName = asString(row.get("primaryContactName"));
		var incomingContactEmail = asString(row.get("primaryContactEmail"));
		var incomingContactPhone = asString(row.get("primaryContactPhone"));

		return new CustomerUpsertRequest(
				existing.name(),
				StringUtils.hasText(incomingWebsite) ? incomingWebsite : existing.website(),
				StringUtils.hasText(incomingIndustry) ? incomingIndustry : existing.industry(),
				StringUtils.hasText(incomingEmployeeRange) ? incomingEmployeeRange : existing.employeeRange(),
				StringUtils.hasText(rawStage) ? CustomerStage.valueOf(rawStage) : existing.stage(),
				StringUtils.hasText(rawCustomerStatus) ? CustomerStatus.valueOf(rawCustomerStatus) : existing.status(),
				StringUtils.hasText(rawSource) ? CustomerSource.valueOf(rawSource) : existing.source(),
				existing.ownerMemberId(), // 绝不自动变更已有客户负责人
				incomingScore != null ? incomingScore : existing.score(),
				incomingEstimated != null ? incomingEstimated : existing.estimatedValue(),
				StringUtils.hasText(incomingNextAction) ? incomingNextAction : existing.nextAction(),
				incomingFollowUp != null ? incomingFollowUp : existing.nextFollowUpAt(),
				StringUtils.hasText(incomingContactName) ? incomingContactName
						: (existingContact == null ? null : existingContact.name()),
				StringUtils.hasText(incomingContactEmail) ? incomingContactEmail
						: (existingContact == null ? null : existingContact.email()),
				StringUtils.hasText(incomingContactPhone) ? incomingContactPhone
						: (existingContact == null ? null : existingContact.phone()));
	}

	private static CustomerStage parseStage(String raw) {
		if (!StringUtils.hasText(raw)) return null;
		return switch (raw.strip().toUpperCase(Locale.ROOT)) {
			case "LEAD", "初步接触", "线索" -> CustomerStage.LEAD;
			case "QUALIFIED", "需求确认" -> CustomerStage.QUALIFIED;
			case "DISCOVERY", "需求调研" -> CustomerStage.DISCOVERY;
			case "DEMO", "产品试用", "演示" -> CustomerStage.DEMO;
			case "PROPOSAL", "方案确认", "方案报价" -> CustomerStage.PROPOSAL;
			case "NEGOTIATION", "商务谈判" -> CustomerStage.NEGOTIATION;
			case "WON", "已成交", "赢单" -> CustomerStage.WON;
			case "LOST", "已流失", "输单" -> CustomerStage.LOST;
			default -> throw new IllegalArgumentException("不支持的客户阶段：" + raw);
		};
	}

	private static CustomerStatus parseStatus(String raw) {
		if (!StringUtils.hasText(raw)) return null;
		return switch (raw.strip().toUpperCase(Locale.ROOT)) {
			case "ACTIVE", "有效", "活跃", "正常" -> CustomerStatus.ACTIVE;
			case "ARCHIVED", "已归档", "归档", "停用" -> CustomerStatus.ARCHIVED;
			default -> throw new IllegalArgumentException("不支持的客户状态：" + raw + "（可选：有效/已归档）");
		};
	}

	private static CustomerSource parseSource(String raw) {
		if (!StringUtils.hasText(raw)) return null;
		return switch (raw.strip().toUpperCase(Locale.ROOT)) {
			case "MANUAL", "手工录入", "手动" -> CustomerSource.MANUAL;
			case "IMPORT", "批量导入", "导入", "EXCEL导入" -> CustomerSource.IMPORT;
			case "CRM", "CRM同步", "外部CRM" -> CustomerSource.CRM;
			case "CHAT", "对话", "客服对话", "聊天" -> CustomerSource.CHAT;
			case "API", "接口", "接口推送" -> CustomerSource.API;
			default -> throw new IllegalArgumentException("不支持的客户来源：" + raw + "（可选：手工录入/批量导入/CRM/对话/API）");
		};
	}

	private static List<FieldDiff> computeFieldDiffs(ExistingCustomerDuplicateRow existing, ParsedCustomerData incoming) {
		var diffs = new ArrayList<FieldDiff>();
		addDiffIfChanged(diffs, "website", "企业官网", existing.website(), incoming.website());
		addDiffIfChanged(diffs, "industry", "所属行业", existing.industry(), incoming.industry());
		addDiffIfChanged(diffs, "employeeRange", "企业规模", existing.employeeRange(), incoming.employeeRange());
		if (incoming.stage() != null) {
			addDiffIfChanged(diffs, "stage", "客户阶段", existing.stage(), incoming.stage().name());
		}
		if (incoming.status() != null) {
			addDiffIfChanged(diffs, "status", "客户状态", existing.status(), incoming.status().name());
		}
		if (incoming.source() != null) {
			addDiffIfChanged(diffs, "source", "客户来源", existing.source(), incoming.source().name());
		}
		if (incoming.score() != null) {
			addDiffIfChanged(diffs, "score", "客户评分",
					existing.score() == null ? null : String.valueOf(existing.score()),
					String.valueOf(incoming.score()));
		}
		if (incoming.estimatedValue() != null) {
			addDiffIfChanged(diffs, "estimatedValue", "预计价值",
					existing.estimatedValue() == null ? null : existing.estimatedValue().stripTrailingZeros().toPlainString(),
					incoming.estimatedValue().stripTrailingZeros().toPlainString());
		}
		addDiffIfChanged(diffs, "nextAction", "下一步动作", existing.nextAction(), incoming.nextAction());
		if (incoming.nextFollowUpAt() != null) {
			var fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
			addDiffIfChanged(diffs, "nextFollowUpAt", "下次跟进时间",
					existing.nextFollowUpAt() == null ? null : fmt.format(existing.nextFollowUpAt().atZone(DEFAULT_ZONE)),
					fmt.format(incoming.nextFollowUpAt().atZone(DEFAULT_ZONE)));
		}
		addDiffIfChanged(diffs, "primaryContactName", "联系人姓名", existing.primaryContactName(), incoming.primaryContactName());
		addDiffIfChanged(diffs, "primaryContactEmail", "联系人邮箱", existing.primaryContactEmail(), incoming.primaryContactEmail());
		addDiffIfChanged(diffs, "primaryContactPhone", "联系人电话", existing.primaryContactPhone(), incoming.primaryContactPhone());
		return diffs;
	}

	private static void addDiffIfChanged(List<FieldDiff> diffs, String field, String label, String before, String after) {
		if (!StringUtils.hasText(after)) {
			return;
		}
		var normBefore = before == null ? "" : before.strip();
		var normAfter = after.strip();
		if (!normBefore.equals(normAfter)) {
			diffs.add(new FieldDiff(field, label, normBefore.isEmpty() ? "（空）" : normBefore, normAfter));
		}
	}

	private static Map<String, Object> buildStoredRow(
			int lineNumber,
			String status,
			String name,
			String website,
			String industry,
			String employeeRange,
			String stage,
			String customerStatus,
			String source,
			String ownerMemberId,
			String ownerName,
			Integer score,
			BigDecimal estimatedValue,
			String nextAction,
			String nextFollowUpAt,
			String primaryContactName,
			String primaryContactEmail,
			String primaryContactPhone,
			String errorField,
			String errorReason,
			List<MatchedCustomerSummary> matchedCustomers,
			List<FieldDiff> fieldDiffs) {
		var map = new LinkedHashMap<String, Object>();
		map.put("lineNumber", lineNumber);
		map.put("status", status);
		if (name != null) map.put("name", name);
		if (website != null) map.put("website", website);
		if (industry != null) map.put("industry", industry);
		if (employeeRange != null) map.put("employeeRange", employeeRange);
		if (stage != null) map.put("stage", stage);
		if (customerStatus != null) map.put("customerStatus", customerStatus);
		if (source != null) map.put("source", source);
		if (ownerMemberId != null) map.put("ownerMemberId", ownerMemberId);
		if (ownerName != null) map.put("ownerName", ownerName);
		if (score != null) map.put("score", score);
		if (estimatedValue != null) map.put("estimatedValue", estimatedValue.toPlainString());
		if (nextAction != null) map.put("nextAction", nextAction);
		if (nextFollowUpAt != null) map.put("nextFollowUpAt", nextFollowUpAt);
		if (primaryContactName != null) map.put("primaryContactName", primaryContactName);
		if (primaryContactEmail != null) map.put("primaryContactEmail", primaryContactEmail);
		if (primaryContactPhone != null) map.put("primaryContactPhone", primaryContactPhone);
		if (errorField != null) map.put("errorField", errorField);
		if (errorReason != null) map.put("errorReason", errorReason);
		if (!matchedCustomers.isEmpty()) {
			map.put("matchedCustomers", matchedCustomers.stream().map(m -> {
				var item = new LinkedHashMap<String, Object>();
				item.put("id", m.id().toString());
				item.put("name", m.name());
				if (m.stage() != null) item.put("stage", m.stage());
				if (m.ownerName() != null) item.put("ownerName", m.ownerName());
				if (m.primaryContactEmail() != null) item.put("primaryContactEmail", m.primaryContactEmail());
				if (m.primaryContactPhone() != null) item.put("primaryContactPhone", m.primaryContactPhone());
				item.put("matchReason", m.matchReason());
				if (m.expectedVersion() != null) item.put("expectedVersion", m.expectedVersion());
				return item;
			}).toList());
		}
		if (!fieldDiffs.isEmpty()) {
			map.put("fieldDiffs", fieldDiffs.stream().map(d -> {
				var item = new LinkedHashMap<String, Object>();
				item.put("field", d.field());
				item.put("label", d.label());
				item.put("beforeValue", d.beforeValue());
				item.put("afterValue", d.afterValue());
				return item;
			}).toList());
		}
		return map;
	}

	private static PreviewRow toPreviewRow(Map<String, Object> row) {
		var matched = castMapList(row.get("matchedCustomers")).stream()
				.map(m -> new MatchedCustomerSummary(
						parseUuid(asString(m.get("id"))),
						asString(m.get("name")),
						asString(m.get("stage")),
						asString(m.get("ownerName")),
						asString(m.get("primaryContactEmail")),
						asString(m.get("primaryContactPhone")),
						asString(m.get("matchReason")),
						toNullableLong(m.get("expectedVersion"))))
				.toList();
		var diffs = castMapList(row.get("fieldDiffs")).stream()
				.map(d -> new FieldDiff(
						asString(d.get("field")),
						asString(d.get("label")),
						asString(d.get("beforeValue")),
						asString(d.get("afterValue"))))
				.toList();
		return new PreviewRow(
				toInt(row.get("lineNumber"), 0),
				String.valueOf(row.getOrDefault("status", "")),
				asString(row.get("name")),
				asString(row.get("industry")),
				asString(row.get("stage")),
				asString(row.get("ownerName")),
				asString(row.get("primaryContactName")),
				asString(row.get("primaryContactEmail")),
				asString(row.get("primaryContactPhone")),
				asString(row.get("errorField")),
				asString(row.get("errorReason")),
				matched,
				diffs);
	}

	private static CustomerImportJobResponse toJobResponse(CustomerImportJobRow row) {
		var msg = row.resultSummary() != null && row.resultSummary().get("message") != null
				? String.valueOf(row.resultSummary().get("message"))
				: ("PREVIEWED".equals(row.status()) ? "预检完成，等待确认导入" : row.status());
		return new CustomerImportJobResponse(
				row.id(), row.filename(), row.fileSha256(), row.status(),
				row.totalRows(), row.validRows(), row.exactDuplicateRows(), row.suspectedDuplicateRows(), row.errorRows(),
				row.importedCount(), row.updatedCount(), row.skippedCount(), row.failedCount(),
				msg, row.createdAt(), row.confirmedAt(), row.completedAt(), row.expiresAt());
	}

	private static Map<String, String> buildHeaderAliases() {
		var map = new HashMap<String, String>();
		for (var h : List.of("客户名称", "公司名称", "企业名称", "name", "company", "company_name", "customer_name")) map.put(h, "name");
		for (var h : List.of("企业官网", "官网", "网站", "website", "url")) map.put(h, "website");
		for (var h : List.of("所属行业", "行业", "industry")) map.put(h, "industry");
		for (var h : List.of("企业规模", "规模", "人数规模", "employeerange", "employee_range")) map.put(h, "employeeRange");
		for (var h : List.of("客户阶段", "商机阶段", "阶段", "stage")) map.put(h, "stage");
		for (var h : List.of("客户状态", "状态", "status")) map.put(h, "status");
		for (var h : List.of("客户来源", "来源", "source")) map.put(h, "source");
		for (var h : List.of("负责人", "销售负责人", "owner", "ownermemberid", "owner_member_id")) map.put(h, "owner");
		for (var h : List.of("客户评分", "意向评分", "评分", "score")) map.put(h, "score");
		for (var h : List.of("预计价值", "预计金额", "商机金额", "estimatedvalue", "estimated_value")) map.put(h, "estimatedValue");
		for (var h : List.of("下一步动作", "跟进计划", "备注", "nextaction", "next_action")) map.put(h, "nextAction");
		for (var h : List.of("下次跟进时间", "跟进时间", "nextfollowupat", "next_follow_up_at")) map.put(h, "nextFollowUpAt");
		for (var h : List.of("联系人姓名", "联系人", "primarycontactname", "primary_contact_name", "contact_name")) map.put(h, "primaryContactName");
		for (var h : List.of("联系人邮箱", "邮箱", "电子邮箱", "primarycontactemail", "primary_contact_email", "email")) map.put(h, "primaryContactEmail");
		for (var h : List.of("联系人电话", "电话", "手机号", "联系电话", "primarycontactphone", "primary_contact_phone", "phone", "mobile")) map.put(h, "primaryContactPhone");
		return map;
	}

	private static String normalizeExactName(String raw) {
		return raw == null ? "" : raw.strip().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
	}

	private static String normalizeFuzzyName(String raw) {
		if (!StringUtils.hasText(raw)) return "";
		var base = raw.strip().toLowerCase(Locale.ROOT);
		var stripped = COMPANY_SUFFIX.matcher(base).replaceAll("");
		return stripped.length() >= 2 ? stripped : base.replaceAll("\\s+", "");
	}

	private static String normalizeEmail(String raw) {
		return StringUtils.hasText(raw) ? raw.strip().toLowerCase(Locale.ROOT) : null;
	}

	private static String normalizePhone(String raw) {
		if (!StringUtils.hasText(raw)) return null;
		var cleaned = raw.strip().replaceAll("[\\s\\-()]", "");
		return cleaned.isEmpty() ? null : cleaned;
	}

	private static String cellValue(List<String> cells, Integer index) {
		if (index == null || index < 0 || index >= cells.size() || cells.get(index) == null) {
			return null;
		}
		var trimmed = cells.get(index).strip();
		return trimmed.isEmpty() ? null : trimmed;
	}

	private static String trimToNull(String value) {
		return StringUtils.hasText(value) ? value.strip() : null;
	}

	private static String nonNull(String value) {
		return value == null ? "" : value;
	}

	private static String asString(Object value) {
		return value == null ? null : String.valueOf(value);
	}

	private static int toInt(Object value, int fallback) {
		if (value instanceof Number n) return n.intValue();
		if (value instanceof String s && StringUtils.hasText(s)) {
			try { return Integer.parseInt(s.strip()); } catch (NumberFormatException ignored) {}
		}
		return fallback;
	}

	private static Long toNullableLong(Object value) {
		if (value instanceof Number n) return n.longValue();
		if (value instanceof String s && StringUtils.hasText(s)) {
			try { return Long.parseLong(s.strip()); } catch (NumberFormatException ignored) {}
		}
		return null;
	}

	private static String computeConfirmRequestHash(CustomerImportConfirmRequest request) {
		var suspected = request.importSuspectedRowNumbers() == null ? List.<Integer>of()
				: request.importSuspectedRowNumbers().stream().filter(Objects::nonNull).distinct().sorted().toList();
		var updates = request.updateRowNumbers() == null ? List.<Integer>of()
				: request.updateRowNumbers().stream().filter(Objects::nonNull).distinct().sorted().toList();
		var canonical = request.jobId() + "|suspected=" + suspected + "|updateExisting=" + request.updateExisting() + "|updates=" + updates;
		return sha256Hex(canonical.getBytes(StandardCharsets.UTF_8));
	}

	private static UUID parseUuid(String raw) {
		if (!StringUtils.hasText(raw)) return null;
		try { return UUID.fromString(raw.strip()); } catch (IllegalArgumentException ignored) { return null; }
	}

	@SuppressWarnings("unchecked")
	private static List<Map<String, Object>> castMapList(Object raw) {
		var out = new ArrayList<Map<String, Object>>();
		if (raw instanceof Iterable<?> items) {
			for (var item : items) {
				if (item instanceof Map<?, ?> map) {
					out.add((Map<String, Object>) map);
				}
			}
		}
		return out;
	}

	private static String statusLabel(String status) {
		return switch (status) {
			case "EXACT_DUPLICATE" -> "确定重复（默认跳过）";
			case "SUSPECTED_DUPLICATE" -> "疑似重复（待确认）";
			case "ERROR" -> "校验失败";
			default -> status;
		};
	}

	private static String sanitizeFilename(String raw) {
		var name = raw == null ? "customers.xlsx" : raw.replace('\\', '/');
		int slash = name.lastIndexOf('/');
		if (slash >= 0) name = name.substring(slash + 1);
		name = name.strip();
		if (name.isEmpty()) name = "customers.xlsx";
		return name.length() <= 255 ? name : name.substring(0, 255);
	}

	private static String sha256Hex(byte[] bytes) {
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
		}
		catch (NoSuchAlgorithmException exception) {
			throw new IllegalStateException(exception);
		}
	}

	private static String truncate(String value, int max) {
		if (value == null || value.length() <= max) return value == null ? "" : value;
		return value.substring(0, max);
	}

	private record OwnerResolution(ImportMemberCandidateRow member, String error) {
	}

	private record ParsedCustomerData(
			String name, String website, String industry, String employeeRange,
			CustomerStage stage, CustomerStatus status, CustomerSource source,
			UUID ownerMemberId, String ownerName, Integer score, BigDecimal estimatedValue,
			String nextAction, Instant nextFollowUpAt,
			String primaryContactName, String primaryContactEmail, String primaryContactPhone) {
	}

	private record RowValidationResult(ParsedCustomerData parsed, String errorField, String errorReason) {
		static RowValidationResult ok(ParsedCustomerData parsed) { return new RowValidationResult(parsed, null, null); }
		static RowValidationResult error(String field, String reason) { return new RowValidationResult(null, field, reason); }
	}

	private record ConfirmOutcome(
			int imported,
			int updated,
			int skipped,
			int failed,
			List<Map<String, Object>> runtimeIssues,
			Instant completedAt,
			String message) {
	}

	private static final class DuplicateIndex {
		private final Map<UUID, ExistingCustomerDuplicateRow> byId = new HashMap<>();
		private final Map<String, List<ExistingCustomerDuplicateRow>> byExactName = new HashMap<>();
		private final Map<String, List<ExistingCustomerDuplicateRow>> byFuzzyName = new HashMap<>();
		private final Map<String, List<ExistingCustomerDuplicateRow>> byEmail = new HashMap<>();
		private final Map<String, List<ExistingCustomerDuplicateRow>> byPhone = new HashMap<>();

		static DuplicateIndex from(List<ExistingCustomerDuplicateRow> rows) {
			var idx = new DuplicateIndex();
			if (rows != null) {
				for (var row : rows) {
					idx.add(row);
				}
			}
			return idx;
		}

		ExistingCustomerDuplicateRow findById(UUID id) {
			return id == null ? null : byId.get(id);
		}

		void addCreated(CustomerResponse created) {
			add(new ExistingCustomerDuplicateRow(
					created.id(),
					created.name(),
					created.website(),
					created.industry(),
					created.employeeRange(),
					created.stage() == null ? null : created.stage().name(),
					created.status() == null ? null : created.status().name(),
					created.source() == null ? null : created.source().name(),
					created.ownerMemberId(),
					created.ownerName(),
					created.score(),
					created.estimatedValue(),
					created.nextAction(),
					created.nextFollowUpAt(),
					created.version(),
					created.primaryContact() == null ? null : created.primaryContact().name(),
					created.primaryContact() == null ? null : created.primaryContact().email(),
					created.primaryContact() == null ? null : created.primaryContact().phone()));
		}

		private void add(ExistingCustomerDuplicateRow row) {
			if (row.id() != null) byId.put(row.id(), row);
			var exact = normalizeExactName(row.name());
			if (!exact.isEmpty()) byExactName.computeIfAbsent(exact, k -> new ArrayList<>()).add(row);
			var fuzzy = normalizeFuzzyName(row.name());
			if (!fuzzy.isEmpty()) byFuzzyName.computeIfAbsent(fuzzy, k -> new ArrayList<>()).add(row);
			var email = normalizeEmail(row.primaryContactEmail());
			if (email != null) byEmail.computeIfAbsent(email, k -> new ArrayList<>()).add(row);
			var phone = normalizePhone(row.primaryContactPhone());
			if (phone != null) byPhone.computeIfAbsent(phone, k -> new ArrayList<>()).add(row);
		}

		List<MatchedCustomerSummary> findExact(String normalizedName, String normalizedEmail, String normalizedPhone) {
			var matched = new LinkedHashMap<UUID, MatchedCustomerSummary>();
			for (var r : byExactName.getOrDefault(normalizedName, List.of())) {
				matched.putIfAbsent(r.id(), toSummary(r, "客户名称完全一致"));
			}
			if (normalizedEmail != null) {
				for (var r : byEmail.getOrDefault(normalizedEmail, List.of())) {
					matched.putIfAbsent(r.id(), toSummary(r, "联系人邮箱一致"));
				}
			}
			if (normalizedPhone != null) {
				for (var r : byPhone.getOrDefault(normalizedPhone, List.of())) {
					matched.putIfAbsent(r.id(), toSummary(r, "联系人电话一致"));
				}
			}
			return new ArrayList<>(matched.values());
		}

		List<MatchedCustomerSummary> findFuzzy(String fuzzyName) {
			if (fuzzyName.isEmpty()) return List.of();
			var matched = new LinkedHashMap<UUID, MatchedCustomerSummary>();
			for (var r : byFuzzyName.getOrDefault(fuzzyName, List.of())) {
				matched.putIfAbsent(r.id(), toSummary(r, "客户名称相似"));
			}
			return new ArrayList<>(matched.values());
		}

		private static MatchedCustomerSummary toSummary(ExistingCustomerDuplicateRow r, String reason) {
			return new MatchedCustomerSummary(
					r.id(), r.name(), r.stage(), r.ownerName(),
					r.primaryContactEmail(), r.primaryContactPhone(), reason, r.version());
		}
	}
}
