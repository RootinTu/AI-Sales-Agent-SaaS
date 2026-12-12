package com.yourcompany.salesagent.platform.application;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.springframework.web.server.ResponseStatusException;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yourcompany.salesagent.auth.security.AuthPrincipal;
import com.yourcompany.salesagent.platform.api.GenerateLicenseCodesRequest;
import com.yourcompany.salesagent.platform.api.LicenseCodeResponse;
import com.yourcompany.salesagent.platform.api.PlatformOverviewResponse;
import com.yourcompany.salesagent.platform.api.PlatformPlanRequest;
import com.yourcompany.salesagent.platform.api.PlatformPlanResponse;
import com.yourcompany.salesagent.platform.api.PlatformTenantResponse;
import com.yourcompany.salesagent.platform.api.RedeemLicenseResponse;
import com.yourcompany.salesagent.platform.api.UpdateTenantSubscriptionRequest;
import com.yourcompany.salesagent.platform.infrastructure.LicenseCodeRow;
import com.yourcompany.salesagent.platform.infrastructure.PlatformMapper;
import com.yourcompany.salesagent.platform.infrastructure.PlatformPlanRow;

@Service
public class PlatformOpsService {

	private static final Set<String> BUILTIN_FALLBACK_PLANS = Set.of("STARTER", "PRO", "SVIP");
	private static final Set<String> ALLOWED_STATUSES = Set.of("ACTIVE", "SUSPENDED");
	private static final Pattern PLAN_CODE_PATTERN = Pattern.compile("^[A-Z][A-Z0-9_-]{1,31}$");
	private static final char[] CODE_ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ".toCharArray();
	private static final SecureRandom SECURE_RANDOM = new SecureRandom();

	private final PlatformMapper mapper;
	private final PlatformAccessService accessService;
	private final Clock clock;

	public PlatformOpsService(PlatformMapper mapper, PlatformAccessService accessService, Clock clock) {
		this.mapper = mapper;
		this.accessService = accessService;
		this.clock = clock;
	}

	public PlatformOverviewResponse getOverview(AuthPrincipal actor) {
		accessService.requirePlatformAdmin(actor);
		var now = clock.instant();
		var row = mapper.selectOverview(now.minus(Duration.ofDays(30)), now.plus(Duration.ofDays(7)), now);
		return new PlatformOverviewResponse(
				row.totalTenants(),
				row.activeSvipTenants(),
				row.suspendedTenants(),
				row.expiringSoonTenants(),
				row.totalUsers(),
				row.totalAiTokens30d(),
				row.totalAiCalls30d(),
				row.activeLicenseCodes());
	}

	public List<PlatformPlanResponse> listPlans(AuthPrincipal actor) {
		accessService.requirePlatformAdmin(actor);
		var rows = mapper.selectPlans();
		return rows == null ? List.of() : rows.stream().map(PlatformPlanResponse::from).toList();
	}

