package com.yourcompany.salesagent.assistant;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yourcompany.salesagent.ai.application.*;
import com.yourcompany.salesagent.ai.infrastructure.AiOrchestrationClient;
import com.yourcompany.salesagent.ai.infrastructure.PythonAiClient.PythonAiException;
import com.yourcompany.salesagent.agent.application.SalesFollowUpAgentService;
import com.yourcompany.salesagent.approval.application.ApprovalService;
import com.yourcompany.salesagent.assistant.api.AssistantChatResponse;
import com.yourcompany.salesagent.assistant.api.AssistantChatRequest;
import com.yourcompany.salesagent.assistant.application.*;
import com.yourcompany.salesagent.assistant.infrastructure.*;
import com.yourcompany.salesagent.auth.security.AuthPrincipal;
import com.yourcompany.salesagent.customer.api.CustomerResponse;
import com.yourcompany.salesagent.customer.application.CustomerService;
import com.yourcompany.salesagent.customer.domain.CustomerSource;
import com.yourcompany.salesagent.customer.domain.CustomerStage;
import com.yourcompany.salesagent.customer.domain.CustomerStatus;
import com.yourcompany.salesagent.file.application.FileStorageService;
import com.yourcompany.salesagent.file.domain.UploadedFile;
import com.yourcompany.salesagent.followup.application.FollowUpService;
import com.yourcompany.salesagent.interaction.application.InteractionService;
import com.yourcompany.salesagent.mail.application.MailConversationService;
import com.yourcompany.salesagent.opportunity.application.OpportunityService;
import com.yourcompany.salesagent.commercial.application.QuoteService;
import reactor.core.publisher.Flux;
import tools.jackson.databind.json.JsonMapper;

class AssistantStreamingTests {
	final AssistantConversationMapper mapper = mock(AssistantConversationMapper.class);
	final ApprovalService approvals = mock(ApprovalService.class);
	final AiModelService settings = mock(AiModelService.class);
	final AiOrchestrationClient model = mock(AiOrchestrationClient.class);
	final ModelCallRecorder modelCallRecorder = mock(ModelCallRecorder.class);
	final FileStorageService fileStorageService = mock(FileStorageService.class);
	final CustomerService customers = mock(CustomerService.class);
	final SalesFollowUpAgentService agentService = mock(SalesFollowUpAgentService.class);
	final com.yourcompany.salesagent.knowledge.application.KnowledgeService knowledge = mock(com.yourcompany.salesagent.knowledge.application.KnowledgeService.class);
	final PlatformTransactionManager tx = mock(PlatformTransactionManager.class);
	final UUID conversationId = UUID.randomUUID();
	final AuthPrincipal principal = new AuthPrincipal(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
			UUID.randomUUID(), "sales@example.test", "销售", "团队", "SALES", Instant.now().plusSeconds(900));
	final List<String> events = new ArrayList<>();
	AssistantChatResponse saved;
	AssistantChatService service;

