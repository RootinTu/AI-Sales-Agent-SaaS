package com.yourcompany.salesagent.auth.api;

import java.time.Instant;
import java.util.UUID;

import com.yourcompany.salesagent.auth.security.AuthPrincipal;

public record AuthSessionResponse(
		UUID userId,
		UUID memberId,
		UUID organizationId,
		String email,
		String displayName,
		String organizationName,
		String role,
		Instant expiresAt,
		boolean platformAdmin) {

	public AuthSessionResponse(
			UUID userId,
			UUID memberId,
			UUID organizationId,
			String email,
			String displayName,
			String organizationName,
			String role,
			Instant expiresAt) {
		this(userId, memberId, organizationId, email, displayName, organizationName, role, expiresAt, false);
	}

	public static AuthSessionResponse from(AuthPrincipal principal) {
		return from(principal, false);
	}

	public static AuthSessionResponse from(AuthPrincipal principal, boolean platformAdmin) {
		return new AuthSessionResponse(
				principal.userId(),
				principal.memberId(),
				principal.organizationId(),
				principal.email(),
				principal.displayName(),
				principal.organizationName(),
				principal.role(),
				principal.expiresAt(),
				platformAdmin);
	}
}
