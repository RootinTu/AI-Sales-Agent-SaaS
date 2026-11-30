package com.yourcompany.salesagent.auth.infrastructure;

import java.time.Instant;
import java.util.UUID;

public record AuthWorkspaceRow(
		UUID id,
		String slug,
		String name,
		String role,
		String planCode,
		String timezone,
		String locale,
		long totalMembers,
		long activeMembers,
		Instant createdAt) {
}
