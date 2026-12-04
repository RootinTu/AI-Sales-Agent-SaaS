package com.yourcompany.salesagent.telegram.api;

import jakarta.validation.constraints.Size;

public record TelegramDraftRequest(
		@Size(max = 16) String targetLanguage,
		@Size(max = 1000) String extraInstruction,
		boolean useKnowledgeBase,
		Long replyToTelegramMessageId) {
}
