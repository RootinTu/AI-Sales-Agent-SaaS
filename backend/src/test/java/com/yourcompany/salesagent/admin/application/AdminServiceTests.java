package com.yourcompany.salesagent.admin.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import com.yourcompany.salesagent.admin.api.AdminMemberCreateRequest;
import com.yourcompany.salesagent.admin.api.AdminMemberPasswordResetRequest;
import com.yourcompany.salesagent.admin.api.AdminMemberUpdateRequest;
import com.yourcompany.salesagent.admin.api.AdminTeamUpdateRequest;
import com.yourcompany.salesagent.admin.api.TeamTokenBudgetRequest;
import com.yourcompany.salesagent.admin.domain.MemberRole;
import com.yourcompany.salesagent.admin.domain.MemberStatus;
import com.yourcompany.salesagent.admin.infrastructure.AdminDirectoryUserRow;
import com.yourcompany.salesagent.admin.infrastructure.AdminMapper;
import com.yourcompany.salesagent.admin.infrastructure.AdminMemberRow;
import com.yourcompany.salesagent.auth.security.AuthPrincipal;

class AdminServiceTests {

	private static final UUID ORGANIZATION_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");
	private static final UUID OWNER_MEMBER_ID = UUID.fromString("20000000-0000-0000-0000-000000000001");
	private static final UUID SALES_MEMBER_ID = UUID.fromString("20000000-0000-0000-0000-000000000002");
	private static final UUID SALES_USER_ID = UUID.fromString("10000000-0000-0000-0000-000000000002");
	private static final UUID OTHER_ADMIN_MEMBER_ID = UUID.fromString("20000000-0000-0000-0000-000000000003");
	private static final UUID OTHER_ADMIN_USER_ID = UUID.fromString("10000000-0000-0000-0000-000000000003");
	private static final Instant NOW = Instant.parse("2026-08-28T02:00:00Z");

	@Test
	void ownerCanListDirectoryCandidatesAndAddExistingColleagueWithoutPassword() {
		var mapper = mock(AdminMapper.class);
		var actor = principal("OWNER", OWNER_MEMBER_ID);
		var peerUserId = UUID.randomUUID();
		when(mapper.selectDirectoryCandidates(ORGANIZATION_ID, actor.userId(), "陈"))
				.thenReturn(java.util.List.of(new AdminDirectoryUserRow(peerUserId, "陈拓客", "chen@example.com", "华东销售部、外贸团队")));
		when(mapper.selectUserIdByEmail("chen@example.com")).thenReturn(peerUserId);
		when(mapper.countOrganizationMemberByUser(ORGANIZATION_ID, peerUserId)).thenReturn(0L);
		when(mapper.selectMember(eq(ORGANIZATION_ID), any())).thenAnswer(invocation -> new AdminMemberRow(
				invocation.getArgument(1), peerUserId, "chen@example.com", "陈拓客", MemberRole.SALES, MemberStatus.ACTIVE,
				NOW, null, NOW, null, 0L, null, 0L, null));
		var service = service(mapper);

		var candidates = service.findDirectoryCandidates(actor, "陈");
		assertThat(candidates).hasSize(1);
		assertThat(candidates.get(0).organizationNames()).containsExactly("华东销售部", "外贸团队");

		var added = service.createMember(actor, new AdminMemberCreateRequest("陈拓客", "chen@example.com", MemberRole.SALES, null));
		assertThat(added.email()).isEqualTo("chen@example.com");
		verify(mapper).insertMember(any(), eq(ORGANIZATION_ID), eq(peerUserId), eq(MemberRole.SALES), eq(NOW));

		// 创建全新账号时仍校验密码强度
		assertThatThrownBy(() -> service.createMember(actor, new AdminMemberCreateRequest("新同事", "brandnew@example.com", MemberRole.SALES, null)))
				.isInstanceOf(AdminValidationException.class)
				.hasMessageContaining("初始密码");
	}