	@BeforeEach
	void setup() {
		when(tx.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
		doAnswer(invocation -> { events.add("commit"); return null; }).when(tx).commit(any());
		when(approvals.findApprovals(principal, "PENDING", 0, 10)).thenReturn(Page.of(1, 10));
		when(settings.requireRuntimeConfiguration(any(), any())).thenReturn(new AiModelRuntimeConfiguration("QWEN", "test", "https://example.test", "test-key"));
		when(settings.requireAgentRuntimeConfiguration(any(), any())).thenReturn(new AiModelRuntimeConfiguration("VOLCENGINE_ARK", "doubao-seed-2.1-pro", "https://ark.cn-beijing.volces.com/api/plan/v3", "ark-agent-key"));
		when(model.planAssistantAction(any(), anyString(), anyMap(), anyList())).thenAnswer(invocation -> {
			var message = invocation.getArgument(1, String.class);
			if (message.contains("待审批")) {
				return plan("BUSINESS_ACTION", "approval.list", Map.of());
			}
			if (message.contains("发送方案")) {
				return plan("BUSINESS_ACTION", "email.send.prepare", Map.of(
						"customerName", "和成科技", "documentType", "方案"));
			}
			return plan("ANSWER", null, Map.of());
		});
		service = new AssistantChatService(mapper, customers, mock(InteractionService.class),
				agentService, approvals, mock(FollowUpService.class),
				JsonMapper.builder().build(), Clock.systemUTC(), settings, model, modelCallRecorder, fileStorageService, tx,
				knowledge);
	}

	void receive(String type, Object data) {
		events.add(type);
		if (type.equals("done")) saved = (AssistantChatResponse) data;
	}

	@Test
	void knowledgeIntentWithoutToolStillRetrievesAuthorizedDocuments() {
		when(model.planAssistantAction(any(), anyString(), anyMap(), anyList()))
				.thenReturn(plan("KNOWLEDGE_QUERY", null, Map.of()));
		when(knowledge.ask(eq(principal), any())).thenReturn(new com.yourcompany.salesagent.knowledge.api.KnowledgeAnswerResponse(
				"没有相关资料", List.of(), null));
		service.streamChat(principal, conversationId, "报价制度", null, this::receive);
		assertThat(saved.content()).isEqualTo("没有相关资料");
		verify(knowledge).ask(eq(principal), argThat(input -> input.question().equals("报价制度")));
		verify(model, never()).streamAssistantReplyWithUsage(any(), anyString(), anyString());
	}

	@Test
	void knowledgeAnswersKeepCitationsAndAvoidASecondUnGroundedSummary() {
		when(model.planAssistantAction(any(), anyString(), anyMap(), anyList()))
				.thenReturn(plan("BUSINESS_ACTION", "knowledge.query", Map.of("question", "报价审批")));
		var source = new com.yourcompany.salesagent.knowledge.api.KnowledgeAnswerResponse.Source(
				UUID.randomUUID(), UUID.randomUUID(), "报价制度", 0, 2, "需要经理审批", 0.8, 1);
		when(knowledge.ask(eq(principal), any())).thenReturn(new com.yourcompany.salesagent.knowledge.api.KnowledgeAnswerResponse(
				"需要经理审批。[资料 1]", List.of(source), new ModelUsage(20, 10, 30, 0L, null)));
		service.streamChat(principal, conversationId, "知识库里报价需要谁审批", null, this::receive);
		assertThat(saved.content()).isEqualTo("需要经理审批。[资料 1]");
		assertThat(saved.data()).containsEntry("knowledgeSources", List.of(source));
		assertThat(events).containsSubsequence("commit", "done");
		verify(model, never()).streamAssistantReplyWithUsage(any(), anyString(), anyString());
	}

	@Test
	void emitsModelDeltasBeforeCompletionAndDoneAfterCommit() {
		when(model.streamAssistantReplyWithUsage(any(), anyString(), anyString())).thenReturn(Flux.just(
						new AiOrchestrationClient.StreamChunk("没有", null, null, "test"),
						new AiOrchestrationClient.StreamChunk("待审批建议", new ModelUsage(20, 8, 28, 0L, null), "chatcmpl-test", "test"))
				.doOnComplete(() -> assertThat(events).contains("delta").doesNotContain("done")));
		service.streamChat(principal, conversationId, "查看待审批", null, this::receive);
		assertThat(saved.content()).isEqualTo("没有待审批建议");
		assertThat(events).containsSubsequence("tool", "result", "delta", "delta", "commit", "done");
		assertThat(saved.toolTraces()).allMatch(trace -> trace.status().equals("SUCCEEDED"));
		assertThat(saved.data()).containsKey("modelUsage");
		verify(approvals, times(1)).findApprovals(principal, "PENDING", 0, 10);
		verify(modelCallRecorder, atLeastOnce()).record(any());
	}

	@Test
	void keepsPartialAnswerAndBusinessResultOnModelFailureWithoutRepeatingTools() {
		when(model.streamAssistantReplyWithUsage(any(), anyString(), anyString())).thenReturn(
				Flux.concat(Flux.just(new AiOrchestrationClient.StreamChunk("已查询", null, null, "test")),
						Flux.error(new IllegalStateException("secret provider detail"))));
		service.streamChat(principal, conversationId, "查看待审批", null, this::receive);
		assertThat(saved.content()).startsWith("已查询").contains("现在没有待审批建议").doesNotContain("secret provider detail");
		assertThat(saved.data()).containsEntry("streamStatus", "INTERRUPTED");
		assertThat(events).containsSubsequence("commit", "error", "done");
		verify(approvals, times(1)).findApprovals(principal, "PENDING", 0, 10);
	}

	@Test
	void blocksBusinessIntentRoutingWithoutConfiguredModel() {
		when(settings.requireRuntimeConfiguration(any(), any())).thenThrow(new AiModelNotConfiguredException("未配置"));
		service.streamChat(principal, conversationId, "查看待审批", null, this::receive);
		assertThat(saved.content()).contains("配置并启用 AI 模型");
		verify(approvals, never()).findApprovals(any(), anyString(), anyInt(), anyInt());
	}

	@Test
	void answersCapabilityQuestionWithoutCallingPythonPlanner() {
		service.streamChat(principal, conversationId, "你能做什么？", null, this::receive);

		assertThat(saved.content()).contains("MCP 轻辅助模式").contains("准备带附件的方案/报价邮件");
		assertThat(saved.toolTraces()).anyMatch(trace -> trace.name().equals("assistant.router"));
		verify(model, never()).planAssistantAction(any(), anyString(), anyMap(), anyList());
		verify(model, never()).streamAssistantReplyWithUsage(any(), anyString(), anyString());
	}

	@Test
	void reportsPythonPlannerFailureAsAiServiceConfigurationProblem() {
		when(model.planAssistantAction(any(), anyString(), anyMap(), anyList()))
				.thenThrow(new PythonAiException("Python AI service returned status 401"));

		service.streamChat(principal, conversationId, "查看待审批", null, this::receive);

		assertThat(saved.content()).contains("AI 规划服务暂时不可用").contains("AI 服务地址和内部令牌配置");
		assertThat(events).containsSubsequence("error", "done");
		verifyNoInteractions(approvals);
	}

	@Test
	void doesNotEmitDoneIfHistoryCannotBeSaved() {
		when(settings.requireRuntimeConfiguration(any(), any())).thenThrow(new AiModelNotConfiguredException("未配置"));
		when(mapper.insertMessage(any(), any(), any(), anyString(), anyString(), any(), anyString(), anyMap(), any()))
				.thenThrow(new IllegalStateException("database unavailable"));
		assertThatThrownBy(() -> service.streamChat(principal, conversationId, "查看待审批", null, this::receive)).isInstanceOf(IllegalStateException.class);
		assertThat(events).doesNotContain("done");
	}

	@Test
	void refusesAnotherMembersConversationBeforeExecutingTools() {
		when(mapper.selectConversation(principal.organizationId(), conversationId)).thenReturn(new AssistantConversationRow(
				conversationId, principal.organizationId(), UUID.randomUUID(), UUID.randomUUID(), "会话", "WEB", "OPEN", null, null, null, 0));
		assertThatThrownBy(() -> service.beginStream(principal, new AssistantChatRequest(conversationId, "查看待审批", null, "WEB")))
				.isInstanceOf(AssistantWorkflowException.class);
		verifyNoInteractions(approvals, model);
	}

	@Test
	void savesAttachmentPreviewWithUserMessageBeforeStreaming() {
		var fileId = UUID.randomUUID();
		var now = Instant.parse("2026-09-14T09:00:00Z");
		var file = UploadedFile.create(fileId, principal.organizationId(), principal.memberId(), null,
				"quote.pdf", "application/pdf", "pdf".getBytes(), "hash", now);
		when(mapper.selectConversation(principal.organizationId(), conversationId)).thenReturn(new AssistantConversationRow(
				conversationId, principal.organizationId(), principal.userId(), principal.memberId(), "会话", "WEB", "OPEN", null, now, now, 0));
		when(fileStorageService.requireActive(principal.organizationId(), fileId)).thenReturn(file);
		when(fileStorageService.preview(List.of(file))).thenReturn(List.of(Map.of(
				"id", fileId.toString(),
				"name", "quote.pdf",
				"contentType", "application/pdf",
				"sizeBytes", 3L)));

		service.beginStream(principal, new AssistantChatRequest(conversationId, "运行 Agent 分析云岚科技", List.of(fileId), "WEB"));

		verify(mapper).insertMessage(any(), eq(principal.organizationId()), eq(conversationId), eq("USER"),
				eq("运行 Agent 分析云岚科技"), isNull(), eq("[]"), argThat(data -> data.containsKey("attachments")), any());
	}

	@Test
	void asksForAttachmentInsteadOfReturningGenericHelpForDocumentEmail() {
		service.streamChat(principal, conversationId, "给和成科技发送方案", null, this::receive);

		assertThat(saved.content()).contains("需要带上文件").contains("点击发送后上传");
		assertThat(saved.data()).containsEntry("attachmentRequired", true);
		assertThat(saved.toolTraces()).anyMatch(trace -> trace.name().equals("email.send.prepare"));
		verifyNoInteractions(agentService);
	}

	@Test
	void createsApprovalForDocumentEmailWhenAttachmentIsProvided() {
		var now = Instant.parse("2026-09-14T09:00:00Z");
		var fileId = UUID.randomUUID();
		var customerId = UUID.randomUUID();
		var approvalId = UUID.randomUUID();
		var runId = UUID.randomUUID();
		var actionRequestId = UUID.randomUUID();
		var file = UploadedFile.create(fileId, principal.organizationId(), principal.memberId(), null,
				"和成科技方案.docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
				"docx".getBytes(), "hash", now);
		var attachmentPreview = List.<Map<String, Object>>of(Map.of("id", fileId.toString(), "name", "和成科技方案.docx"));
		var customer = new CustomerResponse(customerId, "和成科技", null, "软件服务", "9999+",
				CustomerStage.LEAD, CustomerStatus.ACTIVE, CustomerSource.CHAT, principal.memberId(), "蔡景辉",
				85, null, null, now, null,
				new CustomerResponse.PrimaryContactResponse("李春和", "2564942830@qq.com", "13800000011"), now, now, 1);
		var page = new Page<CustomerResponse>(1, 5).setRecords(List.of(customer));
		when(customers.findCustomers(principal, "和成科技", null, null, 0, 5)).thenReturn(page);
		when(fileStorageService.requireActive(principal.organizationId(), fileId)).thenReturn(file);
		when(fileStorageService.preview(List.of(file))).thenReturn(attachmentPreview);
		when(agentService.proposeDocumentEmailFromMcpAssistant(principal, customer, conversationId, "方案", List.of(fileId)))
				.thenReturn(new SalesFollowUpAgentService.McpDocumentEmailResult(
						runId, approvalId, actionRequestId, "2564942830@qq.com", "和成科技方案"));

		service.streamChat(principal, conversationId, "给和成科技发送方案", List.of(fileId), this::receive);

		assertThat(saved.content()).contains("当前尚未发送").contains("审批通过后");
		assertThat(saved.data()).containsEntry("approvalId", approvalId).containsEntry("to", "2564942830@qq.com");
		verify(agentService).proposeDocumentEmailFromMcpAssistant(principal, customer, conversationId, "方案", List.of(fileId));
	}

    @Test
    void ambiguousCustomerSearchNeverCreatesADuplicate() {
        when(model.planAssistantAction(any(), anyString(), anyMap(), anyList()))
            .thenReturn(plan("BUSINESS_ACTION", "interaction.chat_import", Map.of("customerName", "云岚", "createCustomer", true, "chatContent", "客户希望报价")));
        var one = new CustomerResponse(UUID.randomUUID(), "云岚科技", null, null, null, CustomerStage.LEAD, CustomerStatus.ACTIVE, CustomerSource.CHAT, null, null, null, null, null, null, null, null, Instant.now(), Instant.now(), 0);
        var two = new CustomerResponse(UUID.randomUUID(), "云岚制造", null, null, null, CustomerStage.LEAD, CustomerStatus.ACTIVE, CustomerSource.CHAT, null, null, null, null, null, null, null, null, Instant.now(), Instant.now(), 0);
        when(customers.findCustomers(principal, "云岚", null, null, 0, 5)).thenReturn(new Page<CustomerResponse>(1, 5).setRecords(List.of(one, two)));
        service.streamChat(principal, conversationId, "新建客户云岚并导入聊天", null, this::receive);
        verify(customers, never()).createCustomer(any(), any());
        verifyNoInteractions(agentService);
        assertThat(saved.content()).contains("多个相似客户");
    }

	@Test
	void lightModeBlocksAutonomousAgentRunAndGuidesUserToAgentWorkspace() {
		service.streamChat(principal, conversationId, "运行 Agent 分析云岚科技", null, "LIGHT", false, this::receive);

		verifyNoInteractions(agentService);
		assertThat(saved.content()).contains("MCP 助手仅支持").contains("自主 Agent");
		assertThat(saved.data()).containsEntry("agentModeRestricted", true);
	}

	@Test
	void restrictsAgentModeToSvipOrganizationsEvenWithDesktopClient() {
		when(mapper.selectOrganizationPlanCode(principal.organizationId())).thenReturn("STARTER");

		var webCaps = service.capabilities(principal, false);
		assertThat(webCaps.agentModeAvailable()).isFalse();
		assertThat(webCaps.customerServiceAvailable()).isFalse();
		assertThat(webCaps.availableModes()).containsExactly("LIGHT");
		assertThatThrownBy(() -> service.beginStream(
				principal,
				new AssistantChatRequest(conversationId, "查客户并写邮件", null, "WEB", "AGENT"),
				false))
				.isInstanceOf(org.springframework.security.access.AccessDeniedException.class)
				.hasMessageContaining("企业 SVIP");

		// 即使伪造桌面客户端标识，非 SVIP 团队也无法绕过后端团队权限校验
		var desktopCaps = service.capabilities(principal, true);
		assertThat(desktopCaps.agentModeAvailable()).isFalse();
		assertThat(desktopCaps.customerServiceAvailable()).isFalse();
		assertThat(desktopCaps.desktopClient()).isTrue();
		assertThat(desktopCaps.availableModes()).containsExactly("LIGHT");
		assertThatThrownBy(() -> service.beginStream(
				principal,
				new AssistantChatRequest(conversationId, "查客户并写邮件", null, "DESKTOP", "AGENT"),
				true))
				.isInstanceOf(org.springframework.security.access.AccessDeniedException.class)
				.hasMessageContaining("企业 SVIP");
		assertThatThrownBy(() -> service.findConversations(principal, "AGENT", 0, 20))
				.isInstanceOf(org.springframework.security.access.AccessDeniedException.class);

		when(mapper.selectOrganizationPlanCode(principal.organizationId())).thenReturn("SVIP");
		var svipCaps = service.capabilities(principal, false);
		assertThat(svipCaps.svip()).isTrue();
		assertThat(svipCaps.agentModeAvailable()).isTrue();
		assertThat(svipCaps.customerServiceAvailable()).isTrue();
		assertThat(svipCaps.availableModes()).containsExactly("LIGHT", "AGENT");
	}

	@Test
	void autonomousAgentExecutesMultiStepReactLoopWithMemoryAndDraftsApprovalEmail() {
		when(mapper.selectOrganizationPlanCode(principal.organizationId())).thenReturn("SVIP");
		var now = Instant.parse("2026-09-15T09:00:00Z");
		var customerId = UUID.randomUUID();
		var approvalId = UUID.randomUUID();
		var runId = UUID.randomUUID();
		var actionId = UUID.randomUUID();
		var customer = new CustomerResponse(customerId, "云岚科技", null, "软件服务", "200-500",
				CustomerStage.PROPOSAL, CustomerStatus.ACTIVE, CustomerSource.CHAT, principal.memberId(), "销售",
				90, null, "发送报价", now, null,
				new CustomerResponse.PrimaryContactResponse("林婉清", "lin@example.com", "13800000001"), now, now, 1);
		when(customers.findCustomers(principal, "云岚科技", null, null, 0, 5))
				.thenReturn(new Page<CustomerResponse>(1, 5).setRecords(List.of(customer)));

		var historyRow = new AssistantMessageRow(
				UUID.randomUUID(), principal.organizationId(), conversationId, "USER",
				"昨天聊过云岚科技的需求", null, "[]", Map.of(), now.minusSeconds(60));
		when(mapper.selectRecentMessages(principal.organizationId(), conversationId, 12))
				.thenReturn(List.of(historyRow));

		var source = new com.yourcompany.salesagent.knowledge.api.KnowledgeAnswerResponse.Source(
				UUID.randomUUID(), UUID.randomUUID(), "私有化折扣政策", 0, 1, "九折需经理审批", 0.9, 1);
		when(knowledge.ask(eq(principal), any()))
				.thenReturn(new com.yourcompany.salesagent.knowledge.api.KnowledgeAnswerResponse("九折需经理审批。[资料 1]", List.of(source), null));
		when(agentService.proposeIntelligentEmailFromMcpAssistant(
				eq(principal), eq(customer), eq(conversationId), anyString(), anyString(), any(), anyList()))
				.thenReturn(new SalesFollowUpAgentService.McpDocumentEmailResult(runId, approvalId, actionId, "lin@example.com", "云岚科技私有化方案跟进"));

		var step1 = new AiOrchestrationClient.AgentStepPlan(
				"BUSINESS_ACTION", "先查看云岚科技客户档案", "", "customer.detail", Map.of("customerName", "云岚科技"),
				0.95, false, List.of(), new ModelUsage(10, 5, 15, 0L, null), "req-1", "test");
		var step2 = new AiOrchestrationClient.AgentStepPlan(
				"BUSINESS_ACTION", "再检索企业私有化折扣政策", "", "knowledge.query", Map.of("question", "私有化折扣政策"),
				0.94, false, List.of(), new ModelUsage(12, 6, 18, 0L, null), "req-2", "test");
		var step3 = new AiOrchestrationClient.AgentStepPlan(
				"BUSINESS_ACTION", "综合痛点和折扣政策起草跟进邮件", "", "email.draft.intelligent",
				Map.of("customerName", "云岚科技", "subject", "云岚科技私有化方案跟进", "body", "林总您好，结合贵司需求为您准备了私有化方案。"),
				0.96, true, List.of(), new ModelUsage(14, 7, 21, 0L, null), "req-3", "test");

		when(model.planAgentStep(any(), anyString(), eq("AGENT"), anyMap(), anyList(), anyList(), anyList()))
				.thenReturn(step1, step2, step3);
		when(model.streamAssistantReplyWithUsage(any(), anyString(), anyString(), eq("AGENT"), anyList()))
				.thenReturn(Flux.just(new AiOrchestrationClient.StreamChunk("已完成多步检索并生成待审批定制邮件。", new ModelUsage(20, 10, 30, 0L, null), "req-4", "test")));

		var richService = new AssistantChatService(
				mapper, customers, mock(InteractionService.class),
				agentService, approvals, mock(FollowUpService.class),
				JsonMapper.builder().build(), Clock.systemUTC(), settings, model, modelCallRecorder,
				fileStorageService, tx, knowledge,
				mock(OpportunityService.class), mock(QuoteService.class), mock(MailConversationService.class));

		richService.streamChat(principal, conversationId, "帮我查一下云岚科技和折扣政策并写跟进邮件", null, "AGENT", false, this::receive);

		assertThat(saved.content()).isEqualTo("已完成多步检索并生成待审批定制邮件。");
		assertThat(saved.data()).containsEntry("assistantMode", "AGENT");
		assertThat(saved.data()).containsEntry("agentMultiStep", true);
		assertThat(saved.data()).containsEntry("observationCount", 3);
		assertThat(saved.data()).containsEntry("approvalId", approvalId);
		assertThat(saved.data()).containsKey("knowledgeSources");
		assertThat(saved.toolTraces()).extracting(AssistantChatResponse.AssistantToolTrace::name)
				.contains("assistant.agent.step", "customer.detail", "knowledge.query", "email.draft.intelligent");
		verify(model, org.mockito.Mockito.atLeastOnce()).planAgentStep(
				argThat(cfg -> "VOLCENGINE_ARK".equals(cfg.provider()) && "doubao-seed-2.1-pro".equals(cfg.model())),
				anyString(), eq("AGENT"), anyMap(), anyList(), anyList(), anyList());
		verify(model).streamAssistantReplyWithUsage(
				argThat(cfg -> "VOLCENGINE_ARK".equals(cfg.provider()) && "doubao-seed-2.1-pro".equals(cfg.model())),
				anyString(),
				anyString(),
				eq("AGENT"),
				argThat(hist -> !hist.isEmpty() && String.valueOf(hist.get(0).get("content")).contains("昨天聊过云岚科技")));
	}

	@Test
	void autonomousAgentLocalStorageSkipsDatabasePersistenceAndUsesClientHistory() {
		when(mapper.selectOrganizationPlanCode(principal.organizationId())).thenReturn("SVIP");
		when(settings.resolveAgentRuntimeConfiguration(principal.organizationId(), principal.memberId(), "deepseek-v4-pro"))
				.thenReturn(new AiModelService.ResolvedAgentModel(
						new AiModelRuntimeConfiguration("VOLCENGINE_ARK", "deepseek-v4-pro", "https://ark.cn-beijing.volces.com/api/plan/v3", "ark-key"),
						true));
		var step1 = new AiOrchestrationClient.AgentStepPlan(
				"ANSWER", "直接基于本地上下文回答", "已收到你的本地追问。", null, Map.of(),
				0.95, true, List.of(), new ModelUsage(15, 10, 25, 0L, null), "req-local-1", "deepseek-v4-pro");
		when(model.planAgentStep(any(), anyString(), eq("AGENT"), anyMap(), anyList(), anyList(), anyList()))
				.thenReturn(step1);
		when(model.streamAssistantReplyWithUsage(any(), anyString(), anyString(), eq("AGENT"), anyList()))
				.thenReturn(Flux.just(new AiOrchestrationClient.StreamChunk("已收到你的本地追问。", new ModelUsage(10, 8, 18, 0L, null), "req-local-2", "deepseek-v4-pro")));

		var localHistory = List.of(new AssistantChatRequest.LocalHistoryMessage("user", "上一轮讨论了华东客户报价"));
		var request = new AssistantChatRequest(conversationId, "继续补充风险点", null, "DESKTOP", "AGENT", "deepseek-v4-pro", "LOCAL", localHistory);
		var resolvedId = service.beginStream(principal, request, true);
		assertThat(resolvedId).isEqualTo(conversationId);
		service.streamChat(principal, resolvedId, request.message(), null, "AGENT", "deepseek-v4-pro", "LOCAL", localHistory, true, this::receive);

		assertThat(saved.content()).isEqualTo("已收到你的本地追问。");
		assertThat(saved.data()).containsEntry("storageMode", "LOCAL");
		verify(mapper, never()).insertConversation(any(), any(), any(), any(), any(), any(), any(), any(), any());
		verify(mapper, never()).insertMessage(any(), any(), any(), any(), any(), any(), any(), any(), any());
		verify(mapper, never()).touchConversation(any(), any(), any(), any());
		verify(model).planAgentStep(
				argThat(cfg -> "deepseek-v4-pro".equals(cfg.model())),
				anyString(), eq("AGENT"), anyMap(), anyList(),
				argThat(hist -> hist.size() == 1 && String.valueOf(hist.get(0).get("content")).contains("华东客户报价")),
				anyList());
	}

	@Test
	void lightModeConversationSetsSevenDayExpiryAndRejectsCrossModeReuse() {
		var now = Instant.parse("2026-09-14T09:00:00Z");
		var agentRow = new AssistantConversationRow(
				conversationId, principal.organizationId(), principal.userId(), principal.memberId(),
				"Agent 会话", "DESKTOP", "AGENT", "OPEN", now, null, now, now, 0);
		when(mapper.selectConversation(principal.organizationId(), conversationId)).thenReturn(agentRow);

		assertThatThrownBy(() -> service.beginStream(principal, new AssistantChatRequest(conversationId, "查待审批", null, "WEB", "LIGHT")))
				.isInstanceOf(AssistantWorkflowException.class)
				.hasMessageContaining("其他助手模式");

		var expiredRow = new AssistantConversationRow(
				conversationId, principal.organizationId(), principal.userId(), principal.memberId(),
				"过期会话", "WEB", "LIGHT", "OPEN", now.minusSeconds(700_000), now.minusSeconds(60), now.minusSeconds(700_000), now.minusSeconds(700_000), 0);
		when(mapper.selectConversation(principal.organizationId(), conversationId)).thenReturn(expiredRow);
		assertThatThrownBy(() -> service.beginStream(principal, new AssistantChatRequest(conversationId, "查待审批", null, "WEB", "LIGHT")))
				.isInstanceOf(AssistantWorkflowException.class)
				.hasMessageContaining("7 天");
	}

	private static AiOrchestrationClient.AssistantPlan plan(String intent, String toolName, Map<String, Object> arguments) {
		return new AiOrchestrationClient.AssistantPlan(
				intent, "", toolName, arguments, 0.95, false, List.of(),
				new ModelUsage(10, 5, 15, 0L, null), "plan-request", "test");
	}
}
