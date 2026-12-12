package com.yourcompany.salesagent.platform.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.server.ResponseStatusException;

import com.yourcompany.salesagent.auth.security.AuthPrincipal;
import com.yourcompany.salesagent.platform.api.GenerateLicenseCodesRequest;
import com.yourcompany.salesagent.platform.api.PlatformPlanRequest;
import com.yourcompany.salesagent.platform.api.UpdateTenantSubscriptionRequest;
import com.yourcompany.salesagent.platform.infrastructure.LicenseCodeRow;
import com.yourcompany.salesagent.platform.infrastructure.PlatformMapper;
import com.yourcompany.salesagent.platform.infrastructure.PlatformPlanRow;

class PlatformOpsServiceTests {

	private static final Instant NOW = Instant.parse("2026-12-12T06:00:00Z");

	private PlatformMapper mapper;
	private PlatformAccessService accessService;
	private PlatformOpsService service;

	@BeforeEach
	void setUp() {
		mapper = mock(PlatformMapper.class);
		accessService = new PlatformAccessService(mapper, "boss@platform.test");
		service = new PlatformOpsService(mapper, accessService, Clock.fixed(NOW, ZoneOffset.UTC));
	}

	private AuthPrincipal principal(String email, String role) {
		return new AuthPrincipal(
				UUID.randomUUID(),
				UUID.randomUUID(),
				UUID.randomUUID(),
				UUID.randomUUID(),
				email,
				"测试用户",
				"测试团队",
				role,
				NOW.plusSeconds(3600));
	}

	@Test
	void nonPlatformAdminCannotAccessPlatformOps() {
		var ordinaryOwner = principal("owner@tenant.test", "OWNER");
		when(mapper.isPlatformAdmin(ordinaryOwner.userId())).thenReturn(false);

		assertThatThrownBy(() -> service.getOverview(ordinaryOwner))
				.isInstanceOf(AccessDeniedException.class);
		assertThatThrownBy(() -> service.generateLicenseCodes(
				ordinaryOwner, new GenerateLicenseCodesRequest("SVIP", 365, 50, 1, null, "test")))
				.isInstanceOf(AccessDeniedException.class);
	}

	@Test
	void platformAdminGeneratesFormattedLicenseCodes() {
		var superAdmin = principal("boss@platform.test", "OWNER");
		var codes = service.generateLicenseCodes(
				superAdmin, new GenerateLicenseCodesRequest("SVIP", 365, 100, 3, 30, "年费客户"));

		assertThat(codes).hasSize(3);
		assertThat(codes).allSatisfy(item -> {
			assertThat(item.code()).matches("^SVIP-[23456789A-HJ-NP-Z]{4}-[23456789A-HJ-NP-Z]{4}-[23456789A-HJ-NP-Z]{4}$");
			assertThat(item.durationDays()).isEqualTo(365);
			assertThat(item.maxMembers()).isEqualTo(100);
			assertThat(item.status()).isEqualTo("ACTIVE");
		});
	}

	@Test
	void platformAdminExtendsActiveSubscriptionFromExistingExpiry() {
		var superAdmin = principal("boss@platform.test", "OWNER");
		var tenantId = UUID.randomUUID();
		var existingExpiry = NOW.plus(Duration.ofDays(20));
		var current = new PlatformMapper.PlatformTenantRow(
				tenantId, "acme", "Acme", "SVIP", existingExpiry, 50, "ACTIVE", 5, 5, 1000, 10, NOW, NOW);
		var expectedExpiry = existingExpiry.plus(Duration.ofDays(30));
		var updated = new PlatformMapper.PlatformTenantRow(
				tenantId, "acme", "Acme", "SVIP", expectedExpiry, 80, "ACTIVE", 5, 5, 1000, 10, NOW, NOW);

		when(mapper.selectTenantById(eq(tenantId), any())).thenReturn(current, updated);

		var result = service.updateTenantSubscription(
				superAdmin, tenantId, new UpdateTenantSubscriptionRequest("SVIP", 30, null, null, 80, "ACTIVE"));

		assertThat(result.planExpiresAt()).isEqualTo(expectedExpiry);
		assertThat(result.maxMembers()).isEqualTo(80);
		verify(mapper).updateTenantSubscription(tenantId, "SVIP", expectedExpiry, 80, "ACTIVE", NOW);
	}

