package com.yourcompany.salesagent.agent.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.yourcompany.salesagent.agent.infrastructure.AgentCandidateRow;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import com.yourcompany.salesagent.tool.email.GenerateEmailDraftTool;

import com.yourcompany.salesagent.agent.api.AgentRunCreateRequest;
import com.yourcompany.salesagent.agent.infrastructure.AgentRunRow;
import com.yourcompany.salesagent.agent.infrastructure.AgentWorkflowMapper;
import com.yourcompany.salesagent.auth.security.AuthPrincipal;
import com.yourcompany.salesagent.customer.api.CustomerResponse;
import com.yourcompany.salesagent.customer.domain.CustomerSource;
import com.yourcompany.salesagent.customer.domain.CustomerStage;
import com.yourcompany.salesagent.customer.domain.CustomerStatus;
import com.yourcompany.salesagent.file.application.FileStorageService;
import com.yourcompany.salesagent.file.domain.UploadedFile;
import com.yourcompany.salesagent.interaction.api.ChatAnalysisResponse;
import com.yourcompany.salesagent.interaction.application.ChatAnalysisService;
import com.yourcompany.salesagent.interaction.domain.ChatAnalysisStatus;

class SalesFollowUpAgentServiceTests {

	private static final UUID ORGANIZATION_ID = UUID.randomUUID();
	private static final Instant NOW = Instant.parse("2026-09-09T01:30:00Z");

	private final AgentWorkflowMapper mapper = mock(AgentWorkflowMapper.class);
	private final ChatAnalysisService chatAnalysisService = mock(ChatAnalysisService.class);
	private final FileStorageService fileStorageService = mock(FileStorageService.class);
	private final SalesFollowUpAgentService service = new SalesFollowUpAgentService(
			mapper,
			chatAnalysisService,
			fileStorageService,
			Clock.fixed(NOW, ZoneOffset.UTC),
			ORGANIZATION_ID);

	@SuppressWarnings({ "rawtypes", "unchecked" })
	@Test
	void recordsMcpAssistantTriggeredRunsInAgentHistory() {
		var principal = new AuthPrincipal(
				UUID.randomUUID(),
				UUID.randomUUID(),
				ORGANIZATION_ID,
				UUID.randomUUID(),
				"sales@example.test",
				"销售",
				"团队",
				"SALES",
				NOW.plusSeconds(900));
		var configId = UUID.randomUUID();
		var conversationId = UUID.randomUUID();
		when(mapper.selectDefaultConfigId(ORGANIZATION_ID)).thenReturn(configId);
		when(mapper.selectCandidates(eq(ORGANIZATION_ID), any(), any(), anyInt())).thenReturn(List.of());
		when(mapper.selectRun(eq(ORGANIZATION_ID), any())).thenAnswer(invocation -> {
			var row = new AgentRunRow();
			row.setId(invocation.getArgument(1));
			row.setName("客户跟进建议 Agent");
			row.setTriggerType("MCP_ASSISTANT");
			row.setStatus("COMPLETED");
			row.setScope(Map.of("triggerType", "MCP_ASSISTANT", "conversationId", conversationId.toString()));
			row.setOutputSummary(Map.of("message", "没有需要审批的建议"));
			row.setQueuedAt(NOW);
			row.setStartedAt(NOW);
			row.setCompletedAt(NOW);
			row.setCreatedAt(NOW);
			return row;
		});
		var scope = ArgumentCaptor.forClass(Map.class);
		var inputSnapshot = ArgumentCaptor.forClass(Map.class);

		var run = service.runFromMcpAssistant(principal, new AgentRunCreateRequest(5, 30, null), conversationId);

		assertThat(run.triggerType()).isEqualTo("MCP_ASSISTANT");
		verify(mapper).insertRun(
				any(),
				eq(ORGANIZATION_ID),
				eq(configId),
				eq(principal.memberId()),
				eq("MCP_ASSISTANT"),
				eq("RUNNING"),
				any(),
				eq(null),
				scope.capture(),
				inputSnapshot.capture(),
				eq(NOW),
				eq(NOW));
		assertThat(scope.getValue())
				.containsEntry("triggerType", "MCP_ASSISTANT")
				.containsEntry("conversationId", conversationId.toString())
				.containsEntry("recentDays", 30)
				.containsEntry("maxCustomers", 5);
		assertThat(inputSnapshot.getValue())
				.containsEntry("requestedBy", principal.email())
				.containsEntry("triggerType", "MCP_ASSISTANT")
				.containsEntry("conversationId", conversationId.toString());
	}

