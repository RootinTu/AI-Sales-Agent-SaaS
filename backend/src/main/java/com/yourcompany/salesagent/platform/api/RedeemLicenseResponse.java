package com.yourcompany.salesagent.platform.api;

import java.time.Instant;

public record RedeemLicenseResponse(
		String code,
		String planCode,
		int durationDays,
		Instant planExpiresAt,
		int maxMembers,
		String message) {
}
