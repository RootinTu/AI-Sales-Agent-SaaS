package com.yourcompany.salesagent.forecast.api;

import java.math.BigDecimal;
import java.util.UUID;

public record ForecastOwnerRowResponse(
		UUID ownerMemberId,
		String ownerName,
		BigDecimal targetAmount,
		boolean targetConfigured,
		BigDecimal wonAmount,
		BigDecimal commitAmount,
		BigDecimal bestCaseAmount,
		BigDecimal openPipelineAmount,
		BigDecimal weightedPipelineAmount,
		BigDecimal actualAttainmentRate,
		BigDecimal forecastAttainmentRate,
		BigDecimal remainingTargetGap,
		BigDecimal forecastGap,
		BigDecimal pipelineCoverageRatio,
		int opportunityCount) {
}
