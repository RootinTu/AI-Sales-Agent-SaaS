package com.yourcompany.salesagent.feishu.infrastructure;

import java.time.Instant;
import java.util.UUID;

public class FeishuMessageRow {
	private UUID id;
	private UUID organizationId;
	private UUID conversationId;
	private String feishuMessageId;
	private String direction;
	private String messageType;
	private String bodyText;
	private String attachmentName;
	private String deliveryStatus;
	private String errorMessage;
	private UUID interactionId;
	private UUID senderMemberId;
	private String senderMemberName;
	private String senderOpenId;
	private String senderDisplayName;
	private String replyToFeishuMessageId;
	private Instant occurredAt;
	private Instant createdAt;

	public UUID getId() { return id; }
	public void setId(UUID id) { this.id = id; }
	public UUID getOrganizationId() { return organizationId; }
	public void setOrganizationId(UUID organizationId) { this.organizationId = organizationId; }
	public UUID getConversationId() { return conversationId; }
	public void setConversationId(UUID conversationId) { this.conversationId = conversationId; }
	public String getFeishuMessageId() { return feishuMessageId; }
	public void setFeishuMessageId(String feishuMessageId) { this.feishuMessageId = feishuMessageId; }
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
	public String getSenderOpenId() { return senderOpenId; }
	public void setSenderOpenId(String senderOpenId) { this.senderOpenId = senderOpenId; }
	public String getSenderDisplayName() { return senderDisplayName; }
	public void setSenderDisplayName(String senderDisplayName) { this.senderDisplayName = senderDisplayName; }
	public String getReplyToFeishuMessageId() { return replyToFeishuMessageId; }
	public void setReplyToFeishuMessageId(String replyToFeishuMessageId) { this.replyToFeishuMessageId = replyToFeishuMessageId; }
	public Instant getOccurredAt() { return occurredAt; }
	public void setOccurredAt(Instant occurredAt) { this.occurredAt = occurredAt; }
	public Instant getCreatedAt() { return createdAt; }
	public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
}
