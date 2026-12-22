package com.yourcompany.salesagent.analytics.infrastructure;

import java.math.BigDecimal;

public record AnalyticsSalesRow(
		long newLeadsCount,
		long newCustomersCount,
		long newOpportunitiesCount,
		BigDecimal wonAmount,
		int excludedOtherCurrencyWonCount,
		long lostCount,
		BigDecimal signedContractAmount,
		BigDecimal receivedAmount,
		BigDecimal overdueReceivableAmount) {
}