	@Test
	void tenantOwnerRedeemsActiveLicenseCodeAndStacksDuration() {
		var owner = principal("owner@tenant.test", "OWNER");
		var existingExpiry = NOW.plus(Duration.ofDays(10));
		var codeId = UUID.randomUUID();
		var codeRow = new LicenseCodeRow();
		codeRow.setId(codeId);
		codeRow.setCode("SVIP-AAAA-BBBB-CCCC");
		codeRow.setPlanCode("SVIP");
		codeRow.setDurationDays(365);
		codeRow.setMaxMembers(100);
		codeRow.setStatus("ACTIVE");

		var tenant = new PlatformMapper.PlatformTenantRow(
				owner.organizationId(), "acme", "Acme", "SVIP", existingExpiry, 50, "ACTIVE", 3, 3, 0, 0, NOW, NOW);

		when(mapper.lockActiveLicenseCode("SVIP-AAAA-BBBB-CCCC")).thenReturn(codeRow);
		when(mapper.selectTenantById(eq(owner.organizationId()), any())).thenReturn(tenant);
		when(mapper.markLicenseCodeRedeemed(codeId, owner.organizationId(), owner.userId(), NOW)).thenReturn(1);

		var res = service.redeemLicenseCode(owner, " svip-aaaa-bbbb-cccc ");
		assertThat(res.planCode()).isEqualTo("SVIP");
		assertThat(res.planExpiresAt()).isEqualTo(existingExpiry.plus(Duration.ofDays(365)));
		assertThat(res.maxMembers()).isEqualTo(100);
		verify(mapper).updateTenantSubscription(
				owner.organizationId(), "SVIP", existingExpiry.plus(Duration.ofDays(365)), 100, "ACTIVE", NOW);
	}

	@Test
	void redeemedOrExpiredLicenseCodeIsRejected() {
		var owner = principal("owner@tenant.test", "OWNER");
		var usedCode = new LicenseCodeRow();
		usedCode.setId(UUID.randomUUID());
		usedCode.setCode("SVIP-USED-CODE-0001");
		usedCode.setPlanCode("SVIP");
		usedCode.setDurationDays(30);
		usedCode.setStatus("REDEEMED");

		when(mapper.lockActiveLicenseCode("SVIP-USED-CODE-0001")).thenReturn(usedCode);

		assertThatThrownBy(() -> service.redeemLicenseCode(owner, "SVIP-USED-CODE-0001"))
				.isInstanceOf(ResponseStatusException.class)
				.hasMessageContaining("已被使用");
	}

	@Test
	void platformAdminManagesCustomPlansAndGuardsBuiltInPlans() {
		var superAdmin = principal("boss@platform.test", "OWNER");
		var req = new PlatformPlanRequest(
				"enterprise", "企业定制版", "独享部署与专属客服",
				new BigDecimal("9999"), new BigDecimal("99800"),
				365, 200, 50000000L, true, true, 40, true);
		when(mapper.selectPlanByCode("ENTERPRISE")).thenReturn(null);

		var created = service.createPlan(superAdmin, req);
		assertThat(created.code()).isEqualTo("ENTERPRISE");
		assertThat(created.agentModeEnabled()).isTrue();
		assertThat(created.customerServiceEnabled()).isTrue();
		verify(mapper).insertPlan(any(PlatformPlanRow.class));

		var starter = new PlatformPlanRow();
		starter.setCode("STARTER");
		starter.setName("标准版");
		starter.setBuiltIn(true);
		starter.setActive(true);
		when(mapper.selectPlanByCode("STARTER")).thenReturn(starter);

		assertThatThrownBy(() -> service.updatePlan(superAdmin, "STARTER",
				new PlatformPlanRequest("STARTER", "标准版", "", BigDecimal.ZERO, BigDecimal.ZERO, 365, 10, 0L, false, false, 10, false)))
				.isInstanceOf(ResponseStatusException.class)
				.hasMessageContaining("STARTER 不可停用");

		assertThatThrownBy(() -> service.deletePlan(superAdmin, "STARTER"))
				.isInstanceOf(ResponseStatusException.class)
				.hasMessageContaining("内置套餐不可删除");
	}

	@Test
	void resolvesDynamicPlanEntitlementsFromPlanTable() {
		var custom = new PlatformPlanRow();
		custom.setCode("PRO");
		custom.setAgentModeEnabled(true);
		custom.setCustomerServiceEnabled(false);
		when(mapper.selectPlanByCode("PRO")).thenReturn(custom);

		var entitlements = accessService.resolvePlanEntitlements("PRO");
		assertThat(entitlements.agentModeEnabled()).isTrue();
		assertThat(entitlements.customerServiceEnabled()).isFalse();
	}
}
