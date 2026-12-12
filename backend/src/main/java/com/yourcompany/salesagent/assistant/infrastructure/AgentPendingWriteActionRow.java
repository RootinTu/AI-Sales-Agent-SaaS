package com.yourcompany.salesagent.assistant.infrastructure;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

public record AgentPendingWriteActionRow(
		UUID id,
		UUID organizationId,
		UUID memberId,
		UUID userId,
		UUID conversationId,
		String toolName,
		String title,
		String summary,
		String riskLevel,
		Map<String, Object> arguments,
		Map<String, Object> preview,
		String status,
		String resultSummary,
		Instant createdAt,
		Instant decidedAt,
		Instant expiresAt) {
}
