package com.yourcompany.salesagent.feishu.api;

import java.util.List;

public record FeishuAnalysisResponse(
		String summary,
		String sentiment,
		String intentLevel,
		List<String> keySignals,
		List<String> risks,
		String nextAction,
		String suggestedLanguage,
		String model) {
}
