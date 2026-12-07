package com.yourcompany.salesagent.feishu.api;

import java.time.Instant;
import java.util.UUID;

import com.yourcompany.salesagent.feishu.infrastructure.FeishuMessageRow;

public record FeishuMessageResponse(
		UUID id,
		UUID conversationId,
		String feishuMessageId,
		String direction,
		String messageType,
		String bodyText,
		String attachmentName,
		String deliveryStatus,
		String errorMessage,
		UUID interactionId,
		UUID senderMemberId,
		String senderMemberName,
		String senderOpenId,
		String senderDisplayName,
		String replyToFeishuMessageId,
		Instant occurredAt,
		Instant createdAt) {

	public static FeishuMessageResponse from(FeishuMessageRow row) {
		return new FeishuMessageResponse(
				row.getId(),
				row.getConversationId(),
				row.getFeishuMessageId(),
				row.getDirection(),
				row.getMessageType(),
				row.getBodyText(),
				row.getAttachmentName(),
				row.getDeliveryStatus(),
				row.getErrorMessage(),
				row.getInteractionId(),
				row.getSenderMemberId(),
				row.getSenderMemberName(),
				row.getSenderOpenId(),
				row.getSenderDisplayName(),
				row.getReplyToFeishuMessageId(),
				row.getOccurredAt(),
				row.getCreatedAt());
	}
}
