package com.yourcompany.salesagent.analytics.infrastructure;

public record AnalyticsFunnelCountsRow(
		long opportunitiesIdentified,
		long suggestionsCreated,
		long approvalsApproved,
		long outreachSent,
		long customerReplied,
		long excludedUnlinkedOutreach) {
}
