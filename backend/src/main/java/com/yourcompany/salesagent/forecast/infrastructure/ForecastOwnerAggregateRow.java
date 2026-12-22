package com.yourcompany.salesagent.forecast.infrastructure;

import java.math.BigDecimal;
import java.util.UUID;

public record ForecastOwnerAggregateRow(
		UUID ownerMemberId,
		String ownerName,
		BigDecimal wonAmount,
		BigDecimal commitAmount,
		BigDecimal bestCaseAmount,
		BigDecimal openPipelineAmount,
		BigDecimal weightedPipelineAmount,
		int opportunityCount) {
}
