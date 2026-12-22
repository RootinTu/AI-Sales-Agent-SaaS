package com.yourcompany.salesagent.analytics.api;

import java.math.BigDecimal;
import java.time.LocalDate;

public record AnalyticsTrendPointResponse(
		LocalDate date,
		long outreachSentCount,
		long validReplyCount,
		long agentRunCount,
		BigDecimal wonAmount) {
}
