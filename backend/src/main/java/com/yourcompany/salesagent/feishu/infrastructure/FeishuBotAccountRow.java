package com.yourcompany.salesagent.feishu.infrastructure;

import java.time.Instant;
import java.util.UUID;

public class FeishuBotAccountRow {
	private UUID organizationId;
	private UUID memberId;
	private UUID userId;
	private String appId;
	private String encryptedAppSecret;
	private String verificationToken;
	private String encryptedEncryptKey;
	private String apiBaseUrl;
	private String botOpenId;
	private String botName;
	private boolean enabled;
	private Instant lastEventAt;
	private String lastError;
	private long version;
	private Instant createdAt;
	private Instant updatedAt;

	public UUID getOrganizationId() { return organizationId; }
	public void setOrganizationId(UUID organizationId) { this.organizationId = organizationId; }
	public UUID getMemberId() { return memberId; }
	public void setMemberId(UUID memberId) { this.memberId = memberId; }
	public UUID getUserId() { return userId; }
	public void setUserId(UUID userId) { this.userId = userId; }
	public String getAppId() { return appId; }
	public void setAppId(String appId) { this.appId = appId; }
	public String getEncryptedAppSecret() { return encryptedAppSecret; }
	public void setEncryptedAppSecret(String encryptedAppSecret) { this.encryptedAppSecret = encryptedAppSecret; }
	public String getVerificationToken() { return verificationToken; }
	public void setVerificationToken(String verificationToken) { this.verificationToken = verificationToken; }
	public String getEncryptedEncryptKey() { return encryptedEncryptKey; }
	public void setEncryptedEncryptKey(String encryptedEncryptKey) { this.encryptedEncryptKey = encryptedEncryptKey; }
	public String getApiBaseUrl() { return apiBaseUrl; }
	public void setApiBaseUrl(String apiBaseUrl) { this.apiBaseUrl = apiBaseUrl; }
	public String getBotOpenId() { return botOpenId; }
	public void setBotOpenId(String botOpenId) { this.botOpenId = botOpenId; }
	public String getBotName() { return botName; }
	public void setBotName(String botName) { this.botName = botName; }
	public boolean isEnabled() { return enabled; }
	public void setEnabled(boolean enabled) { this.enabled = enabled; }
	public Instant getLastEventAt() { return lastEventAt; }
	public void setLastEventAt(Instant lastEventAt) { this.lastEventAt = lastEventAt; }
	public String getLastError() { return lastError; }
	public void setLastError(String lastError) { this.lastError = lastError; }
	public long getVersion() { return version; }
	public void setVersion(long version) { this.version = version; }
	public Instant getCreatedAt() { return createdAt; }
	public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
	public Instant getUpdatedAt() { return updatedAt; }
	public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
}
