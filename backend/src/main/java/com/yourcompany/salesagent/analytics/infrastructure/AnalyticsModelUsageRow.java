package com.yourcompany.salesagent.analytics.infrastructure;

import java.math.BigDecimal;

public record AnalyticsModelUsageRow(
		String provider,
		String model,
		String costCurrency,
		long callCount,
		long totalTokens,
		Long avgLatencyMs,
		BigDecimal estimatedCost) {
}
