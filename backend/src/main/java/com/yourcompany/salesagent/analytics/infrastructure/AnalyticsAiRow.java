package com.yourcompany.salesagent.analytics.infrastructure;

import java.math.BigDecimal;

public record AnalyticsAiRow(
		long agentRunCount,
		long agentSucceededCount,
		long agentFailedCount,
		long toolCallCount,
		long approvalRequestedCount,
		long approvalApprovedCount,
		long approvalRejectedCount,
		long totalTokens,
		long inputTokens,
		long outputTokens,
		Long avgRunDurationMs,
		BigDecimal modelCostAmount,
		String costCurrency,
		int costCurrencyCount) {
}
