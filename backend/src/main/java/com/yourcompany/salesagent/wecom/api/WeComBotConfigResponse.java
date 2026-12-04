package com.yourcompany.salesagent.wecom.api;

import java.time.Instant;
import java.util.List;

public record WeComBotConfigResponse(
		String botId,
		boolean secretConfigured,
		String wsUrl,
		boolean enabled,
		boolean autoImportLeads,
		boolean autoImportKnowledge,
		String defaultKnowledgeCategory,
		String defaultKnowledgeVisibility,
		String connectionStatus,
		Instant lastConnectedAt,
		Instant lastMessageAt,
		String lastError,
		long version,
		List<WeComImportLogResponse> recentImports) {
}
