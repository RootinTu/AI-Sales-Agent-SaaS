package com.yourcompany.salesagent.analytics.api;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

public record AnalyticsOverviewResponse(
		String preset,
		LocalDate startDate,
		LocalDate endDate,
		String timezone,
		boolean canViewAllOwners,
		SalesMetrics sales,
		AiUsageMetrics aiUsage,
		OutreachMetrics outreach,
		EfficiencyMetrics efficiency,
		Instant generatedAt) {

	public record SalesMetrics(
			String currency,
			List<String> availableCurrencies,
			int excludedOtherCurrencyWonCount,
			long newLeadsCount,
			long newCustomersCount,
			long newOpportunitiesCount,
			BigDecimal wonAmount,
			long lostCount,
			BigDecimal signedContractAmount,
			BigDecimal receivedAmount,
			BigDecimal overdueReceivableAmount) {
	}

	public record AiUsageMetrics(
			long agentRunCount,
			long agentSucceededCount,
			long agentFailedCount,
			BigDecimal agentSuccessRate,
			long toolCallCount,
			long approvalRequestedCount,
			long approvalApprovedCount,
			long approvalRejectedCount,
			long totalTokens,
			long inputTokens,
			long outputTokens,
			Long avgRunDurationMs) {
	}

	public record OutreachMetrics(
			long followUpCreatedCount,
			long followUpCompletedCount,
			long successfulOutreachCount,
			long repliedOutreachCount,
			long validReplyCount,
			BigDecimal replyRate,
			String replyAttributionRule,
			BigDecimal suggestionAdoptionRate) {
	}

	public record CurrencyCostItem(
			String currency,
			BigDecimal amount,
			long callCount) {
	}

	public record EfficiencyMetrics(
			BigDecimal modelCostAmount,
			String costCurrency,
			String costStatus,
			List<CurrencyCostItem> costByCurrency,
			BigDecimal avgCostPerAgentRun,
			BigDecimal avgCostPerOutreach,
			BigDecimal savedHours,
			String savedHoursStatus,
			BigDecimal roi,
			String roiStatus,
			String explanation) {
	}
}
