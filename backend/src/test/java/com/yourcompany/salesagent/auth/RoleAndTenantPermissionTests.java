package com.yourcompany.salesagent.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;

import com.yourcompany.salesagent.assistant.application.LocalDesktopRunStore;
import com.yourcompany.salesagent.assistant.infrastructure.AgentDesktopRunRow;
import com.yourcompany.salesagent.auth.security.AuthPrincipal;
import com.yourcompany.salesagent.auth.security.BusinessAccess;

class RoleAndTenantPermissionTests {

	private final UUID orgA = UUID.randomUUID();
	private final UUID memberA = UUID.randomUUID();

	@Test
	void enforcesRoleHierarchyAndSeparatesTenantAdminFromPlatformAdmin() {
		var owner = principal(orgA, memberA, "OWNER");
		var admin = principal(orgA, memberA, "ADMIN");
		var manager = principal(orgA, memberA, "MANAGER");
		var sales = principal(orgA, memberA, "SALES");
		var viewer = principal(orgA, memberA, "VIEWER");
		var platformAdmin = new AuthPrincipal(
				UUID.randomUUID(), UUID.randomUUID(), null, null,
				"ops@platform.local", "平台运营", "平台", "PLATFORM_ADMIN",
				Instant.parse("2026-12-31T00:00:00Z"));

		// 写入权限：OWNER / ADMIN / MANAGER / SALES 允许；VIEWER 与无租户 PLATFORM_ADMIN 拒绝
		for (var writer : java.util.List.of(owner, admin, manager, sales)) {
			BusinessAccess.requireWriter(writer);
		}
		assertThatThrownBy(() -> BusinessAccess.requireWriter(viewer)).isInstanceOf(AccessDeniedException.class);
		assertThatThrownBy(() -> BusinessAccess.requireWriter(platformAdmin)).isInstanceOf(AccessDeniedException.class);

		// 管理权限：OWNER / ADMIN / MANAGER 允许；SALES / VIEWER 拒绝
		for (var mgr : java.util.List.of(owner, admin, manager)) {
			BusinessAccess.requireManager(mgr);
		}
		assertThatThrownBy(() -> BusinessAccess.requireManager(sales)).isInstanceOf(AccessDeniedException.class);
		assertThatThrownBy(() -> BusinessAccess.requireManager(viewer)).isInstanceOf(AccessDeniedException.class);

		// 管理员权限：OWNER / ADMIN 允许；MANAGER / SALES / VIEWER 拒绝
		BusinessAccess.requireAdmin(owner);
		BusinessAccess.requireAdmin(admin);
		assertThatThrownBy(() -> BusinessAccess.requireAdmin(manager)).isInstanceOf(AccessDeniedException.class);
		assertThatThrownBy(() -> BusinessAccess.requireAdmin(sales)).isInstanceOf(AccessDeniedException.class);

		// 租户 ADMIN 不等同平台管理员
		assertThat(admin.role()).isNotEqualTo("PLATFORM_ADMIN");
		assertThatThrownBy(() -> BusinessAccess.organizationId(platformAdmin)).isInstanceOf(AccessDeniedException.class);
	}

	@Test
	void enforcesBoundedCapacityAndEvictionInLocalDesktopRunStore() {
		var store = new LocalDesktopRunStore(2);
		var now = Instant.parse("2026-12-22T10:00:00Z");
		var run1 = desktopRun(UUID.randomUUID(), orgA, memberA, "WAITING_CLIENT", now.minusSeconds(30), now.plusSeconds(600));
		var run2 = desktopRun(UUID.randomUUID(), orgA, memberA, "WAITING_CLIENT", now.minusSeconds(10), now.plusSeconds(600));
		var run3 = desktopRun(UUID.randomUUID(), orgA, memberA, "WAITING_CLIENT", now, now.plusSeconds(600));

		store.putWaiting(run1, now, now.minusSeconds(180));
		store.putWaiting(run2, now, now.minusSeconds(180));
		assertThat(store.size()).isEqualTo(2);

		// 插入第 3 条时应驱逐最早的 run1，保持容量上限
		store.putWaiting(run3, now, now.minusSeconds(180));
		assertThat(store.size()).isEqualTo(2);
		assertThat(store.contains(run1.id())).isFalse();
		assertThat(store.contains(run2.id())).isTrue();
		assertThat(store.contains(run3.id())).isTrue();
	}

	private static AgentDesktopRunRow desktopRun(UUID id, UUID orgId, UUID memberId, String status, Instant updatedAt, Instant expiresAt) {
		return new AgentDesktopRunRow(
				id, orgId, memberId, UUID.randomUUID(), UUID.randomUUID(),
				"LOCAL", "qwen-plus", "test", Map.of(), UUID.randomUUID(),
				"desktop_list_windows", status, updatedAt, updatedAt, expiresAt);
	}

	private static AuthPrincipal principal(UUID orgId, UUID memberId, String role) {
		return new AuthPrincipal(
				UUID.randomUUID(), UUID.randomUUID(), orgId, memberId,
				role.toLowerCase() + "@example.com", role, "测试组织", role,
				Instant.parse("2026-12-31T00:00:00Z"));
	}
}