	@Test
	void ownerCanCreateAnAdministratorWithHashedPassword() {
		var mapper = mock(AdminMapper.class);
		when(mapper.selectMember(eq(ORGANIZATION_ID), any())).thenAnswer(invocation -> member(
				invocation.getArgument(1), UUID.randomUUID(), MemberRole.ADMIN, MemberStatus.ACTIVE));
		var service = service(mapper);

		var result = service.createMember(
				principal("OWNER", OWNER_MEMBER_ID),
				new AdminMemberCreateRequest("新管理员", "ADMIN@example.com", MemberRole.ADMIN, "SecurePass123"));

		assertThat(result.email()).isEqualTo("admin@example.com");
		verify(mapper).insertCredential(any(), any(), eq(NOW));
		verify(mapper).insertMember(any(), eq(ORGANIZATION_ID), any(), eq(MemberRole.ADMIN), eq(NOW));
	}

	@Test
	void administratorCannotAssignAdministratorRole() {
		var service = service(mock(AdminMapper.class));

		assertThatThrownBy(() -> service.createMember(
				principal("ADMIN", OWNER_MEMBER_ID),
				new AdminMemberCreateRequest("另一管理员", "other@example.com", MemberRole.ADMIN, "SecurePass123")))
				.isInstanceOf(AdminValidationException.class)
				.hasMessage("只有团队所有者可以任命管理员");
	}

	@Test
	void suspendingMemberRevokesActiveSessions() {
		var mapper = mock(AdminMapper.class);
		var current = member(SALES_MEMBER_ID, SALES_USER_ID, MemberRole.SALES, MemberStatus.ACTIVE);
		var suspended = member(SALES_MEMBER_ID, SALES_USER_ID, MemberRole.SALES, MemberStatus.SUSPENDED);
		when(mapper.selectMember(ORGANIZATION_ID, SALES_MEMBER_ID)).thenReturn(current, suspended);
		when(mapper.updateMember(
				ORGANIZATION_ID, SALES_MEMBER_ID, "销售成员", MemberRole.SALES, MemberStatus.SUSPENDED, NOW)).thenReturn(1);
		var service = service(mapper);

		var result = service.updateMember(
				principal("OWNER", OWNER_MEMBER_ID),
				SALES_MEMBER_ID,
				new AdminMemberUpdateRequest("销售成员", MemberRole.SALES, MemberStatus.SUSPENDED));

		assertThat(result.status()).isEqualTo(MemberStatus.SUSPENDED);
		verify(mapper).revokeMemberSessions(ORGANIZATION_ID, SALES_MEMBER_ID, NOW);
	}

	@Test
	void ownerCanResetMemberPasswordAndRevokeSessions() {
		var mapper = mock(AdminMapper.class);
		when(mapper.selectMember(ORGANIZATION_ID, SALES_MEMBER_ID))
				.thenReturn(member(SALES_MEMBER_ID, SALES_USER_ID, MemberRole.SALES, MemberStatus.ACTIVE));
		when(mapper.updateMemberPassword(eq(ORGANIZATION_ID), eq(SALES_MEMBER_ID), any(), eq(NOW))).thenReturn(1);
		var service = service(mapper);

		service.resetMemberPassword(
				principal("OWNER", OWNER_MEMBER_ID),
				SALES_MEMBER_ID,
				new AdminMemberPasswordResetRequest("NewSecurePass123"));

		verify(mapper).updateMemberPassword(eq(ORGANIZATION_ID), eq(SALES_MEMBER_ID), any(), eq(NOW));
		verify(mapper).revokeMemberSessions(ORGANIZATION_ID, SALES_MEMBER_ID, NOW);
	}