	@SuppressWarnings({ "rawtypes", "unchecked" })
	@Test
	void mcpEmailActionUsesUploadedAttachmentsInPayloadAndPreview() {
		var principal = principal();
		var configId = UUID.randomUUID();
		var customerId = UUID.randomUUID();
		var interactionId = UUID.randomUUID();
		var ownerMemberId = UUID.randomUUID();
		var conversationId = UUID.randomUUID();
		var fileId = UUID.randomUUID();
		var candidate = new AgentCandidateRow();
		candidate.setCustomerId(customerId);
		candidate.setCustomerName("宁波海天机械");
		candidate.setOwnerMemberId(ownerMemberId);
		candidate.setInteractionId(interactionId);
		var attachment = UploadedFile.create(fileId, ORGANIZATION_ID, principal.memberId(), null,
				"quote.pdf", "application/pdf", "pdf".getBytes(), "hash", NOW);
		var attachmentPreview = List.<Map<String, Object>>of(Map.of(
				"id", fileId.toString(),
				"name", "quote.pdf",
				"contentType", "application/pdf",
				"sizeBytes", 3L));
		when(mapper.selectDefaultConfigId(ORGANIZATION_ID)).thenReturn(configId);
		when(mapper.selectCandidates(eq(ORGANIZATION_ID), any(), any(), anyInt())).thenReturn(List.of(candidate));
		when(mapper.selectNotificationEmail(ORGANIZATION_ID, customerId, ownerMemberId)).thenReturn("hecheng@example.test");
		when(fileStorageService.requireActive(ORGANIZATION_ID, fileId)).thenReturn(attachment);
		when(fileStorageService.preview(List.of(attachment))).thenReturn(attachmentPreview);
		when(chatAnalysisService.analyze(ORGANIZATION_ID, customerId, interactionId, principal.memberId())).thenReturn(new ChatAnalysisResponse(
				UUID.randomUUID(), interactionId, 1, ChatAnalysisStatus.APPLIED,
				"客户希望本周看报价，需要安排跟进。", 82, "HIGH", "POSITIVE",
				List.of("报价"), List.of(), List.of(), List.of(), List.of("SEND_EMAIL"),
				"发送报价文件给客户", null, null, null, List.of("客户说本周想看报价"),
				"QWEN", "qwen-plus", "sales-follow-up-v1", NOW, NOW));
		when(mapper.selectRun(eq(ORGANIZATION_ID), any())).thenAnswer(invocation -> {
			var row = new AgentRunRow();
			row.setId(invocation.getArgument(1));
			row.setName("客户跟进建议 Agent");
			row.setTriggerType("MCP_ASSISTANT");
			row.setStatus("WAITING_APPROVAL");
			row.setScope(Map.of());
			row.setOutputSummary(Map.of("message", "已生成待审批跟进建议"));
			row.setPendingApprovalCount(1);
			row.setQueuedAt(NOW);
			row.setStartedAt(NOW);
			row.setCreatedAt(NOW);
			return row;
		});
		var payload = ArgumentCaptor.forClass(Map.class);
		var preview = ArgumentCaptor.forClass(Map.class);

		service.runFromMcpAssistant(principal, new AgentRunCreateRequest(5, 30, List.of(customerId)), conversationId, List.of(fileId));

		verify(mapper).insertActionRequest(
				any(), eq(ORGANIZATION_ID), any(), any(), eq(customerId), eq(principal.memberId()),
				eq("SEND_EMAIL"), eq("MEDIUM"), eq("AWAITING_APPROVAL"), eq("email.send"), eq("v1"),
				eq(true), eq("REQUIRE_APPROVAL"), any(), payload.capture(), any(), preview.capture(), any(), any());
		assertThat(payload.getValue())
				.containsEntry("attachmentRequired", true)
				.containsEntry("attachments", attachmentPreview);
		assertThat(preview.getValue()).containsEntry("attachments", attachmentPreview);
	}

