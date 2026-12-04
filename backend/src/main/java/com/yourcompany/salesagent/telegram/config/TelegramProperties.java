package com.yourcompany.salesagent.telegram.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.StringUtils;

@ConfigurationProperties("app.telegram")
public record TelegramProperties(
		String defaultApiBaseUrl,
		boolean pollingEnabled,
		long pollingIntervalMs) {

	public static final String DEFAULT_API_BASE_URL = "https://api.telegram.org";

	public String resolvedDefaultApiBaseUrl() {
		return StringUtils.hasText(defaultApiBaseUrl) ? defaultApiBaseUrl.strip() : DEFAULT_API_BASE_URL;
	}
}