	@Test
	void adminCannotResetAnotherAdminPassword() {
		var mapper = mock(AdminMapper.class);
		when(mapper.selectMember(ORGANIZATION_ID, OTHER_ADMIN_MEMBER_ID))
				.thenReturn(member(OTHER_ADMIN_MEMBER_ID, OTHER_ADMIN_USER_ID, MemberRole.ADMIN, MemberStatus.ACTIVE));

		assertThatThrownBy(() -> service(mapper).resetMemberPassword(
				principal("ADMIN", SALES_MEMBER_ID),
				OTHER_ADMIN_MEMBER_ID,
				new AdminMemberPasswordResetRequest("NewSecurePass123")))
				.isInstanceOf(AdminValidationException.class)
				.hasMessage("管理员不能修改其他管理员，请由团队所有者操作");
	}

	@Test
	void ownerCanRevokeMemberSessionsAndCannotRevokeSelf() {
		var mapper = mock(AdminMapper.class);
		when(mapper.selectMember(ORGANIZATION_ID, SALES_MEMBER_ID))
				.thenReturn(member(SALES_MEMBER_ID, SALES_USER_ID, MemberRole.SALES, MemberStatus.ACTIVE));
		when(mapper.revokeMemberSessions(ORGANIZATION_ID, SALES_MEMBER_ID, NOW)).thenReturn(2);

		int revoked = service(mapper).revokeMemberSessions(principal("OWNER", OWNER_MEMBER_ID), SALES_MEMBER_ID);
		assertThat(revoked).isEqualTo(2);

		when(mapper.selectMember(ORGANIZATION_ID, SALES_MEMBER_ID))
				.thenReturn(member(SALES_MEMBER_ID, SALES_USER_ID, MemberRole.ADMIN, MemberStatus.ACTIVE));
		assertThatThrownBy(() -> service(mapper).revokeMemberSessions(principal("ADMIN", SALES_MEMBER_ID), SALES_MEMBER_ID))
				.isInstanceOf(AdminValidationException.class)
				.hasMessage("不能修改自己的角色或账号状态");
	}

	@Test
	void rejectsUnknownBusinessTimezone() {
		var service = service(mock(AdminMapper.class));

		assertThatThrownBy(() -> service.updateTeam(
				principal("OWNER", OWNER_MEMBER_ID),
				new AdminTeamUpdateRequest("销售团队", "Asia/Not-A-Zone", "zh-CN")))
				.isInstanceOf(AdminValidationException.class)
				.hasMessageContaining("IANA 时区");
	}

	@Test
	void ownerCanAssignTokenQuotaToMember() {
		var mapper = mock(AdminMapper.class);
		var current = member(SALES_MEMBER_ID, SALES_USER_ID, MemberRole.SALES, MemberStatus.ACTIVE);
		var allocated = new AdminMemberRow(
				current.id(), current.userId(), current.email(), current.displayName(), current.role(), current.status(),
				current.joinedAt(), current.lastLoginAt(), current.createdAt(), 100_000L, 12_000L);
		when(mapper.selectMember(ORGANIZATION_ID, SALES_MEMBER_ID)).thenReturn(current, allocated);
		when(mapper.lockOrganization(ORGANIZATION_ID)).thenReturn(1);
		when(mapper.selectTeamTokenBudget(ORGANIZATION_ID)).thenReturn(100_000L);
		var service = service(mapper);

		var result = service.updateMemberTokenQuota(
				principal("OWNER", OWNER_MEMBER_ID),
				SALES_MEMBER_ID,
				new com.yourcompany.salesagent.admin.api.MemberTokenQuotaRequest(100_000L));

		assertThat(result.remainingTokens()).isEqualTo(88_000L);
		verify(mapper).upsertMemberTokenQuota(
				ORGANIZATION_ID, SALES_MEMBER_ID, 100_000L, null, OWNER_MEMBER_ID, NOW);
	}

