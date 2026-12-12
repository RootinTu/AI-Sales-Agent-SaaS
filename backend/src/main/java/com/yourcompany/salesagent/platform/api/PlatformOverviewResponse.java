package com.yourcompany.salesagent.platform.api;

import java.time.Instant;
import java.util.UUID;

import com.yourcompany.salesagent.platform.infrastructure.PlatformMapper;

public record PlatformOverviewResponse(
		long totalTenants,
		long activeSvipTenants,
		long suspendedTenants,
		long expiringSoonTenants,
		long totalUsers,
		long totalAiTokens30d,
		long totalAiCalls30d,
		long activeLicenseCodes) {
}
