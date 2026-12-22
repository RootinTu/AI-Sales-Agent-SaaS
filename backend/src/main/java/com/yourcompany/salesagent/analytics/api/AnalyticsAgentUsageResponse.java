package com.yourcompany.salesagent.analytics.api;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

public record AnalyticsAgentUsageResponse(
		LocalDate startDate,
		LocalDate endDate,
		String timezone,
		AnalyticsOverviewResponse.AiUsageMetrics summary,
		List<ModelUsageBreakdown> models,
		Instant generatedAt) {

	public record ModelUsageBreakdown(
			String provider,
			String model,
			String costCurrency,
			long callCount,
			long totalTokens,
			Long avgLatencyMs,
			BigDecimal estimatedCost) {
	}
}
