package com.yourcompany.salesagent.ai.api;

import java.util.List;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record AiAgentModelUpdateRequest(
		boolean enabled,
		@Pattern(regexp = "QWEN|VOLCENGINE_ARK|OPENAI_COMPATIBLE") String provider,
		@Size(max = 120) String model,
		@Size(max = 500) String baseUrl,
		@Size(max = 500) String apiKey,
		@Size(max = 30) List<@NotBlank @Size(max = 120) String> availableModels,
		@Size(max = 500) String accessKey,
		@Size(max = 500) String secretKey) {

	public AiAgentModelUpdateRequest(
			boolean enabled,
			String provider,
			String model,
			String baseUrl,
			String apiKey) {
		this(enabled, provider, model, baseUrl, apiKey, null, null, null);
	}
}
