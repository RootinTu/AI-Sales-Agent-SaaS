package com.yourcompany.salesagent.telegram.api;

import jakarta.validation.constraints.Size;

public record TelegramAccountRequest(
		@Size(max = 256) String botToken,
		@Size(max = 300) String apiBaseUrl,
		@Size(max = 2000) String welcomeMessage,
		boolean enabled,
		boolean pollingEnabled,
		Long version) {
}
