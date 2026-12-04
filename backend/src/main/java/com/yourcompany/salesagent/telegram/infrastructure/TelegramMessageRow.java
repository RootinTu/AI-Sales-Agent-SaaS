package com.yourcompany.salesagent.telegram.infrastructure;

import java.time.Instant;
import java.util.UUID;

public class TelegramMessageRow {
	private UUID id;
	private UUID organizationId;
	private UUID conversationId;
	private Long telegramMessageId;
	private String direction;
	private String messageType;
	private String bodyText;
	private String attachmentName;
	private String deliveryStatus;
	private String errorMessage;
	private UUID interactionId;
	private UUID senderMemberId;
	private String senderMemberName;
	private String senderDisplayName;
	private String senderUsername;
	private Long replyToTelegramMessageId;
	private Instant occurredAt;
	private Instant createdAt;

	public UUID getId() { return id; }
	public void setId(UUID id) { this.id = id; }
	public UUID getOrganizationId() { return organizationId; }
	public void setOrganizationId(UUID organizationId) { this.organizationId = organizationId; }
	public UUID getConversationId() { return conversationId; }
	public void setConversationId(UUID conversationId) { this.conversationId = conversationId; }
	public Long getTelegramMessageId() { return telegramMessageId; }
	public void setTelegramMessageId(Long telegramMessageId) { this.telegramMessageId = telegramMessageId; }
	public String getDirection() { return direction; }
	public void setDirection(String direction) { this.direction = direction; }
	public String getMessageType() { return messageType; }
	public void setMessageType(String messageType) { this.messageType = messageType; }
	public String getBodyText() { return bodyText; }
	public void setBodyText(String bodyText) { this.bodyText = bodyText; }
	public String getAttachmentName() { return attachmentName; }
	public void setAttachmentName(String attachmentName) { this.attachmentName = attachmentName; }
	public String getDeliveryStatus() { return deliveryStatus; }
	public void setDeliveryStatus(String deliveryStatus) { this.deliveryStatus = deliveryStatus; }
	public String getErrorMessage() { return errorMessage; }
	public void setErrorMessage(String errorMessage) { this.errorMessage = errorMessage; }
	public UUID getInteractionId() { return interactionId; }
	public void setInteractionId(UUID interactionId) { this.interactionId = interactionId; }
	public UUID getSenderMemberId() { return senderMemberId; }
	public void setSenderMemberId(UUID senderMemberId) { this.senderMemberId = senderMemberId; }
	public String getSenderMemberName() { return senderMemberName; }
	public void setSenderMemberName(String senderMemberName) { this.senderMemberName = senderMemberName; }
	public String getSenderDisplayName() { return senderDisplayName; }
	public void setSenderDisplayName(String senderDisplayName) { this.senderDisplayName = senderDisplayName; }
	public String getSenderUsername() { return senderUsername; }
	public void setSenderUsername(String senderUsername) { this.senderUsername = senderUsername; }
	public Long getReplyToTelegramMessageId() { return replyToTelegramMessageId; }
	public void setReplyToTelegramMessageId(Long replyToTelegramMessageId) { this.replyToTelegramMessageId = replyToTelegramMessageId; }
	public Instant getOccurredAt() { return occurredAt; }
	public void setOccurredAt(Instant occurredAt) { this.occurredAt = occurredAt; }
	public Instant getCreatedAt() { return createdAt; }
	public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
}
