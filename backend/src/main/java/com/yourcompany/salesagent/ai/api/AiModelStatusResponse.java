package com.yourcompany.salesagent.ai.api;

public record AiModelStatusResponse(
		String provider,
		String model,
		String embeddingModel,
		String baseUrl,
		boolean apiKeyConfigured,
		boolean ready,
		String status,
		AiModelUsageResponse usage,
		AiAgentModelStatusResponse agent,
		String configScope,
		boolean personalConfigured) {

	public AiModelStatusResponse(
			String provider,
			String model,
			String embeddingModel,
			String baseUrl,
			boolean apiKeyConfigured,
			boolean ready,
			String status,
			AiModelUsageResponse usage) {
		this(provider, model, embeddingModel, baseUrl, apiKeyConfigured, ready, status, usage, null, "TEAM_FALLBACK", false);
	}

	public AiModelStatusResponse(
			String provider,
			String model,
			String embeddingModel,
			String baseUrl,
			boolean apiKeyConfigured,
			boolean ready,
			String status,
			AiModelUsageResponse usage,
			AiAgentModelStatusResponse agent) {
		this(provider, model, embeddingModel, baseUrl, apiKeyConfigured, ready, status, usage, agent, "TEAM_FALLBACK", false);
	}
}
