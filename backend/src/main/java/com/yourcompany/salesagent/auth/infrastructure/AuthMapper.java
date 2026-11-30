package com.yourcompany.salesagent.auth.infrastructure;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.apache.ibatis.annotations.Param;

public interface AuthMapper {

	AuthAccountRow selectLoginAccount(@Param("email") String email, @Param("organizationId") UUID organizationId);

	List<AuthWorkspaceRow> selectUserWorkspaces(@Param("userId") UUID userId);

	AuthAccountRow selectActiveMembership(@Param("userId") UUID userId, @Param("organizationId") UUID organizationId);

	int switchSessionOrganization(
			@Param("sessionId") UUID sessionId,
			@Param("userId") UUID userId,
			@Param("organizationId") UUID organizationId,
			@Param("memberId") UUID memberId,
			@Param("newTokenHash") String newTokenHash,
			@Param("now") Instant now);

	AuthSessionRow selectActiveSession(@Param("tokenHash") String tokenHash, @Param("now") Instant now);

	int recordLoginFailure(
			@Param("userId") UUID userId,
			@Param("failedAttempts") int failedAttempts,
			@Param("lockedUntil") Instant lockedUntil);

	int recordLoginSuccess(@Param("userId") UUID userId, @Param("now") Instant now);

	int rotateSessionToken(
			@Param("sessionId") UUID sessionId,
			@Param("currentTokenHash") String currentTokenHash,
			@Param("newTokenHash") String newTokenHash,
			@Param("now") Instant now);

	int revokeSession(@Param("sessionId") UUID sessionId, @Param("now") Instant now);
}
