package com.yourcompany.salesagent.wecom.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("app.wecom")
public record WeComProperties(
		boolean enabled,
		String defaultWsUrl,
		long heartbeatIntervalMs,
		long reconnectBaseDelayMs,
		long maxReconnectDelayMs) {

	public String resolvedDefaultWsUrl() {
		return (defaultWsUrl == null || defaultWsUrl.isBlank())
				? "wss://openws.work.weixin.qq.com"
				: defaultWsUrl.strip();
	}

	public long resolvedHeartbeatIntervalMs() {
		return heartbeatIntervalMs > 0 ? heartbeatIntervalMs : 30_000L;
	}

	public long resolvedReconnectBaseDelayMs() {
		return reconnectBaseDelayMs > 0 ? reconnectBaseDelayMs : 3_000L;
	}

	public long resolvedMaxReconnectDelayMs() {
		return maxReconnectDelayMs > 0 ? maxReconnectDelayMs : 60_000L;
	}
}
