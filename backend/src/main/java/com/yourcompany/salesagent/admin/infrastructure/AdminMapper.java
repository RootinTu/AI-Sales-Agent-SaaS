package com.yourcompany.salesagent.admin.infrastructure;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.apache.ibatis.annotations.Param;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yourcompany.salesagent.admin.domain.MemberRole;
import com.yourcompany.salesagent.admin.domain.MemberStatus;

public interface AdminMapper {

	IPage<AdminMemberRow> selectMembers(
			Page<AdminMemberRow> page,
			@Param("organizationId") UUID organizationId,
			@Param("keyword") String keyword,
			@Param("role") MemberRole role,
			@Param("status") MemberStatus status);

	AdminMemberRow selectMember(@Param("organizationId") UUID organizationId, @Param("memberId") UUID memberId);

	List<AdminDirectoryUserRow> selectDirectoryCandidates(
			@Param("organizationId") UUID organizationId,
			@Param("actorUserId") UUID actorUserId,
			@Param("keyword") String keyword);

	AdminTeamRow selectTeam(@Param("organizationId") UUID organizationId);

	long countEmail(@Param("email") String email);

	UUID selectUserIdByEmail(@Param("email") String email);

	long countOrganizationMemberByUser(
			@Param("organizationId") UUID organizationId,
			@Param("userId") UUID userId);

	long countTeamSlug(@Param("slug") String slug);

	int insertTeam(
			@Param("organizationId") UUID organizationId,
			@Param("slug") String slug,
			@Param("name") String name,
			@Param("timezone") String timezone,
			@Param("locale") String locale,
			@Param("planCode") String planCode,
			@Param("now") Instant now);

	int insertUser(
			@Param("userId") UUID userId,
			@Param("email") String email,
			@Param("displayName") String displayName,
			@Param("authSubject") String authSubject,
			@Param("now") Instant now);

	int insertCredential(
			@Param("userId") UUID userId,
			@Param("passwordHash") String passwordHash,
			@Param("now") Instant now);

	int insertMember(
			@Param("memberId") UUID memberId,
			@Param("organizationId") UUID organizationId,
			@Param("userId") UUID userId,
			@Param("role") MemberRole role,
			@Param("now") Instant now);

	int updateMember(
			@Param("organizationId") UUID organizationId,
			@Param("memberId") UUID memberId,
			@Param("displayName") String displayName,
			@Param("role") MemberRole role,
			@Param("status") MemberStatus status,
			@Param("now") Instant now);

	int updateMemberWeComUserId(
			@Param("organizationId") UUID organizationId,
			@Param("memberId") UUID memberId,
			@Param("wecomUserId") String wecomUserId,
			@Param("now") Instant now);

	long countMemberWeComUserId(
			@Param("organizationId") UUID organizationId,
			@Param("excludeMemberId") UUID excludeMemberId,
			@Param("wecomUserId") String wecomUserId);

	int revokeMemberSessions(
			@Param("organizationId") UUID organizationId,
			@Param("memberId") UUID memberId,
			@Param("now") Instant now);

	int updateMemberPassword(
			@Param("organizationId") UUID organizationId,
			@Param("memberId") UUID memberId,
			@Param("passwordHash") String passwordHash,
			@Param("now") Instant now);

	int updateTeam(
			@Param("organizationId") UUID organizationId,
			@Param("name") String name,
			@Param("timezone") String timezone,
			@Param("locale") String locale,
			@Param("now") Instant now);

	int upsertMemberTokenQuota(
			@Param("organizationId") UUID organizationId,
			@Param("memberId") UUID memberId,
			@Param("allocatedTokens") Long allocatedTokens,
			@Param("embeddingAllocatedTokens") Long embeddingAllocatedTokens,
			@Param("updatedBy") UUID updatedBy,
			@Param("now") Instant now);

	int deleteMemberTokenQuota(
			@Param("organizationId") UUID organizationId,
			@Param("memberId") UUID memberId);

	int lockOrganization(@Param("organizationId") UUID organizationId);

	Long selectTeamTokenBudget(@Param("organizationId") UUID organizationId);

	Long selectTeamEmbeddingTokenBudget(@Param("organizationId") UUID organizationId);

	long sumMemberTokenQuotas(@Param("organizationId") UUID organizationId);

	long sumMemberEmbeddingTokenQuotas(@Param("organizationId") UUID organizationId);

	int upsertTeamTokenBudget(
			@Param("organizationId") UUID organizationId,
			@Param("totalTokens") long totalTokens,
			@Param("embeddingTotalTokens") Long embeddingTotalTokens,
			@Param("updatedBy") UUID updatedBy,
			@Param("now") Instant now);
}
