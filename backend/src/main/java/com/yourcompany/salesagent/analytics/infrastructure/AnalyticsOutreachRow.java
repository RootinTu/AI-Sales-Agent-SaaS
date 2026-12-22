package com.yourcompany.salesagent.analytics.infrastructure;

public record AnalyticsOutreachRow(
		long followUpCreatedCount,
		long followUpCompletedCount,
		long successfulOutreachCount,
		long repliedOutreachCount,
		long validReplyCount) {
}