	@Test
	void ownerCanAssignSeparateEmbeddingBudgetAndMemberQuota() {
		var mapper = mock(AdminMapper.class);
		var current = new AdminMemberRow(
				SALES_MEMBER_ID, SALES_USER_ID, "sales@example.com", "销售成员", MemberRole.SALES, MemberStatus.ACTIVE,
				NOW.minusSeconds(3600), null, NOW.minusSeconds(3600), 100_000L, 12_000L, null, 0L);
		var updated = new AdminMemberRow(
				SALES_MEMBER_ID, SALES_USER_ID, "sales@example.com", "销售成员", MemberRole.SALES, MemberStatus.ACTIVE,
				NOW.minusSeconds(3600), null, NOW.minusSeconds(3600), 100_000L, 12_000L, 50_000L, 5_000L);
		when(mapper.lockOrganization(ORGANIZATION_ID)).thenReturn(1);
		when(mapper.selectTeamTokenBudget(ORGANIZATION_ID)).thenReturn(200_000L);
		when(mapper.selectTeamEmbeddingTokenBudget(ORGANIZATION_ID)).thenReturn(100_000L);
		when(mapper.sumMemberTokenQuotas(ORGANIZATION_ID)).thenReturn(100_000L);
		when(mapper.sumMemberEmbeddingTokenQuotas(ORGANIZATION_ID)).thenReturn(0L);
		when(mapper.selectMember(ORGANIZATION_ID, SALES_MEMBER_ID)).thenReturn(current, updated);

		var budget = service(mapper).updateTeamTokenBudget(
				principal("OWNER", OWNER_MEMBER_ID),
				new TeamTokenBudgetRequest(200_000L, 100_000L));
		assertThat(budget.totalTokens()).isEqualTo(200_000L);
		assertThat(budget.embeddingTotalTokens()).isEqualTo(100_000L);
		assertThat(budget.embeddingUnallocatedTokens()).isEqualTo(100_000L);

		var result = service(mapper).updateMemberTokenQuota(
				principal("OWNER", OWNER_MEMBER_ID),
				SALES_MEMBER_ID,
				new com.yourcompany.salesagent.admin.api.MemberTokenQuotaRequest(null, 50_000L, false, true));

		assertThat(result.allocatedTokens()).isEqualTo(100_000L);
		assertThat(result.embeddingAllocatedTokens()).isEqualTo(50_000L);
		assertThat(result.embeddingRemainingTokens()).isEqualTo(45_000L);
		verify(mapper).upsertMemberTokenQuota(
				ORGANIZATION_ID, SALES_MEMBER_ID, 100_000L, 50_000L, OWNER_MEMBER_ID, NOW);
	}

	@Test
	void rejectsMemberAllocationAboveTeamBudget() {
		var mapper = mock(AdminMapper.class);
		when(mapper.lockOrganization(ORGANIZATION_ID)).thenReturn(1);
		when(mapper.selectMember(ORGANIZATION_ID, SALES_MEMBER_ID))
				.thenReturn(member(SALES_MEMBER_ID, SALES_USER_ID, MemberRole.SALES, MemberStatus.ACTIVE));
		when(mapper.selectTeamTokenBudget(ORGANIZATION_ID)).thenReturn(50_000L);
		when(mapper.sumMemberTokenQuotas(ORGANIZATION_ID)).thenReturn(40_000L);

		assertThatThrownBy(() -> service(mapper).updateMemberTokenQuota(
				principal("OWNER", OWNER_MEMBER_ID), SALES_MEMBER_ID,
				new com.yourcompany.salesagent.admin.api.MemberTokenQuotaRequest(20_000L)))
				.isInstanceOf(AdminValidationException.class);
	}

	@Test
	void rejectsTeamBudgetBelowExistingAllocations() {
		var mapper = mock(AdminMapper.class);
		when(mapper.lockOrganization(ORGANIZATION_ID)).thenReturn(1);
		when(mapper.sumMemberTokenQuotas(ORGANIZATION_ID)).thenReturn(60_000L);

		assertThatThrownBy(() -> service(mapper).updateTeamTokenBudget(
				principal("OWNER", OWNER_MEMBER_ID), new TeamTokenBudgetRequest(50_000L)))
				.isInstanceOf(AdminValidationException.class);
	}

