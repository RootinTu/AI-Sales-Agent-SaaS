package com.yourcompany.salesagent.assistant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.type.JdbcType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yourcompany.salesagent.agent.application.SalesFollowUpAgentService;
import com.yourcompany.salesagent.ai.application.AiModelRuntimeConfiguration;
import com.yourcompany.salesagent.ai.application.AiModelService;
import com.yourcompany.salesagent.ai.application.ModelCallRecorder;
import com.yourcompany.salesagent.ai.infrastructure.AiOrchestrationClient;
import com.yourcompany.salesagent.approval.application.ApprovalService;
import com.yourcompany.salesagent.assistant.api.AssistantChatRequest;
import com.yourcompany.salesagent.assistant.application.AssistantChatService;
import com.yourcompany.salesagent.assistant.infrastructure.AgentPendingWriteActionRow;
import com.yourcompany.salesagent.assistant.infrastructure.AssistantConversationMapper;
import com.yourcompany.salesagent.assistant.infrastructure.AssistantConversationRow;
import com.yourcompany.salesagent.assistant.infrastructure.AssistantMessageRow;
import com.yourcompany.salesagent.auth.security.AuthPrincipal;
import com.yourcompany.salesagent.commercial.api.CommercialResponses;
import com.yourcompany.salesagent.commercial.application.CatalogService;
import com.yourcompany.salesagent.commercial.application.ContractService;
import com.yourcompany.salesagent.commercial.application.QuoteService;
import com.yourcompany.salesagent.commercial.infrastructure.ProductRow;
import com.yourcompany.salesagent.customer.api.CustomerResponse;
import com.yourcompany.salesagent.customer.application.CustomerService;
import com.yourcompany.salesagent.customer.domain.CustomerSource;
import com.yourcompany.salesagent.customer.domain.CustomerStage;
import com.yourcompany.salesagent.customer.domain.CustomerStatus;
import com.yourcompany.salesagent.file.application.FileStorageService;
import com.yourcompany.salesagent.followup.application.FollowUpService;
import com.yourcompany.salesagent.interaction.application.InteractionService;
import com.yourcompany.salesagent.knowledge.application.KnowledgeService;
import com.yourcompany.salesagent.lead.application.LeadService;
import com.yourcompany.salesagent.mail.application.MailConversationService;
import com.yourcompany.salesagent.opportunity.api.OpportunityResponse;
import com.yourcompany.salesagent.opportunity.application.OpportunityService;
import com.yourcompany.salesagent.opportunity.domain.ForecastCategory;
import com.yourcompany.salesagent.opportunity.domain.OpportunityStage;
import com.yourcompany.salesagent.shared.persistence.UuidTypeHandler;

import tools.jackson.databind.ObjectMapper;

class AssistantAgentToolsAndWriteGateTests {

	private static final Instant NOW = Instant.parse("2026-12-12T08:00:00Z");

	private AssistantConversationMapper mapper;
	private CustomerService customerService;
	private OpportunityService opportunityService;
	private KnowledgeService knowledgeService;
	private CatalogService catalogService;
	private ContractService contractService;
	private LeadService leadService;
	private AiOrchestrationClient modelClient;
	private AiModelService aiModelService;
	private AssistantChatService service;

	@BeforeEach
	void setUp() {
		mapper = mock(AssistantConversationMapper.class);
		customerService = mock(CustomerService.class);
		opportunityService = mock(OpportunityService.class);
		knowledgeService = mock(KnowledgeService.class);
		catalogService = mock(CatalogService.class);
		contractService = mock(ContractService.class);
		leadService = mock(LeadService.class);
		modelClient = mock(AiOrchestrationClient.class);
		aiModelService = mock(AiModelService.class);

		var txManager = mock(PlatformTransactionManager.class);
		when(txManager.getTransaction(any(TransactionDefinition.class))).thenReturn(new SimpleTransactionStatus());

		service = new AssistantChatService(
				mapper,
				customerService,
				mock(InteractionService.class),
				mock(SalesFollowUpAgentService.class),
				mock(ApprovalService.class),
				mock(FollowUpService.class),
				new ObjectMapper(),
				Clock.fixed(NOW, ZoneOffset.UTC),
				aiModelService,
				modelClient,
				mock(ModelCallRecorder.class),
				mock(FileStorageService.class),
				txManager,
				knowledgeService,
				opportunityService,
				mock(QuoteService.class),
				mock(MailConversationService.class));
		setField(service, "catalogService", catalogService);
		setField(service, "contractService", contractService);
		setField(service, "leadService", leadService);

		var runtimeConfig = new AiModelRuntimeConfiguration("QWEN", "qwen3.5-plus", "https://example.test", "sk-test");
		when(aiModelService.resolveAgentRuntimeConfiguration(any(), any(), any()))
				.thenReturn(new AiModelService.ResolvedAgentModel(runtimeConfig, false));
	}

