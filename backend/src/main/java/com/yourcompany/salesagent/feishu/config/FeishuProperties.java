package com.yourcompany.salesagent.feishu.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.StringUtils;

@ConfigurationProperties("app.feishu")
public record FeishuProperties(String defaultApiBaseUrl) {

	public static final String DEFAULT_API_BASE_URL = "https://open.feishu.cn";

	public String resolvedDefaultApiBaseUrl() {
		return StringUtils.hasText(defaultApiBaseUrl) ? defaultApiBaseUrl.strip() : DEFAULT_API_BASE_URL;
	}
}
