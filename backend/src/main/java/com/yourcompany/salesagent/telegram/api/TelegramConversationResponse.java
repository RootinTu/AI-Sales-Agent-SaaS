package com.yourcompany.salesagent.telegram.api;

import java.time.Instant;
import java.util.UUID;

import com.yourcompany.salesagent.telegram.infrastructure.TelegramConversationRow;

public record TelegramConversationResponse(
		UUID id,
		String chatId,
		String chatType,
		String username,
		String displayName,
		String languageCode,
		UUID customerId,
		String customerName,
		UUID ownerMemberId,
		String ownerName,
		String status,
		int unreadCount,
		Instant lastInboundAt,
		Instant lastMessageAt,
		String lastMessagePreview,
		Instant createdAt,
		Instant updatedAt) {

	public static TelegramConversationResponse from(TelegramConversationRow row) {
		return new TelegramConversationResponse(
				row.getId(),
				row.getChatId(),
				row.getChatType(),
				row.getUsername(),
				row.getDisplayName(),
				row.getLanguageCode(),
				row.getCustomerId(),
				row.getCustomerName(),
				row.getOwnerMemberId(),
				row.getOwnerName(),
				row.getStatus(),
				row.getUnreadCount(),
				row.getLastInboundAt(),
				row.getLastMessageAt(),
				row.getLastMessagePreview(),
				row.getCreatedAt(),
				row.getUpdatedAt());
	}
}