	@SuppressWarnings({ "rawtypes", "unchecked" })
	@Test
	void draftRequiresApprovalAndProducesContentWithoutSending() {
		var principal = principal();
		var customerId = UUID.randomUUID();
		var interactionId = UUID.randomUUID();
		var candidate = new AgentCandidateRow();
		candidate.setCustomerId(customerId);
		candidate.setCustomerName("草稿客户");
		candidate.setInteractionId(interactionId);
		candidate.setOwnerMemberId(principal.memberId());
		when(mapper.selectDefaultConfigId(ORGANIZATION_ID)).thenReturn(UUID.randomUUID());
		when(mapper.selectCandidates(eq(ORGANIZATION_ID), any(), any(), anyInt())).thenReturn(List.of(candidate));
		when(chatAnalysisService.analyze(ORGANIZATION_ID, customerId, interactionId, principal.memberId()))
				.thenReturn(new ChatAnalysisResponse(UUID.randomUUID(), interactionId, 1, ChatAnalysisStatus.APPLIED,
						"客户希望本周看报价", 82, "HIGH", "POSITIVE", List.of(), List.of(), List.of(), List.of(),
						List.of("GENERATE_EMAIL_DRAFT"), "准备报价草稿", null, null, null, List.of("本周报价"),
						"QWEN", "qwen-plus", "sales-follow-up-v1", NOW, NOW));
		when(mapper.selectRun(eq(ORGANIZATION_ID), any())).thenAnswer(invocation -> {
			var row = new AgentRunRow();
			row.setId(invocation.getArgument(1));
			row.setStatus("WAITING_APPROVAL");
			row.setScope(Map.of());
			row.setOutputSummary(Map.of());
			return row;
		});
		service.runNow(principal, new AgentRunCreateRequest(5, 30, List.of(customerId)));
		var payload = ArgumentCaptor.forClass(Map.class);
		var preview = ArgumentCaptor.forClass(Map.class);
		verify(mapper).insertActionRequest(any(), eq(ORGANIZATION_ID), any(), any(), eq(customerId),
				eq(principal.memberId()), eq("GENERATE_EMAIL_DRAFT"), any(), eq("AWAITING_APPROVAL"),
				eq("email.draft.generate"), eq("v1"), eq(true), eq("REQUIRE_APPROVAL"), any(),
				payload.capture(), any(), preview.capture(), any(), any());
		var tool = new GenerateEmailDraftTool();
		var result = tool.execute(null, payload.getValue());
		assertThat(result.success()).isTrue();
		assertThat(result.output().get("body")).asString().contains("客户希望本周看报价");
		assertThat(preview.getValue()).containsAllEntriesOf(result.output()).doesNotContainKey("to");
		assertThat(tool.execute(null, Map.of("subject", "缺失正文")).success()).isFalse();
	}

