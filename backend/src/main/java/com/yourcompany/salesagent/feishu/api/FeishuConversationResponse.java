package com.yourcompany.salesagent.feishu.api;

import java.time.Instant;
import java.util.UUID;

import com.yourcompany.salesagent.feishu.infrastructure.FeishuConversationRow;

public record FeishuConversationResponse(
		UUID id,
		String chatId,
		String chatType,
		String displayName,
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

	public static FeishuConversationResponse from(FeishuConversationRow row) {
		return new FeishuConversationResponse(
				row.getId(),
				row.getChatId(),
				row.getChatType(),
				row.getDisplayName(),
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
