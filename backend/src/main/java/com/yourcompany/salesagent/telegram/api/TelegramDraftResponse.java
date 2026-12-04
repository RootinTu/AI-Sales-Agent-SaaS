package com.yourcompany.salesagent.telegram.api;

import java.util.List;

public record TelegramDraftResponse(
		String draft,
		String language,
		List<String> knowledgeSources,
		String model) {
}
