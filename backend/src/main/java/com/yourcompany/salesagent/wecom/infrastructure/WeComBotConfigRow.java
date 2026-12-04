package com.yourcompany.salesagent.wecom.infrastructure;

import java.time.Instant;
import java.util.UUID;

public class WeComBotConfigRow {
	private UUID organizationId;
	private String botId;
	private String encryptedSecret;
	private String wsUrl;
	private boolean enabled;
	private boolean autoImportLeads;
	private boolean autoImportKnowledge;
	private String defaultKnowledgeCategory;
	private String defaultKnowledgeVisibility;
	private Instant lastConnectedAt;
	private Instant lastMessageAt;
	private String lastError;
	private long version;
	private Instant createdAt;
	private Instant updatedAt;

	public UUID getOrganizationId() { return organizationId; }
	public void setOrganizationId(UUID organizationId) { this.organizationId = organizationId; }
	public String getBotId() { return botId; }
	public void setBotId(String botId) { this.botId = botId; }
	public String getEncryptedSecret() { return encryptedSecret; }
	public void setEncryptedSecret(String encryptedSecret) { this.encryptedSecret = encryptedSecret; }
	public String getWsUrl() { return wsUrl; }
	public void setWsUrl(String wsUrl) { this.wsUrl = wsUrl; }
	public boolean isEnabled() { return enabled; }
	public void setEnabled(boolean enabled) { this.enabled = enabled; }
	public boolean isAutoImportLeads() { return autoImportLeads; }
	public void setAutoImportLeads(boolean autoImportLeads) { this.autoImportLeads = autoImportLeads; }
	public boolean isAutoImportKnowledge() { return autoImportKnowledge; }
	public void setAutoImportKnowledge(boolean autoImportKnowledge) { this.autoImportKnowledge = autoImportKnowledge; }
	public String getDefaultKnowledgeCategory() { return defaultKnowledgeCategory; }
	public void setDefaultKnowledgeCategory(String defaultKnowledgeCategory) { this.defaultKnowledgeCategory = defaultKnowledgeCategory; }
	public String getDefaultKnowledgeVisibility() { return defaultKnowledgeVisibility; }
	public void setDefaultKnowledgeVisibility(String defaultKnowledgeVisibility) { this.defaultKnowledgeVisibility = defaultKnowledgeVisibility; }
	public Instant getLastConnectedAt() { return lastConnectedAt; }
	public void setLastConnectedAt(Instant lastConnectedAt) { this.lastConnectedAt = lastConnectedAt; }
	public Instant getLastMessageAt() { return lastMessageAt; }
	public void setLastMessageAt(Instant lastMessageAt) { this.lastMessageAt = lastMessageAt; }
	public String getLastError() { return lastError; }
	public void setLastError(String lastError) { this.lastError = lastError; }
	public long getVersion() { return version; }
	public void setVersion(long version) { this.version = version; }
	public Instant getCreatedAt() { return createdAt; }
	public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
	public Instant getUpdatedAt() { return updatedAt; }
	public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
}