	private static void setField(Object target, String name, Object value) {
		try {
			var field = target.getClass().getDeclaredField(name);
			field.setAccessible(true);
			field.set(target, value);
		}
		catch (ReflectiveOperationException e) {
			throw new RuntimeException(e);
		}
	}

	private AuthPrincipal principal(String role) {
		return new AuthPrincipal(
				UUID.randomUUID(),
				UUID.randomUUID(),
				UUID.randomUUID(),
				UUID.randomUUID(),
				"sales@test.local",
				"张销售",
				"星辰新能源",
				role,
				NOW.plusSeconds(3600));
	}

	@Test
	void parsesAssistantConversationMapperXmlWithPendingWriteActions() throws Exception {
		var configuration = new MybatisConfiguration();
		configuration.getTypeHandlerRegistry().register(UUID.class, JdbcType.OTHER, UuidTypeHandler.class);
		configuration.getTypeHandlerRegistry().register(UUID.class, UuidTypeHandler.class);
		configuration.addMapper(AssistantConversationMapper.class);
		try (var input = getClass().getResourceAsStream("/mapper/assistant/AssistantConversationMapper.xml")) {
			assertThat(input).isNotNull();
			assertThatCode(() -> new XMLMapperBuilder(
					input,
					configuration,
					"mapper/assistant/AssistantConversationMapper.xml",
					configuration.getSqlFragments()).parse())
					.doesNotThrowAnyException();
		}
	}

	@Test
	void agentReadsLiveSystemProductsInsteadOfOnlyKnowledgeBase() {
		var actor = principal("OWNER");
		when(mapper.selectOrganizationPlanCode(actor.organizationId())).thenReturn("SVIP");

		var product = new ProductRow();
		product.setId(UUID.randomUUID());
		product.setSku("INV-HYB-10K");
		product.setName("10kW 三相混合储能逆变器");
		product.setUnit("台");
		product.setListPrice(new BigDecimal("6800.00"));
		product.setTaxRate(new BigDecimal("13.00"));
		product.setActive(true);
		product.setDescription("三相 400V 德标并网");
		var productPage = new Page<ProductRow>(1, 50);
		productPage.setTotal(1);
		productPage.setRecords(List.of(product));
		when(catalogService.products(eq(actor), eq(""), eq(Boolean.TRUE), eq(0), eq(50))).thenReturn(productPage);

		when(modelClient.planAgentStep(any(), anyString(), eq("AGENT"), anyMap(), anyList(), anyList(), anyList()))
				.thenReturn(
						new AiOrchestrationClient.AgentStepPlan(
								"BUSINESS_ACTION", "优先查询系统产品目录", "", "product.list", Map.of(), 0.95, false, List.of(), null, null, null),
						new AiOrchestrationClient.AgentStepPlan(
								"ANSWER", "已读取系统产品目录", "当前系统共有 1 个产品：10kW 三相混合储能逆变器（INV-HYB-10K），标准单价 ¥6800/台。", null, Map.of(), 0.98, false, List.of(), null, null, null));

		var request = new AssistantChatRequest(null, "当前系统有哪些产品？", List.of(), "DESKTOP", "AGENT", null, "LOCAL", List.of());
		var response = service.chat(actor, request, true);

		assertThat(response.content()).contains("10kW 三相混合储能逆变器");
		verify(catalogService).products(eq(actor), eq(""), eq(Boolean.TRUE), eq(0), eq(50));
		verify(knowledgeService, never()).ask(any(), any());
	}

