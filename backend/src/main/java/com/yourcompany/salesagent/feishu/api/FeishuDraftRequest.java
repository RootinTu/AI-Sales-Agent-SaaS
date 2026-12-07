package com.yourcompany.salesagent.feishu.api;

import jakarta.validation.constraints.Size;

public record FeishuDraftRequest(
		@Size(max = 16) String targetLanguage,
		@Size(max = 1000) String extraInstruction,
		boolean useKnowledgeBase,
		@Size(max = 128) String replyToFeishuMessageId) {
}
