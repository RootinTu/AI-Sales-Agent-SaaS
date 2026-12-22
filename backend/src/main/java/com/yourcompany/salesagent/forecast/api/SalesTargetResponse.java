package com.yourcompany.salesagent.forecast.api;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

public record SalesTargetResponse(
		UUID id,
		String scopeType,
		UUID ownerMemberId,
		String ownerName,
		String periodType,
		String periodKey,
		LocalDate periodStart,
		LocalDate periodEnd,
		BigDecimal targetAmount,
		String currency,
		Instant updatedAt,
		long version) {
}
