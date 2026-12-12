package com.yourcompany.salesagent.platform.application;

import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import com.yourcompany.salesagent.auth.security.AuthPrincipal;
import com.yourcompany.salesagent.platform.infrastructure.PlatformMapper;

/**
 * 平台级超级管理员鉴权服务：
 * 同时支持环境变量 `PLATFORM_SUPER_ADMIN_EMAILS`（逗号分隔）与数据库 `app_user.is_platform_admin` 标记。
 */
@Service
public class PlatformAccessService {

	private final PlatformMapper platformMapper;
	private final Set<String> configuredSuperAdminEmails;

	public PlatformAccessService(
			PlatformMapper platformMapper,
			@Value("${app.platform.super-admin-emails:}") String superAdminEmails) {
		this.platformMapper = platformMapper;
		this.configuredSuperAdminEmails = Arrays.stream((superAdminEmails == null ? "" : superAdminEmails).split("[,;\\s]+"))
				.map(String::strip)
				.filter(StringUtils::hasText)
				.map(email -> email.toLowerCase(Locale.ROOT))
				.collect(Collectors.toUnmodifiableSet());
	}

	public boolean isPlatformAdmin(AuthPrincipal actor) {
		if (actor == null || actor.userId() == null) {
			return false;
		}
		if (StringUtils.hasText(actor.email())
				&& configuredSuperAdminEmails.contains(actor.email().strip().toLowerCase(Locale.ROOT))) {
			return true;
		}
		try {
			return Boolean.TRUE.equals(platformMapper.isPlatformAdmin(actor.userId()));
		}
		catch (RuntimeException ignored) {
			return false;
		}
	}

	public void requirePlatformAdmin(AuthPrincipal actor) {
		if (!isPlatformAdmin(actor)) {
			throw new AccessDeniedException("仅平台超级管理员可执行此运营操作");
		}
	}

	public PlanEntitlements resolvePlanEntitlements(String planCode) {
		var normalized = StringUtils.hasText(planCode) ? planCode.strip().toUpperCase(Locale.ROOT) : "STARTER";
		try {
			var row = platformMapper.selectPlanByCode(normalized);
			if (row != null) {
				return new PlanEntitlements(row.isAgentModeEnabled(), row.isCustomerServiceEnabled());
			}
		}
		catch (RuntimeException ignored) {
			// 兼容测试或未初始化套餐表场景，回退至内置规则
		}
		return defaultEntitlements(normalized);
	}

	public static PlanEntitlements defaultEntitlements(String planCode) {
		boolean svip = "SVIP".equalsIgnoreCase(planCode);
		return new PlanEntitlements(svip, svip);
	}

	public record PlanEntitlements(boolean agentModeEnabled, boolean customerServiceEnabled) {
	}
}