	@Test
	void agentInterceptsWriteToolsIntoPendingReviewAndOnlyExecutesAfterApproval() {
		var actor = principal("SALES");
		when(mapper.selectOrganizationPlanCode(actor.organizationId())).thenReturn("SVIP");

		var customerId = UUID.randomUUID();
		var customer = new CustomerResponse(
				customerId, "云岚科技", null, "新能源", "100-500", CustomerStage.QUALIFIED, CustomerStatus.ACTIVE,
				CustomerSource.CHAT, actor.memberId(), "张销售", 80, null, null, null, null, null, NOW, NOW, 0L);
		var customerPage = new Page<CustomerResponse>(1, 5);
		customerPage.setTotal(1);
		customerPage.setRecords(List.of(customer));
		when(customerService.findCustomers(eq(actor), eq("云岚科技"), any(), any(), eq(0), eq(5))).thenReturn(customerPage);

		when(modelClient.planAgentStep(any(), anyString(), eq("AGENT"), anyMap(), anyList(), anyList(), anyList()))
				.thenReturn(new AiOrchestrationClient.AgentStepPlan(
						"BUSINESS_ACTION",
						"准备为云岚科技创建商机，等待人工弹窗确认",
						"",
						"opportunity.create",
						Map.of("customerName", "云岚科技", "name", "10kW 逆变器采购", "amount", "82000"),
						0.96,
						true,
						List.of(),
						null,
						null,
						null));

		var request = new AssistantChatRequest(null, "帮云岚科技建一个 82000 元的 10kW 逆变器采购商机", List.of(), "DESKTOP", "AGENT", null, "LOCAL", List.of());
		var response = service.chat(actor, request, true);

		// 写入被拦截，绝不直接创建商机！
		verify(opportunityService, never()).create(any(), any());
		var idCaptor = ArgumentCaptor.forClass(UUID.class);
		verify(mapper).insertPendingWriteAction(
				idCaptor.capture(), eq(actor.organizationId()), eq(actor.memberId()), eq(actor.userId()),
				any(), eq("opportunity.create"), anyString(), anyString(), eq("MEDIUM"), anyMap(), anyMap(), eq(NOW), any());
		assertThat(response.data()).containsKey("pendingWriteActions");

		// 模拟用户点击弹窗「确认并写入系统」
		var actionId = idCaptor.getValue();
		var pendingRow = new AgentPendingWriteActionRow(
				actionId, actor.organizationId(), actor.memberId(), actor.userId(), null,
				"opportunity.create", "创建商机：10kW 逆变器采购", "拟创建商机", "MEDIUM",
				Map.of("customerName", "云岚科技", "name", "10kW 逆变器采购", "amount", "82000"),
				Map.of("关联客户", "云岚科技"), "PENDING", null, NOW, null, NOW.plusSeconds(3600));
		var approvedRow = new AgentPendingWriteActionRow(
				actionId, actor.organizationId(), actor.memberId(), actor.userId(), null,
				"opportunity.create", "创建商机：10kW 逆变器采购", "拟创建商机", "MEDIUM",
				pendingRow.arguments(), pendingRow.preview(), "APPROVED", "已为客户「云岚科技」创建商机「10kW 逆变器采购」（金额 82000）",
				NOW, NOW, NOW.plusSeconds(3600));
		when(mapper.selectPendingWriteAction(actor.organizationId(), actionId)).thenReturn(pendingRow, approvedRow);
		when(mapper.decidePendingWriteAction(eq(actor.organizationId()), eq(actionId), eq("APPROVED"), anyString(), eq(NOW))).thenReturn(1);
		when(opportunityService.create(eq(actor), any())).thenReturn(
				new OpportunityResponse(UUID.randomUUID(), customerId, "云岚科技", "10kW 逆变器采购", actor.memberId(), "张销售",
						OpportunityStage.QUALIFIED, "OPEN", new BigDecimal("82000"), 20, null, ForecastCategory.PIPELINE, null, null, NOW, NOW, 0L));

		var approved = service.approvePendingWriteAction(actor, actionId);
		assertThat(approved.status()).isEqualTo("APPROVED");
		verify(opportunityService).create(eq(actor), any());
	}

	@Test
	void viewerRoleOnlyReceivesReadOnlyToolsAndCannotApproveWriteActions() {
		var viewer = principal("VIEWER");
		when(mapper.selectOrganizationPlanCode(viewer.organizationId())).thenReturn("SVIP");

		@SuppressWarnings("unchecked")
		ArgumentCaptor<List<Map<String, Object>>> toolsCaptor = ArgumentCaptor.forClass(List.class);
		when(modelClient.planAgentStep(any(), anyString(), eq("AGENT"), anyMap(), toolsCaptor.capture(), anyList(), anyList()))
				.thenReturn(new AiOrchestrationClient.AgentStepPlan(
						"ANSWER", "只读回复", "仅支持只读查询。", null, Map.of(), 0.9, false, List.of(), null, null, null));

		var request = new AssistantChatRequest(null, "看看系统里的客户", List.of(), "DESKTOP", "AGENT", null, "LOCAL", List.of());
		service.chat(viewer, request, true);

		var toolNames = toolsCaptor.getValue().stream().map(t -> String.valueOf(t.get("name"))).toList();
		assertThat(toolNames).contains("product.list", "price_book.list", "customer.search", "lead.list", "contract.list", "receivable.list", "commercial.metrics");
		assertThat(toolNames).doesNotContain("customer.create", "opportunity.create", "follow_up.create", "email.draft.intelligent");

		assertThatThrownBy(() -> service.approvePendingWriteAction(viewer, UUID.randomUUID()))
				.isInstanceOf(AccessDeniedException.class);
	}

