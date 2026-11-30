package com.yourcompany.salesagent.auth.api;

import java.time.Instant;
import java.util.UUID;

import com.yourcompany.salesagent.auth.infrastructure.AuthWorkspaceRow;

public record AuthWorkspaceResponse(
		UUID id,
		String slug,
		String name,
		String role,
		String planCode,
		String timezone,
		String locale,
		long totalMembers,
		long activeMembers,
		boolean current,
		Instant createdAt) {

	public static AuthWorkspaceResponse from(AuthWorkspaceRow row, UUID currentOrganizationId) {
		return new AuthWorkspaceResponse(
				row.id(),
				row.slug(),
				row.name(),
				row.role(),
				row.planCode(),
				row.timezone(),
				row.locale(),
				row.totalMembers(),
				row.activeMembers(),
				row.id().equals(currentOrganizationId),
				row.createdAt());
	}
}
