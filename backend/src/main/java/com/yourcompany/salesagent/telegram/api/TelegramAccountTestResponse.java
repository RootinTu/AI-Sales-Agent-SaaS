package com.yourcompany.salesagent.telegram.api;

public record TelegramAccountTestResponse(
		boolean ok,
		String botId,
		String botUsername,
		String botDisplayName,
		String botLink,
		String message) {
}
