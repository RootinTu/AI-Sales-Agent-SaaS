package com.yourcompany.salesagent.telegram.api;

public record TelegramSyncResponse(
		int imported,
		long lastUpdateId,
		String message) {
}
