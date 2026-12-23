package com.yourcompany.salesagent.forecast.api;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

public record ForecastSummaryResponse(
		String periodType,
		String periodKey,
		String targetPeriodType,
		String targetPeriodKey,
		LocalDate startDate,
		LocalDate endDate,
		String timezone,
		String currency,
		List<String> availableCurrencies,
		int excludedOtherCurrencyCount,
		BigDecimal targetAmount,
		String targetSource,
		BigDecimal wonAmount,
		BigDecimal commitAmount,
		BigDecimal bestCaseAmount,
		BigDecimal openPipelineAmount,
		BigDecimal weightedPipelineAmount,
		BigDecimal lostAmount,
		BigDecimal actualAttainmentRate,
		BigDecimal forecastAttainmentRate,
		BigDecimal remainingTargetGap,
		BigDecimal forecastGap,
		BigDecimal pipelineCoverageRatio,
		String pipelineCoverageFormula,
		int missingCloseDateOpenCount,
		int missingWonDateCount,
		int missingCurrencyCount,
		boolean canManageTargets,
		boolean canViewAllOwners,
		Instant generatedAt) {
}
