package com.yourcompany.salesagent.analytics.infrastructure;

import java.math.BigDecimal;

public record AnalyticsCurrencyCostRow(
		String currency,
		BigDecimal amount,
		long callCount) {
}
