package com.yourcompany.salesagent.platform.api;

import java.time.Instant;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

public record UpdateTenantSubscriptionRequest(
		String planCode,
		@Min(1) @Max(3650) Integer extendDays,
		Instant planExpiresAt,
		Boolean permanent,
		@Min(1) @Max(10000) Integer maxMembers,
		String status) {
}
