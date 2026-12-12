package com.yourcompany.salesagent.platform.api;

import java.time.Instant;
import java.util.UUID;

import com.yourcompany.salesagent.platform.infrastructure.LicenseCodeRow;

public record LicenseCodeResponse(
		UUID id,
		String code,
		String planCode,
		int durationDays,
		int maxMembers,
		String status,
		String note,
		UUID redeemedOrganizationId,
		String redeemedOrganizationName,
		String redeemedByEmail,
		Instant redeemedAt,
		Instant expiresAt,
		Instant createdAt) {

	public static LicenseCodeResponse from(LicenseCodeRow row) {
		return new LicenseCodeResponse(
				row.getId(), row.getCode(), row.getPlanCode(), row.getDurationDays(), row.getMaxMembers(),
				row.getStatus(), row.getNote(), row.getRedeemedOrganizationId(), row.getRedeemedOrganizationName(),
				row.getRedeemedByEmail(), row.getRedeemedAt(), row.getExpiresAt(), row.getCreatedAt());
	}
}
