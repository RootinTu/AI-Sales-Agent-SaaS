package com.yourcompany.salesagent.assistant.infrastructure;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.apache.ibatis.annotations.Param;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;

public interface AssistantConversationMapper {

	AssistantConversationRow selectConversation(
			@Param("organizationId") UUID organizationId,
			@Param("conversationId") UUID conversationId);

	IPage<AssistantConversationRow> selectConversations(
			Page<AssistantConversationRow> page,
			@Param("organizationId") UUID organizationId,
			@Param("memberId") UUID memberId,
			@Param("mode") String mode,
			@Param("now") Instant now);

	int insertConversation(
			@Param("id") UUID id,
			@Param("organizationId") UUID organizationId,
			@Param("userId") UUID userId,
			@Param("memberId") UUID memberId,
			@Param("title") String title,
			@Param("channel") String channel,
			@Param("mode") String mode,
			@Param("expiresAt") Instant expiresAt,
			@Param("now") Instant now);

	int touchConversation(
			@Param("organizationId") UUID organizationId,
			@Param("conversationId") UUID conversationId,
			@Param("expiresAt") Instant expiresAt,
			@Param("now") Instant now);

	int deleteConversation(
			@Param("organizationId") UUID organizationId,
			@Param("memberId") UUID memberId,
			@Param("conversationId") UUID conversationId);

	int deleteExpiredConversations(@Param("now") Instant now);

	int insertMessage(
			@Param("id") UUID id,
			@Param("organizationId") UUID organizationId,
			@Param("conversationId") UUID conversationId,
			@Param("role") String role,
			@Param("content") String content,
			@Param("reasoningSummary") String reasoningSummary,
			@Param("toolTracesJson") String toolTracesJson,
			@Param("data") Map<String, Object> data,
			@Param("createdAt") Instant createdAt);

	IPage<AssistantMessageRow> selectMessages(
			Page<AssistantMessageRow> page,
			@Param("organizationId") UUID organizationId,
			@Param("conversationId") UUID conversationId);

	List<AssistantMessageRow> selectRecentMessages(
			@Param("organizationId") UUID organizationId,
			@Param("conversationId") UUID conversationId,
			@Param("limit") int limit);

	String selectOrganizationPlanCode(@Param("organizationId") UUID organizationId);

	int insertPendingWriteAction(
			@Param("id") UUID id,
			@Param("organizationId") UUID organizationId,
			@Param("memberId") UUID memberId,
			@Param("userId") UUID userId,
			@Param("conversationId") UUID conversationId,
			@Param("toolName") String toolName,
			@Param("title") String title,
			@Param("summary") String summary,
			@Param("riskLevel") String riskLevel,
			@Param("arguments") Map<String, Object> arguments,
			@Param("preview") Map<String, Object> preview,
			@Param("createdAt") Instant createdAt,
			@Param("expiresAt") Instant expiresAt);

	AgentPendingWriteActionRow selectPendingWriteAction(
			@Param("organizationId") UUID organizationId,
			@Param("id") UUID id);

	List<AgentPendingWriteActionRow> selectPendingWriteActionsByIds(
			@Param("organizationId") UUID organizationId,
			@Param("ids") List<UUID> ids);

	int decidePendingWriteAction(
			@Param("organizationId") UUID organizationId,
			@Param("id") UUID id,
			@Param("status") String status,
			@Param("resultSummary") String resultSummary,
			@Param("decidedAt") Instant decidedAt);

	int insertDesktopRun(
			@Param("id") UUID id,
			@Param("organizationId") UUID organizationId,
			@Param("memberId") UUID memberId,
			@Param("userId") UUID userId,
			@Param("conversationId") UUID conversationId,
			@Param("storageMode") String storageMode,
			@Param("requestedModel") String requestedModel,
			@Param("userMessage") String userMessage,
			@Param("snapshot") Map<String, Object> snapshot,
			@Param("pendingCallId") UUID pendingCallId,
			@Param("pendingToolName") String pendingToolName,
			@Param("createdAt") Instant createdAt,
			@Param("expiresAt") Instant expiresAt);

	AgentDesktopRunRow selectDesktopRun(
			@Param("organizationId") UUID organizationId,
			@Param("id") UUID id);

	int claimDesktopRun(
			@Param("organizationId") UUID organizationId,
			@Param("id") UUID id,
			@Param("callId") UUID callId,
			@Param("now") Instant now,
			@Param("leaseExpiresAt") Instant leaseExpiresAt);

	int pauseDesktopRun(
			@Param("organizationId") UUID organizationId,
			@Param("id") UUID id,
			@Param("snapshot") Map<String, Object> snapshot,
			@Param("pendingCallId") UUID pendingCallId,
			@Param("pendingToolName") String pendingToolName,
			@Param("updatedAt") Instant updatedAt,
			@Param("expiresAt") Instant expiresAt);

	int finishDesktopRun(
			@Param("organizationId") UUID organizationId,
			@Param("id") UUID id,
			@Param("status") String status,
			@Param("snapshot") Map<String, Object> snapshot,
			@Param("updatedAt") Instant updatedAt);

	int deleteExpiredDesktopRuns(
			@Param("now") Instant now,
			@Param("runningStaleBefore") Instant runningStaleBefore);
}