	@Test
	void batchCreateProductsProposesPendingTableAndOnlySavesAfterApproval() {
		var manager = principal("OWNER");
		when(mapper.selectOrganizationPlanCode(manager.organizationId())).thenReturn("SVIP");
		when(catalogService.catalogSettings(manager)).thenReturn(new CommercialResponses.CatalogSettings(
				new CommercialResponses.ProductCodeRuleView(true, "CXY", "YYYYMMDD", "-", 8, 6L, true, "CXY-20261212-00000006", NOW),
				List.of()));

		var items = List.of(
				Map.<String, Object>of("name", "AI 模型 Token 流量加油包", "unit", "套", "listPrice", "1800", "taxRate", "6", "description", "1000万 Tokens"),
				Map.<String, Object>of("name", "企业知识库高级容量包", "unit", "年", "listPrice", "3600", "taxRate", "6", "description", "+10GB"));

		when(modelClient.planAgentStep(any(), anyString(), eq("AGENT"), anyMap(), anyList(), anyList(), anyList()))
				.thenReturn(new AiOrchestrationClient.AgentStepPlan(
						"BUSINESS_ACTION", "批量提交 2 项新产品待人工审核", "", "product.batch_create",
						Map.of("items", items), 0.96, true, List.of(), null, null, null));

		var request = new AssistantChatRequest(null, "帮我新增这两个产品", List.of(), "DESKTOP", "AGENT", null, "LOCAL", List.of());
		var response = service.chat(manager, request, true);

		verify(catalogService, never()).saveProduct(any(), any(), any());
		var idCaptor = ArgumentCaptor.forClass(UUID.class);
		@SuppressWarnings("unchecked")
		ArgumentCaptor<Map<String, Object>> argsCaptor = ArgumentCaptor.forClass(Map.class);
		@SuppressWarnings("unchecked")
		ArgumentCaptor<Map<String, Object>> previewCaptor = ArgumentCaptor.forClass(Map.class);
		verify(mapper).insertPendingWriteAction(
				idCaptor.capture(), eq(manager.organizationId()), eq(manager.memberId()), eq(manager.userId()),
				any(), eq("product.batch_create"), eq("批量新增产品（共 2 项）"), anyString(), eq("HIGH"),
				argsCaptor.capture(), previewCaptor.capture(), eq(NOW), any());
		assertThat(previewCaptor.getValue()).containsKey("明细清单");
		assertThat(response.data()).containsKey("pendingWriteActions");

		var actionId = idCaptor.getValue();
		var pendingRow = new AgentPendingWriteActionRow(
				actionId, manager.organizationId(), manager.memberId(), manager.userId(), null,
				"product.batch_create", "批量新增产品（共 2 项）", "拟写入 2 项", "HIGH",
				argsCaptor.getValue(), previewCaptor.getValue(), "PENDING", null, NOW, null, NOW.plusSeconds(3600));
		var approvedRow = new AgentPendingWriteActionRow(
				actionId, manager.organizationId(), manager.memberId(), manager.userId(), null,
				"product.batch_create", "批量新增产品（共 2 项）", "拟写入 2 项", "HIGH",
				argsCaptor.getValue(), previewCaptor.getValue(), "APPROVED", "已成功写入 2 项产品", NOW, NOW, NOW.plusSeconds(3600));
		when(mapper.selectPendingWriteAction(manager.organizationId(), actionId)).thenReturn(pendingRow, approvedRow);
		when(mapper.decidePendingWriteAction(eq(manager.organizationId()), eq(actionId), eq("APPROVED"), anyString(), eq(NOW))).thenReturn(1);
		when(catalogService.saveProduct(eq(manager), eq(null), any())).thenAnswer(inv -> {
			var input = inv.getArgument(2, com.yourcompany.salesagent.commercial.api.CatalogRequests.Product.class);
			var row = new ProductRow();
			row.setId(UUID.randomUUID());
			row.setSku("CXY-20261212-00000006");
			row.setName(input.name());
			return row;
		});

		var approved = service.approvePendingWriteAction(manager, actionId);
		assertThat(approved.status()).isEqualTo("APPROVED");
		verify(catalogService, org.mockito.Mockito.times(2)).saveProduct(eq(manager), eq(null), any());
	}

