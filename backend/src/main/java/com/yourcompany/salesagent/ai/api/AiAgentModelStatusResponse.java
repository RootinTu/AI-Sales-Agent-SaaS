package com.yourcompany.salesagent.ai.api;

import java.time.Instant;
import java.util.List;

public record AiAgentModelStatusResponse(
		boolean enabled,
		String provider,
		String model,
		String baseUrl,
		boolean apiKeyConfigured,
		boolean ready,
		String status,
		List<String> availableModels,
		boolean controlPlaneCredentialsConfigured,
		Instant modelsSyncedAt,
		String embeddingModel) {

	public AiAgentModelStatusResponse(
			boolean enabled,
			String provider,
			String model,
			String baseUrl,
			boolean apiKeyConfigured,
			boolean ready,
			String status) {
		this(enabled, provider, model, baseUrl, apiKeyConfigured, ready, status, List.of(), false, null, null);
	}

	public AiAgentModelStatusResponse(
			boolean enabled,
			String provider,
			String model,
			String baseUrl,
			boolean apiKeyConfigured,
			boolean ready,
			String status,
			List<String> availableModels) {
		this(enabled, provider, model, baseUrl, apiKeyConfigured, ready, status, availableModels, false, null, null);
	}

	public AiAgentModelStatusResponse(
			boolean enabled,
			String provider,
			String model,
			String baseUrl,
			boolean apiKeyConfigured,
			boolean ready,
			String status,
			List<String> availableModels,
			boolean controlPlaneCredentialsConfigured,
			Instant modelsSyncedAt) {
		this(enabled, provider, model, baseUrl, apiKeyConfigured, ready, status, availableModels,
				controlPlaneCredentialsConfigured, modelsSyncedAt, null);
	}
}
