package com.yourcompany.salesagent.ai.api;

import java.time.Instant;
import java.util.List;

public record AiAgentModelSyncResponse(
		String provider,
		String source,
		int syncedCount,
		List<String> models,
		Instant syncedAt,
		AiModelStatusResponse status) {
}
