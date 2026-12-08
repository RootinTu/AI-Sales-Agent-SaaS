package com.yourcompany.salesagent.telegram.infrastructure;

import java.time.Instant;
import java.util.UUID;

public class TelegramBotAccountRow {
	private UUID organizationId;
	private UUID memberId;
	private UUID userId;
	private String encryptedBotToken;
	private String botId;
	private String botUsername;
	private String botDisplayName;
	private String apiBaseUrl;
	private String webhookSecret;
	private String webhookUrl;
	private String welcomeMessage;
	private boolean enabled;
	private boolean pollingEnabled;
	private long lastUpdateId;
	private Instant lastSyncAt;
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
	public String getEncryptedBotToken() { return encryptedBotToken; }
	public void setEncryptedBotToken(String encryptedBotToken) { this.encryptedBotToken = encryptedBotToken; }
	public String getBotId() { return botId; }
	public void setBotId(String botId) { this.botId = botId; }
	public String getBotUsername() { return botUsername; }
	public void setBotUsername(String botUsername) { this.botUsername = botUsername; }
	public String getBotDisplayName() { return botDisplayName; }
	public void setBotDisplayName(String botDisplayName) { this.botDisplayName = botDisplayName; }
	public String getApiBaseUrl() { return apiBaseUrl; }
	public void setApiBaseUrl(String apiBaseUrl) { this.apiBaseUrl = apiBaseUrl; }
	public String getWebhookSecret() { return webhookSecret; }
	public void setWebhookSecret(String webhookSecret) { this.webhookSecret = webhookSecret; }
	public String getWebhookUrl() { return webhookUrl; }
	public void setWebhookUrl(String webhookUrl) { this.webhookUrl = webhookUrl; }
	public String getWelcomeMessage() { return welcomeMessage; }
	public void setWelcomeMessage(String welcomeMessage) { this.welcomeMessage = welcomeMessage; }
	public boolean isEnabled() { return enabled; }
	public void setEnabled(boolean enabled) { this.enabled = enabled; }
	public boolean isPollingEnabled() { return pollingEnabled; }
	public void setPollingEnabled(boolean pollingEnabled) { this.pollingEnabled = pollingEnabled; }
	public long getLastUpdateId() { return lastUpdateId; }
	public void setLastUpdateId(long lastUpdateId) { this.lastUpdateId = lastUpdateId; }
	public Instant getLastSyncAt() { return lastSyncAt; }
	public void setLastSyncAt(Instant lastSyncAt) { this.lastSyncAt = lastSyncAt; }
	public String getLastError() { return lastError; }
	public void setLastError(String lastError) { this.lastError = lastError; }
	public long getVersion() { return version; }
	public void setVersion(long version) { this.version = version; }
	public Instant getCreatedAt() { return createdAt; }
	public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
	public Instant getUpdatedAt() { return updatedAt; }
	public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
}
