package com.yourcompany.salesagent.shared.security;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Component
@ConfigurationProperties(prefix = "app.rate-limit")
public class RateLimitProperties {
	private boolean enabled = true;
	private boolean trustProxyHeaders = true;
	private int loginPerMinute = 15;
	private int refreshPerMinute = 30;
	private int webhookPerMinute = 120;
	private int aiPerMinute = 40;
	private int redeemPerMinute = 10;

	public boolean isEnabled() { return enabled; }
	public void setEnabled(boolean enabled) { this.enabled = enabled; }
	public boolean isTrustProxyHeaders() { return trustProxyHeaders; }
	public void setTrustProxyHeaders(boolean trustProxyHeaders) { this.trustProxyHeaders = trustProxyHeaders; }
	public int getLoginPerMinute() { return loginPerMinute; }
	public void setLoginPerMinute(int loginPerMinute) { this.loginPerMinute = loginPerMinute; }
	public int getRefreshPerMinute() { return refreshPerMinute; }
	public void setRefreshPerMinute(int refreshPerMinute) { this.refreshPerMinute = refreshPerMinute; }
	public int getWebhookPerMinute() { return webhookPerMinute; }
	public void setWebhookPerMinute(int webhookPerMinute) { this.webhookPerMinute = webhookPerMinute; }
	public int getAiPerMinute() { return aiPerMinute; }
	public void setAiPerMinute(int aiPerMinute) { this.aiPerMinute = aiPerMinute; }
	public int getRedeemPerMinute() { return redeemPerMinute; }
	public void setRedeemPerMinute(int redeemPerMinute) { this.redeemPerMinute = redeemPerMinute; }
}
