package com.yourcompany.salesagent.assistant.infrastructure;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

public record AgentDesktopRunRow(
		UUID id,
		UUID organizationId,
		UUID memberId,
		UUID userId,
		UUID conversationId,
		String storageMode,
		String requestedModel,
		String userMessage,
		Map<String, Object> snapshot,
		UUID pendingCallId,
		String pendingToolName,
		String status,
		Instant createdAt,
		Instant updatedAt,
		Instant expiresAt) {
}
