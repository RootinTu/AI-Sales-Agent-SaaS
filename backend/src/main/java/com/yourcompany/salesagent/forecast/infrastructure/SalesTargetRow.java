package com.yourcompany.salesagent.forecast.infrastructure;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

public record SalesTargetRow(
		UUID id,
		UUID organizationId,
		String scopeType,
		UUID ownerMemberId,
		String ownerName,
		String periodType,
		String periodKey,
		LocalDate periodStart,
		LocalDate periodEnd,
		BigDecimal targetAmount,
		String currency,
		Instant createdAt,
		Instant updatedAt,
		long version) {
}
