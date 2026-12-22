package com.yourcompany.salesagent.assistant;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.web.server.ResponseStatusException;

import com.yourcompany.salesagent.agent.application.SalesFollowUpAgentService;
import com.yourcompany.salesagent.ai.application.AiModelRuntimeConfiguration;
import com.yourcompany.salesagent.ai.application.AiModelService;
import com.yourcompany.salesagent.ai.application.ModelCallRecorder;
import com.yourcompany.salesagent.ai.infrastructure.AiOrchestrationClient;
import com.yourcompany.salesagent.ai.infrastructure.AiOrchestrationClient.AgentStepPlan;
import com.yourcompany.salesagent.ai.infrastructure.AiOrchestrationClient.StreamChunk;
import com.yourcompany.salesagent.approval.application.ApprovalService;
import com.yourcompany.salesagent.assistant.api.AssistantChatRequest;
import com.yourcompany.salesagent.assistant.api.AssistantChatResponse;
import com.yourcompany.salesagent.assistant.api.AssistantChatResponse.AssistantToolTrace;
import com.yourcompany.salesagent.assistant.api.DesktopRunResumeRequest;
import com.yourcompany.salesagent.assistant.application.AssistantChatService;
import com.yourcompany.salesagent.assistant.application.LocalDesktopRunStore;
import com.yourcompany.salesagent.assistant.infrastructure.AgentDesktopRunRow;
import com.yourcompany.salesagent.assistant.infrastructure.AssistantConversationMapper;
import com.yourcompany.salesagent.auth.security.AuthPrincipal;
import com.yourcompany.salesagent.customer.application.CustomerService;
import com.yourcompany.salesagent.file.application.FileStorageService;
import com.yourcompany.salesagent.followup.application.FollowUpService;
import com.yourcompany.salesagent.interaction.application.InteractionService;
import com.yourcompany.salesagent.knowledge.application.KnowledgeService;

import reactor.core.publisher.Flux;
import tools.jackson.databind.json.JsonMapper;

class AssistantDesktopRunTests {

	final AssistantConversationMapper mapper = mock(AssistantConversationMapper.class);
	final AiModelService settings = mock(AiModelService.class);
	final AiOrchestrationClient model = mock(AiOrchestrationClient.class);
	final PlatformTransactionManager tx = mock(PlatformTransactionManager.class);
	final Clock clock = Clock.fixed(Instant.parse("2026-12-17T02:00:00Z"), ZoneOffset.UTC);
	final UUID conversationId = UUID.randomUUID();
	final AuthPrincipal principal = new AuthPrincipal(
			UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
			"sales@example.test", "陈默", "团队", "SALES", Instant.now().plusSeconds(900));

	AssistantChatService service;
	LocalDesktopRunStore localStore;
	final Map<UUID, AgentDesktopRunRow> storedRuns = new LinkedHashMap<>();

