package com.yourcompany.salesagent.feishu.api;

import java.util.List;

public record FeishuDraftResponse(
		String draft,
		String language,
		List<String> knowledgeSources,
		String model) {
}