	@Test
	void createsNewTeamAndAssignsCreatorAsOwner() {
		var mapper = mock(AdminMapper.class);
		var actor = principal("OWNER", OWNER_MEMBER_ID);
		when(mapper.countTeamSlug("east-sales")).thenReturn(0L);
		when(mapper.selectTeam(any())).thenAnswer(invocation -> new com.yourcompany.salesagent.admin.infrastructure.AdminTeamRow(
				invocation.getArgument(0), "east-sales", "华东大区销售团队", "Asia/Shanghai", "zh-CN", "SVIP", "ACTIVE",
				1L, 1L, 1L, NOW, NOW));

		var created = service(mapper).createTeam(
				actor,
				new com.yourcompany.salesagent.admin.api.AdminTeamCreateRequest(
						"华东大区销售团队", "east-sales", "Asia/Shanghai", "zh-CN", "SVIP"));

		assertThat(created.slug()).isEqualTo("east-sales");
		assertThat(created.name()).isEqualTo("华东大区销售团队");
		assertThat(created.planCode()).isEqualTo("SVIP");
		verify(mapper).insertTeam(any(), eq("east-sales"), eq("华东大区销售团队"), eq("Asia/Shanghai"), eq("zh-CN"), eq("SVIP"), eq(NOW));
		verify(mapper).insertMember(any(), eq(created.id()), eq(actor.userId()), eq(MemberRole.OWNER), eq(NOW));
	}

	@Test
	void rejectsDuplicateTeamSlugWhenCreatingTeam() {
		var mapper = mock(AdminMapper.class);
		when(mapper.countTeamSlug("demo-sales")).thenReturn(1L);

		assertThatThrownBy(() -> service(mapper).createTeam(
				principal("OWNER", OWNER_MEMBER_ID),
				new com.yourcompany.salesagent.admin.api.AdminTeamCreateRequest(
						"重复标识团队", "demo-sales", "Asia/Shanghai", "zh-CN", "STARTER")))
				.isInstanceOf(AdminValidationException.class)
				.hasMessageContaining("工作区标识已被占用");
	}

	@Test
	void addsExistingUserToCurrentTeamWithoutRecreatingAccount() {
		var mapper = mock(AdminMapper.class);
		var existingUserId = UUID.fromString("10000000-0000-0000-0000-000000000088");
		when(mapper.selectUserIdByEmail("existing@example.com")).thenReturn(existingUserId);
		when(mapper.countOrganizationMemberByUser(ORGANIZATION_ID, existingUserId)).thenReturn(0L);
		when(mapper.selectMember(eq(ORGANIZATION_ID), any()))
				.thenAnswer(invocation -> member(invocation.getArgument(1), existingUserId, MemberRole.SALES, MemberStatus.ACTIVE));

		var created = service(mapper).createMember(
				principal("OWNER", OWNER_MEMBER_ID),
				new com.yourcompany.salesagent.admin.api.AdminMemberCreateRequest(
						"已有同事", "existing@example.com", MemberRole.SALES, "InitialPass123"));

		assertThat(created.userId()).isEqualTo(existingUserId);
		verify(mapper).insertMember(any(), eq(ORGANIZATION_ID), eq(existingUserId), eq(MemberRole.SALES), eq(NOW));
		verify(mapper, org.mockito.Mockito.never()).insertUser(any(), any(), any(), any(), any());
	}

	private static AdminService service(AdminMapper mapper) {
		return new AdminService(mapper, new BCryptPasswordEncoder(4), Clock.fixed(NOW, ZoneOffset.UTC));
	}

	private static AuthPrincipal principal(String role, UUID memberId) {
		return new AuthPrincipal(
				UUID.randomUUID(), UUID.randomUUID(), ORGANIZATION_ID, memberId,
				"owner@example.com", "团队所有者", "销售团队", role, NOW.plusSeconds(3600));
	}

	private static AdminMemberRow member(UUID memberId, UUID userId, MemberRole role, MemberStatus status) {
		return new AdminMemberRow(
				memberId, userId, role.name().toLowerCase() + "@example.com", "销售成员", role, status,
				NOW.minusSeconds(3600), null, NOW.minusSeconds(3600), null, 0L);
	}
}
