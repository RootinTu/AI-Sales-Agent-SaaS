package com.yourcompany.salesagent.telegram.infrastructure;

import java.time.Instant;
import java.util.UUID;

public class TelegramConversationRow {
	private UUID id;
	private UUID organizationId;
	private String chatId;
	private String chatType;
	private String username;
	private String displayName;
	private String languageCode;
	private UUID customerId;
	private String customerName;
	private UUID ownerMemberId;
	private String ownerName;
	private String status;
	private int unreadCount;
	private Instant lastInboundAt;
	private Instant lastMessageAt;
	private String lastMessagePreview;
	private Instant createdAt;
	private Instant updatedAt;

	public UUID getId() { return id; }
	public void setId(UUID id) { this.id = id; }
	public UUID getOrganizationId() { return organizationId; }
	public void setOrganizationId(UUID organizationId) { this.organizationId = organizationId; }
	public String getChatId() { return chatId; }
	public void setChatId(String chatId) { this.chatId = chatId; }
	public String getChatType() { return chatType; }
	public void setChatType(String chatType) { this.chatType = chatType; }
	public String getUsername() { return username; }
	public void setUsername(String username) { this.username = username; }
	public String getDisplayName() { return displayName; }
	public void setDisplayName(String displayName) { this.displayName = displayName; }
	public String getLanguageCode() { return languageCode; }
	public void setLanguageCode(String languageCode) { this.languageCode = languageCode; }
	public UUID getCustomerId() { return customerId; }
	public void setCustomerId(UUID customerId) { this.customerId = customerId; }
	public String getCustomerName() { return customerName; }
	public void setCustomerName(String customerName) { this.customerName = customerName; }
	public UUID getOwnerMemberId() { return ownerMemberId; }
	public void setOwnerMemberId(UUID ownerMemberId) { this.ownerMemberId = ownerMemberId; }
	public String getOwnerName() { return ownerName; }
	public void setOwnerName(String ownerName) { this.ownerName = ownerName; }
	public String getStatus() { return status; }
	public void setStatus(String status) { this.status = status; }
	public int getUnreadCount() { return unreadCount; }
	public void setUnreadCount(int unreadCount) { this.unreadCount = unreadCount; }
	public Instant getLastInboundAt() { return lastInboundAt; }
	public void setLastInboundAt(Instant lastInboundAt) { this.lastInboundAt = lastInboundAt; }
	public Instant getLastMessageAt() { return lastMessageAt; }
	public void setLastMessageAt(Instant lastMessageAt) { this.lastMessageAt = lastMessageAt; }
	public String getLastMessagePreview() { return lastMessagePreview; }
	public void setLastMessagePreview(String lastMessagePreview) { this.lastMessagePreview = lastMessagePreview; }
	public Instant getCreatedAt() { return createdAt; }
	public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
	public Instant getUpdatedAt() { return updatedAt; }
	public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
}
