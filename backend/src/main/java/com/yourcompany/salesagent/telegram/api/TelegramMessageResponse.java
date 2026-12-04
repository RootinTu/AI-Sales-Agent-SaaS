package com.yourcompany.salesagent.telegram.api;

import java.time.Instant;
import java.util.UUID;

import com.yourcompany.salesagent.telegram.infrastructure.TelegramMessageRow;

public record TelegramMessageResponse(
		UUID id,
		UUID conversationId,
		Long telegramMessageId,
		String direction,
		String messageType,
		String bodyText,
		String attachmentName,
		String deliveryStatus,
		String errorMessage,
		UUID interactionId,
		UUID senderMemberId,
		String senderMemberName,
		String senderDisplayName,
		String senderUsername,
		Long replyToTelegramMessageId,
		Instant occurredAt,
		Instant createdAt) {

	public static TelegramMessageResponse from(TelegramMessageRow row) {
		return new TelegramMessageResponse(
				row.getId(),
				row.getConversationId(),
				row.getTelegramMessageId(),
				row.getDirection(),
				row.getMessageType(),
				row.getBodyText(),
				row.getAttachmentName(),
				row.getDeliveryStatus(),
				row.getErrorMessage(),
				row.getInteractionId(),
				row.getSenderMemberId(),
				row.getSenderMemberName(),
				row.getSenderDisplayName(),
				row.getSenderUsername(),
				row.getReplyToTelegramMessageId(),
				row.getOccurredAt(),
				row.getCreatedAt());
	}
}