	@Transactional
	public PlatformPlanResponse createPlan(AuthPrincipal actor, PlatformPlanRequest request) {
		accessService.requirePlatformAdmin(actor);
		var code = normalizeUpper(request.code());
		if (code == null || !PLAN_CODE_PATTERN.matcher(code).matches()) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "套餐标识需以字母开头，2~32位字母、数字、下划线或连字符");
		}
		if (mapper.selectPlanByCode(code) != null) {
			throw new ResponseStatusException(HttpStatus.CONFLICT, "套餐标识「" + code + "」已存在");
		}
		var now = clock.instant();
		var row = toPlanRow(code, request, false, now, now);
		try {
			mapper.insertPlan(row);
		}
		catch (DataIntegrityViolationException error) {
			throw new ResponseStatusException(HttpStatus.CONFLICT, "套餐标识「" + code + "」已存在");
		}
		var saved = mapper.selectPlanByCode(code);
		return PlatformPlanResponse.from(saved != null ? saved : row);
	}

	@Transactional
	public PlatformPlanResponse updatePlan(AuthPrincipal actor, String rawCode, PlatformPlanRequest request) {
		accessService.requirePlatformAdmin(actor);
		var code = normalizeUpper(rawCode);
		if (code == null) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请指定有效的套餐标识");
		}
		var existing = mapper.selectPlanByCode(code);
		if (existing == null) {
			throw new ResponseStatusException(HttpStatus.NOT_FOUND, "未找到对应的平台套餐");
		}
		if ("STARTER".equals(code) && !request.active()) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "基础保底套餐 STARTER 不可停用");
		}
		var now = clock.instant();
		var updatedRow = toPlanRow(code, request, existing.isBuiltIn(), existing.getCreatedAt(), now);
		mapper.updatePlan(updatedRow);
		var saved = mapper.selectPlanByCode(code);
		return PlatformPlanResponse.from(saved != null ? saved : updatedRow);
	}

	@Transactional
	public void deletePlan(AuthPrincipal actor, String rawCode) {
		accessService.requirePlatformAdmin(actor);
		var code = normalizeUpper(rawCode);
		if (code == null) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请指定有效的套餐标识");
		}
		var existing = mapper.selectPlanByCode(code);
		if (existing == null) {
			throw new ResponseStatusException(HttpStatus.NOT_FOUND, "未找到对应的平台套餐");
		}
		if (existing.isBuiltIn()) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "系统内置套餐不可删除，可修改配置或停用");
		}
		if (mapper.countTenantsByPlan(code) > 0 || mapper.countLicenseCodesByPlan(code) > 0) {
			throw new ResponseStatusException(HttpStatus.CONFLICT, "仍有租户或激活码关联该套餐，请改为停用");
		}
		mapper.deletePlan(code);
	}

	public IPage<PlatformTenantResponse> findTenants(
			AuthPrincipal actor, String keyword, String planCode, String status, int page, int size) {
		accessService.requirePlatformAdmin(actor);
		var since30d = clock.instant().minus(Duration.ofDays(30));
		return mapper.selectTenants(
						Page.of(page + 1L, size),
						trimToNull(keyword),
						normalizeUpper(planCode),
						normalizeUpper(status),
						since30d)
				.convert(PlatformTenantResponse::from);
	}

	@Transactional
	public PlatformTenantResponse updateTenantSubscription(
			AuthPrincipal actor, UUID organizationId, UpdateTenantSubscriptionRequest request) {
		accessService.requirePlatformAdmin(actor);
		var now = clock.instant();
		var since30d = now.minus(Duration.ofDays(30));
		var current = mapper.selectTenantById(organizationId, since30d);
		if (current == null) {
			throw new ResponseStatusException(HttpStatus.NOT_FOUND, "未找到对应的租户团队");
		}
		var planCode = normalizeUpper(request.planCode());
		if (planCode == null) {
			planCode = current.planCode();
		}
		var planRow = resolveValidPlan(planCode, !planCode.equalsIgnoreCase(current.planCode()));
		var status = normalizeUpper(request.status());
		if (status == null) {
			status = current.status();
		}
		if (!ALLOWED_STATUSES.contains(status)) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "仅支持 ACTIVE 或 SUSPENDED 状态");
		}
		int defaultMax = planRow != null ? planRow.getDefaultMaxMembers() : current.maxMembers();
		int maxMembers = request.maxMembers() != null ? request.maxMembers() : defaultMax;
		if (maxMembers < 1 || maxMembers > 10000) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "成员席位上限需在 1 ~ 10000 之间");
		}

		Instant nextExpiresAt = current.planExpiresAt();
		if (Boolean.TRUE.equals(request.permanent())) {
			nextExpiresAt = null;
		}
		else if (request.planExpiresAt() != null) {
			nextExpiresAt = request.planExpiresAt();
		}
		else if (request.extendDays() != null && request.extendDays() > 0) {
			var base = (current.planExpiresAt() != null && current.planExpiresAt().isAfter(now))
					? current.planExpiresAt()
					: now;
			nextExpiresAt = base.plus(Duration.ofDays(request.extendDays()));
		}

		mapper.updateTenantSubscription(organizationId, planCode, nextExpiresAt, maxMembers, status, now);
		return PlatformTenantResponse.from(mapper.selectTenantById(organizationId, since30d));
	}

	public IPage<LicenseCodeResponse> findLicenseCodes(
			AuthPrincipal actor, String status, String keyword, int page, int size) {
		accessService.requirePlatformAdmin(actor);
		return mapper.selectLicenseCodes(Page.of(page + 1L, size), normalizeUpper(status), trimToNull(keyword))
				.convert(LicenseCodeResponse::from);
	}

	@Transactional
	public List<LicenseCodeResponse> generateLicenseCodes(AuthPrincipal actor, GenerateLicenseCodesRequest request) {
		accessService.requirePlatformAdmin(actor);
		var planCode = normalizeUpper(request.planCode());
		if (planCode == null) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择有效的目标套餐");
		}
		var planRow = resolveValidPlan(planCode, true);
		int count = request.count() != null ? request.count() : 1;
		int durationDays = request.durationDays();
		int maxMembers = request.maxMembers() != null
				? request.maxMembers()
				: (planRow != null ? planRow.getDefaultMaxMembers() : 50);
		var now = clock.instant();
		var note = trimToNull(request.note());
		Instant codeExpiresAt = request.codeValidDays() != null && request.codeValidDays() > 0
				? now.plus(Duration.ofDays(request.codeValidDays()))
				: null;

		var created = new ArrayList<LicenseCodeResponse>(count);
		for (int i = 0; i < count; i++) {
			var row = new LicenseCodeRow();
			row.setId(UUID.randomUUID());
			row.setCode(generateFormattedCode(planCode));
			row.setPlanCode(planCode);
			row.setDurationDays(durationDays);
			row.setMaxMembers(maxMembers);
			row.setStatus("ACTIVE");
			row.setNote(note);
			row.setCreatedByUserId(actor.userId());
			row.setExpiresAt(codeExpiresAt);
			row.setCreatedAt(now);
			mapper.insertLicenseCode(row);
			created.add(LicenseCodeResponse.from(row));
		}
		return created;
	}

	@Transactional
	public void revokeLicenseCode(AuthPrincipal actor, UUID id) {
		accessService.requirePlatformAdmin(actor);
		if (mapper.revokeLicenseCode(id) != 1) {
			throw new ResponseStatusException(HttpStatus.CONFLICT, "激活码不存在、已被使用或已撤销");
		}
	}

	@Transactional
	public RedeemLicenseResponse redeemLicenseCode(AuthPrincipal actor, String rawCode) {
		var normalizedCode = normalizeUpper(rawCode);
		if (normalizedCode == null) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请输入有效的套餐激活码");
		}
		var now = clock.instant();
		var codeRow = mapper.lockActiveLicenseCode(normalizedCode);
		if (codeRow == null) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "激活码无效，请核对后重试");
		}
		if (!"ACTIVE".equals(codeRow.getStatus())) {
			throw new ResponseStatusException(HttpStatus.CONFLICT, "该激活码已被使用或已作废");
		}
		if (codeRow.getExpiresAt() != null && !codeRow.getExpiresAt().isAfter(now)) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "该激活码已超过兑换有效期");
		}

		var orgId = actor.organizationId();
		var currentTenant = mapper.selectTenantById(orgId, now.minus(Duration.ofDays(30)));
		if (currentTenant == null) {
			throw new ResponseStatusException(HttpStatus.NOT_FOUND, "未找到当前团队");
		}

		boolean canStack = currentTenant.planExpiresAt() != null
				&& currentTenant.planExpiresAt().isAfter(now)
				&& codeRow.getPlanCode().equalsIgnoreCase(currentTenant.planCode());
		var baseTime = canStack ? currentTenant.planExpiresAt() : now;
		var nextExpiresAt = baseTime.plus(Duration.ofDays(codeRow.getDurationDays()));
		int nextMaxMembers = Math.max(currentTenant.maxMembers(), codeRow.getMaxMembers());

		if (mapper.markLicenseCodeRedeemed(codeRow.getId(), orgId, actor.userId(), now) != 1) {
			throw new ResponseStatusException(HttpStatus.CONFLICT, "该激活码已被其他请求使用");
		}
		mapper.updateTenantSubscription(orgId, codeRow.getPlanCode(), nextExpiresAt, nextMaxMembers, "ACTIVE", now);

		return new RedeemLicenseResponse(
				codeRow.getCode(),
				codeRow.getPlanCode(),
				codeRow.getDurationDays(),
				nextExpiresAt,
				nextMaxMembers,
				"已成功激活 " + codeRow.getPlanCode() + "（有效期增加 " + codeRow.getDurationDays() + " 天）");
	}

	private PlatformPlanRow resolveValidPlan(String planCode, boolean requireActive) {
		var row = mapper.selectPlanByCode(planCode);
		if (row != null) {
			if (requireActive && !row.isActive()) {
				throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "套餐「" + planCode + "」已停用，请先启用或选择其他套餐");
			}
			return row;
		}
		if (!BUILTIN_FALLBACK_PLANS.contains(planCode)) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "不支持的套餐标识「" + planCode + "」，请先在套餐管理中创建");
		}
		return null;
	}

	private static PlatformPlanRow toPlanRow(
			String code, PlatformPlanRequest request, boolean builtIn, Instant createdAt, Instant updatedAt) {
		var row = new PlatformPlanRow();
		row.setCode(code);
		row.setName(request.name().strip());
		row.setDescription(request.description() == null ? "" : request.description().strip());
		row.setMonthlyPrice(request.monthlyPrice());
		row.setYearlyPrice(request.yearlyPrice());
		row.setDefaultDurationDays(request.defaultDurationDays());
		row.setDefaultMaxMembers(request.defaultMaxMembers());
		row.setDefaultAiTokenBudget(request.defaultAiTokenBudget());
		row.setAgentModeEnabled(request.agentModeEnabled());
		row.setCustomerServiceEnabled(request.customerServiceEnabled());
		row.setSortOrder(request.sortOrder());
		row.setBuiltIn(builtIn);
		row.setActive(request.active());
		row.setCreatedAt(createdAt);
		row.setUpdatedAt(updatedAt);
		return row;
	}

	static String generateFormattedCode(String planCode) {
		var sb = new StringBuilder(planCode).append('-');
		for (int g = 0; g < 3; g++) {
			if (g > 0) sb.append('-');
			for (int i = 0; i < 4; i++) {
				sb.append(CODE_ALPHABET[SECURE_RANDOM.nextInt(CODE_ALPHABET.length)]);
			}
		}
		return sb.toString();
	}

	private static String trimToNull(String value) {
		return StringUtils.hasText(value) ? value.strip() : null;
	}

	private static String normalizeUpper(String value) {
		return StringUtils.hasText(value) ? value.strip().toUpperCase(Locale.ROOT) : null;
	}
}