	@SuppressWarnings({ "rawtypes", "unchecked" })
	@Test
	void emailActionIncludesRecipientInPayloadAndApprovalPreview() {
		var principal = principal();
		var configId = UUID.randomUUID();
		var customerId = UUID.randomUUID();
		var interactionId = UUID.randomUUID();
		var ownerMemberId = UUID.randomUUID();
		var candidate = new AgentCandidateRow();
		candidate.setCustomerId(customerId);
		candidate.setCustomerName("宁波海天机械");
		candidate.setOwnerMemberId(ownerMemberId);
		candidate.setInteractionId(interactionId);
		when(mapper.selectDefaultConfigId(ORGANIZATION_ID)).thenReturn(configId);
		when(mapper.selectCandidates(eq(ORGANIZATION_ID), any(), any(), anyInt())).thenReturn(List.of(candidate));
		when(mapper.selectNotificationEmail(ORGANIZATION_ID, customerId, ownerMemberId)).thenReturn("hecheng@example.test");
		when(chatAnalysisService.analyze(ORGANIZATION_ID, customerId, interactionId, principal.memberId())).thenReturn(new ChatAnalysisResponse(
				UUID.randomUUID(),
				interactionId,
				1,
				ChatAnalysisStatus.APPLIED,
				"客户希望本周看报价，需要安排跟进。",
				82,
				"HIGH",
				"POSITIVE",
				List.of("报价"),
				List.of(),
				List.of(),
				List.of(),
				List.of("SEND_EMAIL"),
				"发送报价文件给客户",
				null,
				null,
				null,
				List.of("客户说本周想看报价"),
				"QWEN",
				"qwen-plus",
				"sales-follow-up-v1",
				NOW,
				NOW));
		when(mapper.selectRun(eq(ORGANIZATION_ID), any())).thenAnswer(invocation -> {
			var row = new AgentRunRow();
			row.setId(invocation.getArgument(1));
			row.setName("客户跟进建议 Agent");
			row.setTriggerType("MANUAL");
			row.setStatus("WAITING_APPROVAL");
			row.setScope(Map.of());
			row.setOutputSummary(Map.of("message", "已生成待审批跟进建议"));
			row.setPendingApprovalCount(1);
			row.setQueuedAt(NOW);
			row.setStartedAt(NOW);
			row.setCreatedAt(NOW);
			return row;
		});
		var payload = ArgumentCaptor.forClass(Map.class);
		var preview = ArgumentCaptor.forClass(Map.class);
		when(fileStorageService.findRecentForCustomer(ORGANIZATION_ID, customerId, 3)).thenReturn(List.of());
		when(fileStorageService.preview(List.of())).thenReturn(List.of());

		service.runNow(principal, new AgentRunCreateRequest(5, 30, List.of(customerId)));

		verify(mapper).insertActionRequest(
				any(),
				eq(ORGANIZATION_ID),
				any(),
				any(),
				eq(customerId),
				eq(principal.memberId()),
				eq("SEND_EMAIL"),
				eq("MEDIUM"),
				eq("AWAITING_APPROVAL"),
				eq("email.send"),
				eq("v1"),
				eq(true),
				eq("REQUIRE_APPROVAL"),
				any(),
				payload.capture(),
				any(),
				preview.capture(),
				any(),
				any());
		assertThat(payload.getValue())
				.containsEntry("to", "hecheng@example.test")
				.containsEntry("subject", "跟进提醒：宁波海天机械")
				.containsEntry("attachmentRequired", true)
				.containsEntry("attachments", List.of());
		assertThat(payload.getValue().get("body")).asString().contains("客户希望本周看报价");
		assertThat(preview.getValue())
				.containsEntry("to", "hecheng@example.test")
				.containsEntry("subject", "跟进提醒：宁波海天机械")
				.containsEntry("action", "发送报价文件给客户")
				.containsEntry("attachmentRequired", true)
				.containsEntry("attachments", List.of());
		assertThat(preview.getValue().get("body")).asString().contains("客户希望本周看报价");
	}

