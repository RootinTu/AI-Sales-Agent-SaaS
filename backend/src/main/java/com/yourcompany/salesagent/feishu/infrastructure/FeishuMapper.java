package com.yourcompany.salesagent.feishu.infrastructure;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.apache.ibatis.annotations.Param;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;

public interface FeishuMapper {

	String selectOrganizationPlanCode(@Param("organizationId") UUID organizationId);

	FeishuBotAccountRow selectAccount(
			@Param("organizationId") UUID organizationId,
			@Param("memberId") UUID memberId);

	FeishuBotAccountRow selectAccountByWebhookKey(@Param("accountKey") UUID accountKey);

	int insertAccount(FeishuBotAccountRow row);

	int updateAccount(FeishuBotAccountRow row);

	int updateAccountProfile(
			@Param("organizationId") UUID organizationId,
			@Param("memberId") UUID memberId,
			@Param("botOpenId") String botOpenId,
			@Param("botName") String botName,
			@Param("lastError") String lastError,
			@Param("updatedAt") Instant updatedAt);

	int updateLastEvent(
			@Param("organizationId") UUID organizationId,
			@Param("memberId") UUID memberId,
			@Param("lastEventAt") Instant lastEventAt,
			@Param("lastError") String lastError);

	FeishuCustomerMatchRow selectCustomer(
			@Param("organizationId") UUID organizationId,
			@Param("customerId") UUID customerId);

	FeishuConversationRow selectConversationByChatId(
			@Param("organizationId") UUID organizationId,
			@Param("ownerMemberId") UUID ownerMemberId,
			@Param("chatId") String chatId);

	FeishuConversationRow selectConversation(
			@Param("organizationId") UUID organizationId,
			@Param("conversationId") UUID conversationId);

	FeishuConversationRow selectConversationForUser(
			@Param("organizationId") UUID organizationId,
			@Param("memberId") UUID memberId,
			@Param("conversationId") UUID conversationId);

	IPage<FeishuConversationRow> selectConversations(
			Page<FeishuConversationRow> page,
			@Param("organizationId") UUID organizationId,
			@Param("memberId") UUID memberId,
			@Param("teamScope") boolean teamScope,
			@Param("filter") String filter,
			@Param("query") String query);

	int insertConversation(FeishuConversationRow row);

	int updateConversationInbound(
			@Param("organizationId") UUID organizationId,
			@Param("conversationId") UUID conversationId,
			@Param("displayName") String displayName,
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

	int insertMessageIfAbsent(FeishuMessageRow row);

	int insertOutboundMessage(FeishuMessageRow row);

	int updateOutboundResult(
			@Param("organizationId") UUID organizationId,
			@Param("messageId") UUID messageId,
			@Param("feishuMessageId") String feishuMessageId,
			@Param("deliveryStatus") String deliveryStatus,
			@Param("errorMessage") String errorMessage,
			@Param("interactionId") UUID interactionId);

	int attachMessageInteraction(
			@Param("organizationId") UUID organizationId,
			@Param("messageId") UUID messageId,
			@Param("interactionId") UUID interactionId);

	List<FeishuMessageRow> selectConversationMessages(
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