	@Test
	void salesRoleReceivesStandardWriteToolsButNotManagerCatalogWriteTools() {
		var sales = principal("SALES");
		when(mapper.selectOrganizationPlanCode(sales.organizationId())).thenReturn("SVIP");

		@SuppressWarnings("unchecked")
		ArgumentCaptor<List<Map<String, Object>>> toolsCaptor = ArgumentCaptor.forClass(List.class);
		when(modelClient.planAgentStep(any(), anyString(), eq("AGENT"), anyMap(), toolsCaptor.capture(), anyList(), anyList()))
				.thenReturn(new AiOrchestrationClient.AgentStepPlan(
						"ANSWER", "完成", "已查看。", null, Map.of(), 0.9, false, List.of(), null, null, null));

		service.chat(sales, new AssistantChatRequest(null, "查一下产品", List.of(), "DESKTOP", "AGENT", null, "LOCAL", List.of()), true);

		var toolNames = toolsCaptor.getValue().stream().map(t -> String.valueOf(t.get("name"))).toList();
		assertThat(toolNames).contains("product.list", "catalog_settings.get", "lead.create", "lead.convert", "customer.update", "opportunity.update_stage", "quote.create", "follow_up.complete");
		assertThat(toolNames).doesNotContain("product.batch_create", "product.update", "price_book.create");
	}

	@Test
	void findMessagesHydratesLatestPendingWriteActionStatusFromDatabase() {
		var actor = principal("OWNER");
		when(mapper.selectOrganizationPlanCode(actor.organizationId())).thenReturn("SVIP");

		var conversationId = UUID.randomUUID();
		var approvedId = UUID.randomUUID();
		var expiredId = UUID.randomUUID();

		when(mapper.selectConversation(actor.organizationId(), conversationId)).thenReturn(new AssistantConversationRow(
				conversationId, actor.organizationId(), actor.userId(), actor.memberId(),
				"产品目录批量写入", "WEB", "AGENT", "OPEN", NOW, null, NOW, NOW, 1));

		var msgData = Map.<String, Object>of(
				"assistantMode", "AGENT",
				"pendingWriteActions", List.of(
						Map.of("id", approvedId.toString(), "title", "批量新增产品（共 5 项）", "status", "PENDING"),
						Map.of("id", expiredId.toString(), "title", "创建商机", "status", "PENDING")));
		var msgRow = new AssistantMessageRow(
				UUID.randomUUID(), actor.organizationId(), conversationId, "ASSISTANT",
				"已为您准备好写入操作", "摘要", "[]", msgData, NOW);
		var msgPage = new Page<AssistantMessageRow>(1, 50);
		msgPage.setTotal(1);
		msgPage.setRecords(List.of(msgRow));
		when(mapper.selectMessages(any(), eq(actor.organizationId()), eq(conversationId))).thenReturn(msgPage);

		when(mapper.selectPendingWriteActionsByIds(eq(actor.organizationId()), anyList())).thenReturn(List.of(
				new AgentPendingWriteActionRow(
						approvedId, actor.organizationId(), actor.memberId(), actor.userId(), conversationId,
						"product.batch_create", "批量新增产品（共 5 项）", "拟写入 5 项", "HIGH",
						Map.of(), Map.of(), "APPROVED", "已批量新增 5 项产品", NOW.minusSeconds(120), NOW.minusSeconds(60), NOW.plusSeconds(3600)),
				new AgentPendingWriteActionRow(
						expiredId, actor.organizationId(), actor.memberId(), actor.userId(), conversationId,
						"opportunity.create", "创建商机", "拟创建商机", "MEDIUM",
						Map.of(), Map.of(), "PENDING", null, NOW.minusSeconds(90000), null, NOW.minusSeconds(10))));

		var result = service.findMessages(actor, conversationId, 0, 50);
		assertThat(result.getRecords()).hasSize(1);
		@SuppressWarnings("unchecked")
		var hydratedActions = (List<Map<String, Object>>) result.getRecords().get(0).data().get("pendingWriteActions");
		assertThat(hydratedActions).hasSize(2);
		assertThat(hydratedActions.get(0).get("status")).isEqualTo("APPROVED");
		assertThat(hydratedActions.get(0).get("resultSummary")).isEqualTo("已批量新增 5 项产品");
		assertThat(hydratedActions.get(1).get("status")).isEqualTo("FAILED");
		assertThat(String.valueOf(hydratedActions.get(1).get("resultSummary"))).contains("已过期");
	}
}
