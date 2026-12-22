package com.yourcompany.salesagent.analytics.api;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

public record AnalyticsFunnelResponse(
		LocalDate startDate,
		LocalDate endDate,
		String timezone,
		String linkageRule,
		long excludedUnlinkedOutreachCount,
		List<FunnelStage> stages,
		Instant generatedAt) {

	public record FunnelStage(
			String code,
			String label,
			long count,
			BigDecimal stepConversionRate,
			BigDecimal overallConversionRate,
			String drilldownPath,
			String description) {
	}
}
