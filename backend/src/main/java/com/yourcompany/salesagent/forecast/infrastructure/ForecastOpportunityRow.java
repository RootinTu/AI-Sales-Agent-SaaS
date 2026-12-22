package com.yourcompany.salesagent.forecast.infrastructure;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

public record ForecastOpportunityRow(
		UUID id,
		UUID customerId,
		String company,
		String name,
		UUID ownerMemberId,
		String ownerName,
		String stage,
		String status,
		String forecastCategory,
		BigDecimal amount,
		String currency,
		Integer probability,
		LocalDate expectedCloseDate,
		Instant closedAt,
		String nextStep) {
}
