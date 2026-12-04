package com.yourcompany.salesagent.telegram.api;

import java.time.Instant;
import java.util.UUID;

public record TelegramAccountResponse(
		boolean configured,
		UUID organizationId,
		boolean hasBotToken,
		String botId,
		String botUsername,
		String botDisplayName,
		String botLink,
		String apiBaseUrl,
		String webhookUrl,
		String recommendedWebhookPath,
		String welcomeMessage,
		boolean enabled,
		boolean pollingEnabled,
		long lastUpdateId,
		Instant lastSyncAt,
		String lastError,
		long version,
		Instant updatedAt) {
}
