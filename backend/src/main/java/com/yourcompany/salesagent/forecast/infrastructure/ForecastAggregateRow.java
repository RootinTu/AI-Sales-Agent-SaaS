package com.yourcompany.salesagent.forecast.infrastructure;

import java.math.BigDecimal;

public record ForecastAggregateRow(
		BigDecimal wonAmount,
		BigDecimal commitAmount,
		BigDecimal bestCaseAmount,
		BigDecimal openPipelineAmount,
		BigDecimal weightedPipelineAmount,
		BigDecimal lostAmount,
		int missingCloseDateOpenCount,
		int missingWonDateCount,
		int missingCurrencyCount,
		int excludedOtherCurrencyCount) {
}
