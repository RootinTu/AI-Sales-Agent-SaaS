package com.yourcompany.salesagent.platform.api;

import java.time.Instant;
import java.util.UUID;

import com.yourcompany.salesagent.platform.infrastructure.PlatformMapper;

public record PlatformTenantResponse(
		UUID id,
		String slug,
		String name,
		String planCode,
		Instant planExpiresAt,
		int maxMembers,
		String status,
		long totalMembers,
		long activeMembers,
		long aiTokens30d,
		long aiCalls30d,
		Instant createdAt,
		Instant updatedAt) {

	public static PlatformTenantResponse from(PlatformMapper.PlatformTenantRow row) {
		return new PlatformTenantResponse(
				row.id(), row.slug(), row.name(), row.planCode(), row.planExpiresAt(),
				row.maxMembers(), row.status(), row.totalMembers(), row.activeMembers(),
				row.aiTokens30d(), row.aiCalls30d(), row.createdAt(), row.updatedAt());
	}
}