	@SuppressWarnings({ "rawtypes", "unchecked" })
	@Test
	void explicitDocumentEmailCreatesHighRiskApprovalWithUploadedAttachment() {
		var principal = principal();
		var configId = UUID.randomUUID();
		var customerId = UUID.randomUUID();
		var fileId = UUID.randomUUID();
		var file = UploadedFile.create(fileId, ORGANIZATION_ID, principal.memberId(), null,
				"和成科技方案.docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
				"docx".getBytes(), "hash", NOW);
		var attachmentPreview = List.<Map<String, Object>>of(Map.of("id", fileId.toString(), "name", "和成科技方案.docx"));
		var customer = new CustomerResponse(customerId, "和成科技", null, "软件服务", "9999+",
				CustomerStage.LEAD, CustomerStatus.ACTIVE, CustomerSource.CHAT, principal.memberId(), "蔡景辉",
				88, null, null, NOW, null,
				new CustomerResponse.PrimaryContactResponse("李春和", "2564942830@qq.com", "13800000011"), NOW, NOW, 1);
		when(mapper.selectDefaultConfigId(ORGANIZATION_ID)).thenReturn(configId);
		when(fileStorageService.requireActive(ORGANIZATION_ID, fileId)).thenReturn(file);
		when(fileStorageService.preview(List.of(file))).thenReturn(attachmentPreview);
		var payload = ArgumentCaptor.forClass(Map.class);
		var preview = ArgumentCaptor.forClass(Map.class);

		var result = service.proposeDocumentEmailFromMcpAssistant(
				principal, customer, UUID.randomUUID(), "方案", List.of(fileId));

		assertThat(result.to()).isEqualTo("2564942830@qq.com");
		verify(mapper).insertActionRequest(
				any(), eq(ORGANIZATION_ID), eq(result.runId()), any(), eq(customerId), eq(principal.memberId()),
				eq("SEND_EMAIL"), eq("HIGH"), eq("AWAITING_APPROVAL"), eq("email.send"), eq("v1"),
				eq(true), eq("REQUIRE_APPROVAL"), any(), payload.capture(), any(), preview.capture(), any(), any());
		assertThat(payload.getValue())
				.containsEntry("to", "2564942830@qq.com")
				.containsEntry("attachmentRequired", true)
				.containsEntry("attachments", attachmentPreview);
		assertThat(preview.getValue()).containsEntry("attachments", attachmentPreview);
		verify(mapper).completeRun(eq(result.runId()), eq(ORGANIZATION_ID), eq("WAITING_APPROVAL"),
				eq(1), eq(1), eq(1), eq(0), eq(0), eq(1), any(), eq(null), eq(NOW));
	}

	private static AuthPrincipal principal() {
		return new AuthPrincipal(
				UUID.randomUUID(),
				UUID.randomUUID(),
				ORGANIZATION_ID,
				UUID.randomUUID(),
				"sales@example.test",
				"销售",
				"团队",
				"SALES",
				NOW.plusSeconds(900));
	}

	@Test
	void scheduledRunsUseTheActorsTenantAndStableBatchDeduplicationKey() {
		var tenant = UUID.randomUUID();
		var member = UUID.randomUUID();
		var principal = new AuthPrincipal(null, UUID.randomUUID(), tenant, member,
				"sales@example.test", "Sales", "Team", "SALES", NOW.plusSeconds(900));
		var configId = UUID.randomUUID();
		var batchId = UUID.randomUUID();
		when(mapper.selectDefaultConfigId(tenant)).thenReturn(configId);
		when(mapper.selectCandidates(eq(tenant), any(), any(), anyInt())).thenReturn(List.of());
		when(mapper.selectRun(eq(tenant), any())).thenAnswer(invocation -> {
			var row = new AgentRunRow(); row.setId(invocation.getArgument(1));
			row.setTriggerType("SCHEDULED"); row.setStatus("COMPLETED"); return row;
		});
		var result = service.runScheduled(principal, new AgentRunCreateRequest(5, 180, null), batchId);
		assertThat(result.triggerType()).isEqualTo("SCHEDULED");
		verify(mapper).insertRun(any(), eq(tenant), eq(configId), eq(member), eq("SCHEDULED"), eq("RUNNING"),
				any(), eq("proactive:" + batchId), any(), any(), eq(NOW), eq(NOW));
	}
}