	@BeforeEach
	@SuppressWarnings("unchecked")
	void setup() {
		when(tx.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
		when(mapper.selectOrganizationPlanCode(principal.organizationId())).thenReturn("SVIP");
		when(mapper.selectRecentMessages(eq(principal.organizationId()), eq(conversationId), anyInt())).thenReturn(List.of());
		when(settings.requireAgentRuntimeConfiguration(any(), any()))
				.thenReturn(new AiModelRuntimeConfiguration("QWEN", "qwen-max", "https://example.test", "key"));

		doAnswer(inv -> {
			UUID id = inv.getArgument(0);
			AgentDesktopRunRow row = new AgentDesktopRunRow(
					id,
					inv.getArgument(1),
					inv.getArgument(2),
					inv.getArgument(3),
					inv.getArgument(4),
					inv.getArgument(5),
					inv.getArgument(6),
					inv.getArgument(7),
					inv.getArgument(8),
					inv.getArgument(9),
					inv.getArgument(10),
					"WAITING_CLIENT",
					inv.getArgument(11),
					inv.getArgument(11),
					inv.getArgument(12));
			storedRuns.put(id, row);
			return 1;
		}).when(mapper).insertDesktopRun(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any());

		when(mapper.selectDesktopRun(eq(principal.organizationId()), any())).thenAnswer(inv -> storedRuns.get(inv.getArgument(1)));

		when(mapper.claimDesktopRun(eq(principal.organizationId()), any(), any(), any(), any())).thenAnswer(inv -> {
			UUID id = inv.getArgument(1);
			UUID callId = inv.getArgument(2);
			Instant now = inv.getArgument(3);
			Instant leaseExpiresAt = inv.getArgument(4);
			var existing = storedRuns.get(id);
			if (existing == null || !"WAITING_CLIENT".equals(existing.status())
					|| !callId.equals(existing.pendingCallId()) || !existing.expiresAt().isAfter(now)) {
				return 0;
			}
			storedRuns.put(id, new AgentDesktopRunRow(
					existing.id(), existing.organizationId(), existing.memberId(), existing.userId(),
					existing.conversationId(), existing.storageMode(), existing.requestedModel(), existing.userMessage(),
					existing.snapshot(), existing.pendingCallId(), existing.pendingToolName(),
					"RUNNING", existing.createdAt(), now, leaseExpiresAt));
			return 1;
		});

		doAnswer(inv -> {
			UUID id = inv.getArgument(1);
			var existing = storedRuns.get(id);
			storedRuns.put(id, new AgentDesktopRunRow(
					existing.id(), existing.organizationId(), existing.memberId(), existing.userId(),
					existing.conversationId(), existing.storageMode(), existing.requestedModel(), existing.userMessage(),
					inv.getArgument(2), inv.getArgument(3), inv.getArgument(4),
					"WAITING_CLIENT", existing.createdAt(), inv.getArgument(5), inv.getArgument(6)));
			return 1;
		}).when(mapper).pauseDesktopRun(any(), any(), any(), any(), any(), any(), any());

		doAnswer(inv -> {
			UUID id = inv.getArgument(1);
			var existing = storedRuns.get(id);
			storedRuns.put(id, new AgentDesktopRunRow(
					existing.id(), existing.organizationId(), existing.memberId(), existing.userId(),
					existing.conversationId(), existing.storageMode(), existing.requestedModel(), existing.userMessage(),
					inv.getArgument(3), null, null,
					inv.getArgument(2), existing.createdAt(), inv.getArgument(4), existing.expiresAt()));
			return 1;
		}).when(mapper).finishDesktopRun(any(), any(), any(), any(), any());

		service = new AssistantChatService(
				mapper,
				mock(CustomerService.class),
				mock(InteractionService.class),
				mock(SalesFollowUpAgentService.class),
				mock(ApprovalService.class),
				mock(FollowUpService.class),
				JsonMapper.builder().build(),
				clock,
				settings,
				model,
				mock(ModelCallRecorder.class),
				mock(FileStorageService.class),
				tx,
				mock(KnowledgeService.class));
		localStore = new LocalDesktopRunStore();
		service.setLocalDesktopRunStore(localStore);
	}

	@Test
	@SuppressWarnings("unchecked")
	void pausesOnDesktopClientToolAndResumesToCompletion() {
		when(model.planAgentStep(any(), anyString(), eq("AGENT"), anyMap(), anyList(), anyList(), anyList()))
				.thenAnswer(inv -> {
					List<Map<String, Object>> obs = inv.getArgument(6);
					if (obs.isEmpty()) {
						return new AgentStepPlan(
								"BUSINESS_ACTION",
								"需要填充 Word 报价单并在本机打开",
								"",
								"desktop.docx_fill_template",
								Map.of("sourcePath", "C:\\Sales\\报价模板.docx", "replacements", Map.of("{{client}}", "和成科技")),
								0.95, true, List.of(), null, null, null);
					}
					return new AgentStepPlan(
							"ANSWER",
							"Word 已生成并打开，任务完成",
							"已为您生成报价单并在本机 Word 中打开预览。",
							null, Map.of(), 0.96, false, List.of(), null, null, null);
				});
		when(model.streamAssistantReplyWithUsage(any(), anyString(), anyString(), eq("AGENT"), anyList()))
				.thenReturn(Flux.just(new StreamChunk("已生成并打开报价单。", null, null, "qwen-max")));

		var desktopCtx = new AssistantChatRequest.DesktopControlContext(
				true, "windows", false, List.of("EXCEL.EXE"), List.of("C:\\Sales"));

		var firstEvents = new ArrayList<String>();
		var clientReqRef = new Map[1];
		service.streamChat(
				principal, conversationId, "帮我把模板填好报价单", null,
				"AGENT", null, "CLOUD", null, true, desktopCtx,
				(name, payload) -> {
					firstEvents.add(name);
					if ("client_tool_request".equals(name)) {
						clientReqRef[0] = (Map<String, Object>) payload;
					}
				});

		assertThat(firstEvents).contains("client_tool_request").doesNotContain("done");
		UUID runId = UUID.fromString((String) clientReqRef[0].get("runId"));
		UUID callId = UUID.fromString((String) clientReqRef[0].get("callId"));
		assertThat(clientReqRef[0].get("toolName")).isEqualTo("desktop.docx_fill_template");
		assertThat(clientReqRef[0].get("riskLevel")).isEqualTo("HIGH");
		assertThat(storedRuns.get(runId).status()).isEqualTo("WAITING_CLIENT");

		var resumeEvents = new ArrayList<String>();
		var doneRef = new AssistantChatResponse[1];
		service.resumeDesktopRun(
				principal,
				runId,
				new DesktopRunResumeRequest(
						callId,
						"SUCCEEDED",
						"已生成报价模板并打开本机 Word",
						Map.of("outputPath", "C:\\Sales\\报价模板_AI生成.docx", "openedInLocalApp", true),
						null,
						"STRICT"),
				true,
				(name, payload) -> {
					resumeEvents.add(name);
					if ("done".equals(name)) {
						doneRef[0] = (AssistantChatResponse) payload;
					}
				});

		assertThat(resumeEvents).contains("meta", "delta", "done");
		assertThat(doneRef[0].content()).contains("已生成并打开报价单");
		assertThat(storedRuns.get(runId).status()).isEqualTo("COMPLETED");
		verify(mapper).insertMessage(any(), eq(principal.organizationId()), eq(conversationId),
				eq("ASSISTANT"), anyString(), anyString(), anyString(), anyMap(), any());
	}

	@Test
	@SuppressWarnings("unchecked")
	void abortsRunImmediatelyWithoutReplanningAndRejectsDuplicateCallId() {
		when(model.planAgentStep(any(), anyString(), eq("AGENT"), anyMap(), anyList(), anyList(), anyList()))
				.thenReturn(new AgentStepPlan(
						"BUSINESS_ACTION", "读取 Excel", "", "desktop.get_app_state",
						Map.of("app", "EXCEL.EXE"), 0.9, false, List.of(), null, null, null));

		var desktopCtx = new AssistantChatRequest.DesktopControlContext(
				true, "windows", false, List.of("EXCEL.EXE"), List.of());
		var clientReqRef = new Map[1];
		service.streamChat(
				principal, conversationId, "读取 Excel", null,
				"AGENT", null, "CLOUD", null, true, desktopCtx,
				(name, payload) -> {
					if ("client_tool_request".equals(name)) {
						clientReqRef[0] = (Map<String, Object>) payload;
					}
				});

		UUID runId = UUID.fromString((String) clientReqRef[0].get("runId"));
		UUID callId = UUID.fromString((String) clientReqRef[0].get("callId"));

		var doneRef = new AssistantChatResponse[1];
		service.resumeDesktopRun(
				principal,
				runId,
				new DesktopRunResumeRequest(callId, "ABORTED", "用户按下急停", Map.of(), null, null),
				true,
				(name, payload) -> {
					if ("done".equals(name)) {
						doneRef[0] = (AssistantChatResponse) payload;
					}
				});

		assertThat(doneRef[0].content()).contains("紧急停止");
		assertThat(storedRuns.get(runId).status()).isEqualTo("ABORTED");
		verify(model, times(1)).planAgentStep(any(), anyString(), anyString(), anyMap(), anyList(), anyList(), anyList());

		assertThatThrownBy(() -> service.resumeDesktopRun(
				principal,
				runId,
				new DesktopRunResumeRequest(callId, "SUCCEEDED", "重放", Map.of(), null, null),
				true,
				(n, p) -> {}))
				.isInstanceOf(ResponseStatusException.class)
				.satisfies(ex -> assertThat(((ResponseStatusException) ex).getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
	}

	@Test
	@SuppressWarnings("unchecked")
	void localStorageModeKeepsDesktopRunInMemoryWithoutWritingDatabaseAndCleansUpAfterFinish() {
		when(model.planAgentStep(any(), anyString(), eq("AGENT"), anyMap(), anyList(), anyList(), anyList()))
				.thenAnswer(inv -> {
					List<Map<String, Object>> obs = inv.getArgument(6);
					if (obs.isEmpty()) {
						return new AgentStepPlan(
								"BUSINESS_ACTION",
								"先读取本地报价模板",
								"",
								"desktop.docx_read",
								Map.of("path", "C:\\Sales\\报价模板.docx"),
								0.95, false, List.of(), null, null, null);
					}
					if (obs.size() == 1) {
						return new AgentStepPlan(
								"BUSINESS_ACTION",
								"基于模板生成报价单",
								"",
								"desktop.docx_fill_template",
								Map.of("sourcePath", "C:\\Sales\\报价模板.docx", "replacements", Map.of("{{client}}", "机密客户")),
								0.96, true, List.of(), null, null, null);
					}
					return new AgentStepPlan(
							"ANSWER",
							"完成本地文档生成",
							"已为您在本地生成报价单。",
							null, Map.of(), 0.98, false, List.of(), null, null, null);
				});
		when(model.streamAssistantReplyWithUsage(any(), anyString(), anyString(), eq("AGENT"), anyList()))
				.thenReturn(Flux.just(new StreamChunk("本地模式下已生成报价单。", null, null, "qwen-max")));

		var desktopCtx = new AssistantChatRequest.DesktopControlContext(
				true, "windows", false, List.of("EXCEL.EXE"), List.of("C:\\Sales"));
		var localHistory = List.of(new AssistantChatRequest.LocalHistoryMessage("user", "上轮敏感历史对话"));

		var clientReqRef = new Map[1];
		service.streamChat(
				principal, conversationId, "帮我本地处理机密客户报价", null,
				"AGENT", null, "LOCAL", localHistory, true, desktopCtx,
				(name, payload) -> {
					if ("client_tool_request".equals(name)) {
						clientReqRef[0] = (Map<String, Object>) payload;
					}
				});

		UUID runId = UUID.fromString((String) clientReqRef[0].get("runId"));
		UUID callId1 = UUID.fromString((String) clientReqRef[0].get("callId"));
		assertThat(localStore.size()).isEqualTo(1);
		assertThat(storedRuns).isEmpty();
		verify(mapper, never()).insertDesktopRun(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any());

		var secondReqRef = new Map[1];
		service.resumeDesktopRun(
				principal,
				runId,
				new DesktopRunResumeRequest(callId1, "SUCCEEDED", "已读取模板", Map.of("content", "机密模板内容"), null, "AUTO"),
				true,
				(name, payload) -> {
					if ("client_tool_request".equals(name)) {
						secondReqRef[0] = (Map<String, Object>) payload;
					}
				});
		UUID callId2 = UUID.fromString((String) secondReqRef[0].get("callId"));
		assertThat(localStore.size()).isEqualTo(1);
		verify(mapper, never()).pauseDesktopRun(any(), any(), any(), any(), any(), any(), any());

		var doneRef = new AssistantChatResponse[1];
		service.resumeDesktopRun(
				principal,
				runId,
				new DesktopRunResumeRequest(callId2, "SUCCEEDED", "已生成文档", Map.of("outputPath", "C:\\Sales\\out.docx"), null, "STRICT"),
				true,
				(name, payload) -> {
					if ("done".equals(name)) {
						doneRef[0] = (AssistantChatResponse) payload;
					}
				});

		assertThat(doneRef[0].content()).contains("本地模式下已生成报价单");
		assertThat(localStore.size()).isZero();
		verify(mapper, never()).insertDesktopRun(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any());
		verify(mapper, never()).selectDesktopRun(any(), any());
		verify(mapper, never()).claimDesktopRun(any(), any(), any(), any(), any());
		verify(mapper, never()).pauseDesktopRun(any(), any(), any(), any(), any(), any(), any());
		verify(mapper, never()).finishDesktopRun(any(), any(), any(), any(), any());
		verify(mapper, never()).insertMessage(any(), any(), any(), any(), any(), any(), any(), any(), any());
	}

	@Test
	@SuppressWarnings("unchecked")
	void preservesFullToolTracesAcrossMultipleDesktopPauseResumesWithoutDuplicateSseEvents() {
		when(model.planAgentStep(any(), anyString(), eq("AGENT"), anyMap(), anyList(), anyList(), anyList()))
				.thenAnswer(inv -> {
					List<Map<String, Object>> obs = inv.getArgument(6);
					if (obs.isEmpty()) {
						return new AgentStepPlan(
								"BUSINESS_ACTION",
								"第一步先列出桌面应用",
								"",
								"desktop.list_apps",
								Map.of(),
								0.95, false, List.of(), null, null, null);
					}
					if (obs.size() == 1) {
						return new AgentStepPlan(
								"BUSINESS_ACTION",
								"第二步读取目标 Word 文档",
								"",
								"desktop.docx_read",
								Map.of("path", "C:\\Sales\\报价模板.docx"),
								0.95, false, List.of(), null, null, null);
					}
					return new AgentStepPlan(
							"ANSWER",
							"第三步汇总结果",
							"已完成两次端侧接力。",
							null, Map.of(), 0.98, false, List.of(), null, null, null);
				});
		when(model.streamAssistantReplyWithUsage(any(), anyString(), anyString(), eq("AGENT"), anyList()))
				.thenReturn(Flux.just(new StreamChunk("两次接力均已完成。", null, null, "qwen-max")));

		var desktopCtx = new AssistantChatRequest.DesktopControlContext(
				true, "windows", false, List.of("EXCEL.EXE"), List.of("C:\\Sales"));

		var req1Ref = new Map[1];
		var stream1ToolEvents = new ArrayList<AssistantToolTrace>();
		service.streamChat(
				principal, conversationId, "读取桌面应用和报价模板", null,
				"AGENT", null, "CLOUD", null, true, desktopCtx,
				(name, payload) -> {
					if ("client_tool_request".equals(name)) req1Ref[0] = (Map<String, Object>) payload;
					if ("tool".equals(name)) stream1ToolEvents.add((AssistantToolTrace) payload);
				});

		UUID runId = UUID.fromString((String) req1Ref[0].get("runId"));
		UUID callId1 = UUID.fromString((String) req1Ref[0].get("callId"));
		assertThat(stream1ToolEvents).extracting(AssistantToolTrace::name)
				.contains("assistant.agent.step", "desktop.list_apps");

		var req2Ref = new Map[1];
		var resume1ToolEvents = new ArrayList<AssistantToolTrace>();
		service.resumeDesktopRun(
				principal,
				runId,
				new DesktopRunResumeRequest(callId1, "SUCCEEDED", "找到 EXCEL.EXE", Map.of("appsText", "EXCEL.EXE"), null, "AUTO"),
				true,
				(name, payload) -> {
					if ("client_tool_request".equals(name)) req2Ref[0] = (Map<String, Object>) payload;
					if ("tool".equals(name)) resume1ToolEvents.add((AssistantToolTrace) payload);
				});

		UUID callId2 = UUID.fromString((String) req2Ref[0].get("callId"));
		// Resume 1 不应重复推送第一步的 assistant.agent.step
		assertThat(resume1ToolEvents).extracting(AssistantToolTrace::summary)
				.doesNotContain("第 1 步：第一步先列出桌面应用");
		// 校验 claimDesktopRun 刷新了执行租约时间
		verify(mapper).claimDesktopRun(
				eq(principal.organizationId()),
				eq(runId),
				eq(callId1),
				eq(clock.instant()),
				eq(clock.instant().plus(AssistantChatService.DESKTOP_RUN_LEASE)));

		var doneRef = new AssistantChatResponse[1];
		var resume2ToolEvents = new ArrayList<AssistantToolTrace>();
		service.resumeDesktopRun(
				principal,
				runId,
				new DesktopRunResumeRequest(callId2, "SUCCEEDED", "已读取 3 段内容", Map.of("content", "模板正文"), null, "AUTO"),
				true,
				(name, payload) -> {
					if ("done".equals(name)) doneRef[0] = (AssistantChatResponse) payload;
					if ("tool".equals(name)) resume2ToolEvents.add((AssistantToolTrace) payload);
				});

		// Resume 2 不应重复推送历史 desktop.list_apps 事件
		assertThat(resume2ToolEvents).extracting(AssistantToolTrace::name)
				.doesNotContain("desktop.list_apps");

		// 最终响应与落库消息应保留跨多次暂停恢复后的全部历史 traces
		assertThat(doneRef[0].toolTraces())
				.extracting(AssistantToolTrace::name, AssistantToolTrace::status, AssistantToolTrace::summary)
				.containsExactly(
						tuple("assistant.agent.step", "SUCCEEDED", "第 1 步：第一步先列出桌面应用"),
						tuple("desktop.list_apps", "SUCCEEDED", "找到 EXCEL.EXE"),
						tuple("assistant.agent.step", "SUCCEEDED", "第 2 步：第二步读取目标 Word 文档"),
						tuple("desktop.docx_read", "SUCCEEDED", "已读取 3 段内容"),
						tuple("assistant.agent.step", "SUCCEEDED", "第 3 步：第三步汇总结果"));
	}
}
