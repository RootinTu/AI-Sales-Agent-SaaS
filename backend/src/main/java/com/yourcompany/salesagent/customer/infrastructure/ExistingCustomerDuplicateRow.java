package com.yourcompany.salesagent.customer.infrastructure;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record ExistingCustomerDuplicateRow(
		UUID id,
		String name,
		String website,
		String industry,
		String employeeRange,
		String stage,
		String status,
		String source,
		UUID ownerMemberId,
		String ownerName,
		Integer score,
		BigDecimal estimatedValue,
		String nextAction,
		Instant nextFollowUpAt,
		long version,
		String primaryContactName,
		String primaryContactEmail,
		String primaryContactPhone) {

	public ExistingCustomerDuplicateRow(
			UUID id,
			String name,
			String stage,
			UUID ownerMemberId,
			String ownerName,
			String primaryContactEmail,
			String primaryContactPhone) {
		this(id, name, null, null, null, stage, "ACTIVE", "MANUAL",
				ownerMemberId, ownerName, null, null, null, null, 0L,
				null, primaryContactEmail, primaryContactPhone);
	}
}
