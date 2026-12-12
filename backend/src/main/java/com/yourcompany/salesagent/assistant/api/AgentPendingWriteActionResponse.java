package com.yourcompany.salesagent.assistant.api;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import com.yourcompany.salesagent.assistant.infrastructure.AgentPendingWriteActionRow;

public record AgentPendingWriteActionResponse(
		UUID id,
		String toolName,
		String title,
		String summary,
		String riskLevel,
		Map<String, Object> preview,
		String status,
		String resultSummary,
		Instant createdAt,
		Instant decidedAt,
		Instant expiresAt) {

	public static AgentPendingWriteActionResponse from(AgentPendingWriteActionRow row) {
		return new AgentPendingWriteActionResponse(
				row.id(),
				row.toolName(),
				row.title(),
				row.summary(),
				row.riskLevel(),
				row.preview() == null ? Map.of() : row.preview(),
				row.status(),
				row.resultSummary(),
				row.createdAt(),
				row.decidedAt(),
				row.expiresAt());
	}
}
