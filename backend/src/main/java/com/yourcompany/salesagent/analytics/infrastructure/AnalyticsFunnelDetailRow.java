package com.yourcompany.salesagent.analytics.infrastructure;

import java.time.Instant;
import java.util.UUID;

public record AnalyticsFunnelDetailRow(
		UUID runId,
		UUID customerId,
		String customerName,
		UUID ownerMemberId,
		String ownerName,
		UUID actionRequestId,
		String actionType,
		UUID approvalId,
		String approvalStatus,
		Instant approvedAt,
		UUID mailMessageId,
		String mailSubject,
		Instant sentAt,
		Instant repliedAt,
		Instant occurredAt) {
}
