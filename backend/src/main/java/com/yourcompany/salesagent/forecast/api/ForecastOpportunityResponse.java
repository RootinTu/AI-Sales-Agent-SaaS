package com.yourcompany.salesagent.forecast.api;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

public record ForecastOpportunityResponse(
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
		int probability,
		BigDecimal weightedAmount,
		LocalDate expectedCloseDate,
		Instant closedAt,
		String nextStep) {
}
