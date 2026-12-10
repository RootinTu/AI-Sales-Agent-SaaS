package com.yourcompany.salesagent.telegram.infrastructure;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.apache.ibatis.annotations.Param;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;

public interface TelegramMapper {

	String selectOrganizationPlanCode(@Param("organizationId") UUID organizationId);

	TelegramBotAccountRow selectAccount(
			@Param("organizationId") UUID organizationId,
			@Param("memberId") UUID memberId);

	TelegramBotAccountRow selectAccountByWebhookKey(@Param("accountKey") UUID accountKey);

	List<TelegramBotAccountRow> selectPollingAccounts();

	int insertAccount(TelegramBotAccountRow row);

	int updateAccount(TelegramBotAccountRow row);

	int updateAccountProfile(
			@Param("organizationId") UUID organizationId,
			@Param("memberId") UUID memberId,
			@Param("botId") String botId,
			@Param("botUsername") String botUsername,
			@Param("botDisplayName") String botDisplayName,
			@Param("lastError") String lastError,
			@Param("updatedAt") Instant updatedAt);

	int updateWebhookState(
			@Param("organizationId") UUID organizationId,
			@Param("memberId") UUID memberId,
			@Param("webhookUrl") String webhookUrl,
			@Param("webhookSecret") String webhookSecret,
			@Param("pollingEnabled") boolean pollingEnabled,
			@Param("lastError") String lastError,
			@Param("updatedAt") Instant updatedAt);

	int updateSyncCursor(
			@Param("organizationId") UUID organizationId,
			@Param("memberId") UUID memberId,
			@Param("lastUpdateId") long lastUpdateId,
			@Param("lastSyncAt") Instant lastSyncAt,
			@Param("lastError") String lastError);

	TelegramCustomerMatchRow selectCustomer(
			@Param("organizationId") UUID organizationId,
			@Param("customerId") UUID customerId);

	TelegramConversationRow selectConversationByChatId(
			@Param("organizationId") UUID organizationId,
			@Param("ownerMemberId") UUID ownerMemberId,
			@Param("chatId") String chatId);

	TelegramConversationRow selectConversation(
			@Param("organizationId") UUID organizationId,
			@Param("conversationId") UUID conversationId);

	TelegramConversationRow selectConversationForUser(
			@Param("organizationId") UUID organizationId,
			@Param("memberId") UUID memberId,
			@Param("conversationId") UUID conversationId);

	IPage<TelegramConversationRow> selectConversations(
			Page<TelegramConversationRow> page,
			@Param("organizationId") UUID organizationId,
			@Param("memberId") UUID memberId,
			@Param("teamScope") boolean teamScope,
			@Param("filter") String filter,
			@Param("query") String query);

	int insertConversation(TelegramConversationRow row);

	int updateConversationInbound(
			@Param("organizationId") UUID organizationId,
			@Param("conversationId") UUID conversationId,
			@Param("username") String username,
			@Param("displayName") String displayName,
			@Param("languageCode") String languageCode,
			@Param("status") String status,
			@Param("lastInboundAt") Instant lastInboundAt,
			@Param("lastMessageAt") Instant lastMessageAt,
			@Param("lastMessagePreview") String lastMessagePreview,
			@Param("updatedAt") Instant updatedAt);

	int updateConversationOutbound(
			@Param("organizationId") UUID organizationId,
			@Param("conversationId") UUID conversationId,
			@Param("status") String status,
			@Param("lastMessageAt") Instant lastMessageAt,
			@Param("lastMessagePreview") String lastMessagePreview,
			@Param("updatedAt") Instant updatedAt);

	int touchConversationAfterAutoWelcome(
			@Param("organizationId") UUID organizationId,
			@Param("conversationId") UUID conversationId,
			@Param("lastMessageAt") Instant lastMessageAt,
			@Param("updatedAt") Instant updatedAt);

	int markConversationRead(
			@Param("organizationId") UUID organizationId,
			@Param("conversationId") UUID conversationId,
			@Param("updatedAt") Instant updatedAt);

	int linkConversationCustomer(
			@Param("organizationId") UUID organizationId,
			@Param("conversationId") UUID conversationId,
			@Param("customerId") UUID customerId,
			@Param("ownerMemberId") UUID ownerMemberId,
			@Param("status") String status,
			@Param("updatedAt") Instant updatedAt);

	int claimConversationToOrg(
			@Param("sourceOrganizationId") UUID sourceOrganizationId,
			@Param("conversationId") UUID conversationId,
			@Param("targetOrganizationId") UUID targetOrganizationId,
			@Param("targetOwnerMemberId") UUID targetOwnerMemberId,
			@Param("customerId") UUID customerId,
			@Param("status") String status,
			@Param("updatedAt") Instant updatedAt);

	int migrateConversationMessagesToOrg(
			@Param("sourceOrganizationId") UUID sourceOrganizationId,
			@Param("conversationId") UUID conversationId,
			@Param("targetOrganizationId") UUID targetOrganizationId,
			@Param("targetSenderMemberId") UUID targetSenderMemberId);

	int insertMessageIfAbsent(TelegramMessageRow row);

	int insertOutboundMessage(TelegramMessageRow row);

	int updateOutboundResult(
			@Param("organizationId") UUID organizationId,
			@Param("messageId") UUID messageId,
			@Param("telegramMessageId") Long telegramMessageId,
			@Param("deliveryStatus") String deliveryStatus,
			@Param("errorMessage") String errorMessage,
			@Param("interactionId") UUID interactionId);

	int attachMessageInteraction(
			@Param("organizationId") UUID organizationId,
			@Param("messageId") UUID messageId,
			@Param("interactionId") UUID interactionId);

	List<TelegramMessageRow> selectConversationMessages(
			@Param("organizationId") UUID organizationId,
			@Param("conversationId") UUID conversationId,
			@Param("limit") int limit);

	int insertInteraction(
			@Param("id") UUID id,
			@Param("organizationId") UUID organizationId,
			@Param("customerId") UUID customerId,
			@Param("direction") String direction,
			@Param("subject") String subject,
			@Param("bodyText") String bodyText,
			@Param("bodyPreview") String bodyPreview,
			@Param("externalId") String externalId,
			@Param("occurredAt") Instant occurredAt,
			@Param("createdAt") Instant createdAt);

	int touchCustomerLastInteraction(
			@Param("organizationId") UUID organizationId,
			@Param("customerId") UUID customerId,
			@Param("occurredAt") Instant occurredAt,
			@Param("updatedAt") Instant updatedAt);
}
