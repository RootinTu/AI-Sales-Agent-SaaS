package com.yourcompany.salesagent.telegram.api;

import java.util.List;

public record TelegramAnalysisResponse(
		String summary,
		String sentiment,
		String intentLevel,
		List<String> keySignals,
		List<String> risks,
		String nextAction,
		String suggestedLanguage,
		String model) {
}
