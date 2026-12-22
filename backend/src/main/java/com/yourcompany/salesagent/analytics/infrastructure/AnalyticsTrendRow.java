package com.yourcompany.salesagent.analytics.infrastructure;

import java.math.BigDecimal;
import java.time.LocalDate;

public record AnalyticsTrendRow(
		LocalDate bucketDate,
		long outreachSentCount,
		long validReplyCount,
		long agentRunCount,
		BigDecimal wonAmount) {
}
