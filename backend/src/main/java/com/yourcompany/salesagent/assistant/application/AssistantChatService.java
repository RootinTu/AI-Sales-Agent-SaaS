package com.yourcompany.salesagent.assistant.application;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.concurrent.atomic.AtomicReference;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;
import org.springframework.web.server.ResponseStatusException;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yourcompany.salesagent.agent.api.AgentRunCreateRequest;
import com.yourcompany.salesagent.ai.application.AiModelService;
import com.yourcompany.salesagent.ai.application.AiModelNotConfiguredException;
import com.yourcompany.salesagent.ai.application.ModelCallRecordRequest;
import com.yourcompany.salesagent.ai.application.ModelCallRecorder;
import com.yourcompany.salesagent.ai.application.ModelUsage;
import com.yourcompany.salesagent.ai.infrastructure.AiOrchestrationClient;
import com.yourcompany.salesagent.ai.infrastructure.AiOrchestrationClient.AgentStepPlan;
import com.yourcompany.salesagent.ai.infrastructure.AiOrchestrationClient.AssistantPlan;
import com.yourcompany.salesagent.ai.infrastructure.PythonAiClient.PythonAiException;
import com.yourcompany.salesagent.agent.api.AgentRunResponse;
import com.yourcompany.salesagent.agent.application.SalesFollowUpAgentService;
import com.yourcompany.salesagent.approval.api.ApprovalDecisionRequest;
import com.yourcompany.salesagent.approval.application.ApprovalService;
import com.yourcompany.salesagent.assistant.api.AgentPendingWriteActionResponse;
import com.yourcompany.salesagent.assistant.api.AssistantCapabilitiesResponse;
import com.yourcompany.salesagent.assistant.api.AssistantChatRequest;
import com.yourcompany.salesagent.assistant.api.AssistantChatResponse;
import com.yourcompany.salesagent.assistant.api.AssistantChatResponse.AssistantToolTrace;
import com.yourcompany.salesagent.assistant.api.AssistantConversationResponse;
import com.yourcompany.salesagent.assistant.api.AssistantMessageResponse;
import com.yourcompany.salesagent.assistant.api.DesktopRunResumeRequest;
import com.yourcompany.salesagent.assistant.infrastructure.AgentDesktopRunRow;
import com.yourcompany.salesagent.assistant.infrastructure.AgentPendingWriteActionRow;
import com.yourcompany.salesagent.assistant.infrastructure.AssistantConversationMapper;
import com.yourcompany.salesagent.assistant.infrastructure.AssistantConversationRow;
import com.yourcompany.salesagent.assistant.infrastructure.AssistantMessageRow;
import com.yourcompany.salesagent.auth.security.AuthPrincipal;
import com.yourcompany.salesagent.commercial.api.CatalogRequests;
import com.yourcompany.salesagent.commercial.api.QuoteRequests;
import com.yourcompany.salesagent.commercial.application.CatalogService;
import com.yourcompany.salesagent.commercial.application.ContractService;
import com.yourcompany.salesagent.commercial.application.QuoteService;
import com.yourcompany.salesagent.commercial.infrastructure.ProductRow;
import com.yourcompany.salesagent.lead.api.LeadAssignRequest;
import com.yourcompany.salesagent.lead.api.LeadConvertRequest;
import com.yourcompany.salesagent.lead.api.LeadResponse;
import com.yourcompany.salesagent.lead.api.LeadUpsertRequest;
import com.yourcompany.salesagent.lead.application.LeadService;
import com.yourcompany.salesagent.lead.domain.LeadStatus;
import com.yourcompany.salesagent.opportunity.api.OpportunityResponse;
import com.yourcompany.salesagent.opportunity.api.OpportunityStageRequest;
import com.yourcompany.salesagent.opportunity.domain.OpportunityStage;
import com.yourcompany.salesagent.platform.application.PlatformAccessService;
import com.yourcompany.salesagent.customer.api.CustomerResponse;
import com.yourcompany.salesagent.customer.api.CustomerUpsertRequest;
import com.yourcompany.salesagent.customer.application.CustomerService;
import com.yourcompany.salesagent.customer.domain.CustomerSource;
import com.yourcompany.salesagent.customer.domain.CustomerStage;
import com.yourcompany.salesagent.customer.domain.CustomerStatus;
import com.yourcompany.salesagent.file.application.FileStorageException;
import com.yourcompany.salesagent.file.application.FileStorageService;
import com.yourcompany.salesagent.followup.api.FollowUpUpsertRequest;
import com.yourcompany.salesagent.followup.application.FollowUpService;
import com.yourcompany.salesagent.interaction.api.ChatImportRequest;
import com.yourcompany.salesagent.interaction.application.InteractionService;
import com.yourcompany.salesagent.interaction.domain.ChatPlatform;
import com.yourcompany.salesagent.knowledge.application.KnowledgeService;
import com.yourcompany.salesagent.knowledge.api.KnowledgeAnswerResponse;
import com.yourcompany.salesagent.knowledge.api.KnowledgeQueryRequest;
import com.yourcompany.salesagent.mail.application.MailConversationService;
import com.yourcompany.salesagent.opportunity.api.OpportunityUpsertRequest;
import com.yourcompany.salesagent.opportunity.application.OpportunityService;
import com.yourcompany.salesagent.opportunity.domain.ForecastCategory;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

@Service
public class AssistantChatService {

	private static final Logger LOGGER = LoggerFactory.getLogger(AssistantChatService.class);
	private static final int MAX_AGENT_STEPS = 5;
	private static final int MAX_DESKTOP_AGENT_STEPS = 20;
	private static final Duration DESKTOP_RUN_TTL = Duration.ofMinutes(15);
	public static final Duration DESKTOP_RUN_LEASE = Duration.ofMinutes(12);
	private static final int HISTORY_LIMIT = 12;
	private static final Duration MCP_CONVERSATION_TTL = Duration.ofDays(7);
	private static final TypeReference<List<AssistantToolTrace>> TOOL_TRACE_LIST_TYPE = new TypeReference<>() {
	};
	private static final List<Map<String, Object>> ASSISTANT_TOOLS = List.of(
			assistantTool("customer.create", "新增客户和主要联系人。参数键：name、industry、employeeRange、website、contactName、contactEmail、contactPhone", "LOW", List.of("name")),
			assistantTool("interaction.chat_import", "给客户保存聊天记录（仅记录工作流，不触发自主 Agent）。参数键：customerName、chatContent、createCustomer", "LOW", List.of("customerName", "chatContent")),
			assistantTool("email.send.prepare", "校验附件并创建待审批的客户邮件。参数键：customerName、documentType", "HIGH", List.of("customerName", "documentType")),
			assistantTool("approval.list", "查看当前组织的待审批建议", "LOW", List.of()),
			assistantTool("approval.approve", "批准指定审批并执行已批准动作。参数键：approvalId", "HIGH", List.of("approvalId")),
			assistantTool("follow_up.list", "查看跟进任务", "LOW", List.of()),
			assistantTool("knowledge.query", "查询企业知识库，回答产品、定价、销售方法和流程制度问题，并引用资料。参数键：question", "LOW", List.of("question")));

	private static final Duration WRITE_ACTION_TTL = Duration.ofHours(24);
	private static final List<Map<String, Object>> AGENT_READ_TOOLS = List.of(
			assistantTool("product.list", "查询当前系统「产品目录」中的真实产品列表（SKU、产品名称、计价单位、未税标准单价、税率、状态、说明）。询问有哪些产品或查单价/查重时优先使用。参数键：keyword（可选）、activeOnly（可选布尔值，默认 true）", "LOW", List.of()),
			assistantTool("catalog_settings.get", "查询当前团队「产品编码规则」（是否开启自动编码、前缀/格式、下一编码预览、是否允许手动覆盖）与「已启用计量单位列表」。新建产品前如需核对规则或合法单位时调用。参数键：无", "LOW", List.of()),
			assistantTool("price_book.list", "查询当前系统「价格表」列表（名称、生效/结束日期、状态）及可选协议价明细。参数键：includeEntries（可选布尔值，默认 false）", "LOW", List.of()),
			assistantTool("customer.search", "查询当前系统客户列表（可省略 keyword 查最新全部客户，或按名称/行业关键词搜索），获取客户名称、行业、阶段和联系人。参数键：keyword（可选）", "LOW", List.of()),
			assistantTool("customer.detail", "查询指定客户全景档案（基本信息、联系人、阶段评分、商机与近期沟通）。参数键：customerName", "LOW", List.of("customerName")),
			assistantTool("lead.list", "查询当前系统「销售线索」列表及汇总指标（公司、联系人、状态、来源、评分、下一步）。参数键：keyword（可选）、status（可选：NEW|CONTACTED|NURTURING|QUALIFIED|DISQUALIFIED）", "LOW", List.of()),
			assistantTool("interaction.list", "读取指定客户最近 10 条聊天、电话、会议或邮件互动记录。参数键：customerName", "LOW", List.of("customerName")),
			assistantTool("opportunity.list", "查询当前系统商机列表（阶段、金额、概率、预计成交日期、下一步）。参数键：customerName（可省略以查全部）", "LOW", List.of()),
			assistantTool("quote.list", "查询当前系统报价单列表（编号、客户、标题、状态、含税总额、有效期）。参数键：customerName（可省略以查全部）", "LOW", List.of()),
			assistantTool("contract.list", "查询当前系统合同列表（合同号、客户、总额、已回款、状态、起止日期）。参数键：keyword（可选）、status（可选：DRAFT|SIGNED|COMPLETED|CANCELLED）", "LOW", List.of()),
			assistantTool("receivable.list", "查询当前系统应收回款计划（合同、客户、期次、金额、已回款、到期日、状态）。参数键：overdueOnly（可选布尔值，默认 false）", "LOW", List.of()),
			assistantTool("commercial.metrics", "查询当前团队商业汇总指标（草稿报价数、待客户确认数、已签约总额、应收总额、逾期金额）。参数键：无", "LOW", List.of()),
			assistantTool("mail.list", "查询往来邮件记录与未处理来信。参数键：customerName（可省略）", "LOW", List.of()),
			assistantTool("follow_up.list", "查看开放中的客户跟进任务", "LOW", List.of()),
			assistantTool("approval.list", "查看当前组织的待审批建议", "LOW", List.of()),
			assistantTool("knowledge.query", "查询企业知识库静态文档（产品技术手册、阶梯折扣政策、销售方法论、审批制度）。仅查文档资料或作为系统实时数据的补充时使用。参数键：question", "LOW", List.of("question")));

	private static final List<Map<String, Object>> AGENT_MANAGER_WRITE_TOOLS = List.of(
			assistantTool("product.batch_create", "【写入操作·经理权限·需弹窗人工审核】提议新增或批量新增产品（1~30 项，若团队启用自动编码则 sku 可留空自动发号）。参数键：items（对象数组，每项含 name、unit、listPrice，可选 sku、taxRate[默认6]、active[默认true]、description）", "HIGH", List.of("items")),
			assistantTool("product.update", "【写入操作·经理权限·需弹窗人工审核】提议修改已有产品（单价、税率、单位、启停状态、名称或说明）。参数键：skuOrName（必填，现有产品SKU或名称），可选 name、unit、listPrice、taxRate、active、description", "HIGH", List.of("skuOrName")),
			assistantTool("price_book.create", "【写入操作·经理权限·需弹窗人工审核】提议新建价格表并配置产品协议价。参数键：name、validFrom（YYYY-MM-DD）、validUntil（YYYY-MM-DD）、entries（对象数组，每项含 skuOrName、unitPrice），可选 active（默认true）", "HIGH", List.of("name", "validFrom", "validUntil", "entries")));

	private static final List<Map<String, Object>> AGENT_WRITE_TOOLS = List.of(
			assistantTool("lead.create", "【写入操作·需用户弹窗人工审核】提议新建销售线索。参数键：company、contactName，可选 industry、contactEmail、contactPhone、contactTitle、source（CHAT|WEB|EMAIL|IMPORT|MANUAL）、nextAction", "HIGH", List.of("company", "contactName")),
			assistantTool("lead.convert", "【写入操作·需用户弹窗人工审核】提议将指定销售线索转化为客户与商机。参数键：company（线索公司名）、opportunityName、amount，可选 expectedCloseDate（YYYY-MM-DD）", "HIGH", List.of("company", "opportunityName", "amount")),
			assistantTool("customer.create", "【写入操作·需用户弹窗人工审核】提议新增客户和主要联系人。参数键：name、industry、employeeRange、website、contactName、contactEmail、contactPhone", "HIGH", List.of("name")),
			assistantTool("customer.update", "【写入操作·需用户弹窗人工审核】提议更新已有客户档案或阶段。参数键：customerName（必填），可选 industry、employeeRange、website、stage（LEAD|QUALIFIED|PROPOSAL|NEGOTIATION|WON|LOST）、nextAction、contactName、contactEmail、contactPhone", "HIGH", List.of("customerName")),
			assistantTool("opportunity.create", "【写入操作·需用户弹窗人工审核】提议为已有客户创建新商机。参数键：customerName、name、amount、expectedCloseDate（YYYY-MM-DD 可选）、nextStep（可选）", "HIGH", List.of("customerName", "name", "amount")),
			assistantTool("opportunity.update_stage", "【写入操作·需用户弹窗人工审核】提议推进或变更进行中商机的销售阶段。参数键：opportunityName（或 customerName）、stage（QUALIFIED|DISCOVERY|DEMO|PROPOSAL|NEGOTIATION|WON|LOST），可选 reason（输单必填）", "HIGH", List.of("stage")),
			assistantTool("quote.create", "【写入操作·需用户弹窗人工审核】提议为进行中的商机创建正式报价单草稿（系统精确算税）。参数键：title、lines（对象数组，每项含 skuOrName、quantity、可选 discountPercent），以及 opportunityName 或 customerName；可选 priceBookName、validUntil（YYYY-MM-DD）、terms", "HIGH", List.of("title", "lines")),
			assistantTool("follow_up.create", "【写入操作·需用户弹窗人工审核】提议为客户创建跟进任务。参数键：customerName、title、reason（可选）、actionType（CALL|EMAIL|MEETING|OTHER，可选）、dueDays（整数天，可选）", "HIGH", List.of("customerName", "title")),
			assistantTool("follow_up.complete", "【写入操作·需用户弹窗人工审核】提议将指定开放跟进任务标记为已完成。参数键：followUpId（可选）或 customerName + title", "HIGH", List.of()),
			assistantTool("interaction.chat_import", "【写入操作·需用户弹窗人工审核】提议给客户导入聊天记录并运行跟进 Agent。参数键：customerName、chatContent、createCustomer", "HIGH", List.of("customerName", "chatContent")),
			assistantTool("agent.sales_follow_up.run", "【写入操作·需用户弹窗人工审核】提议对客户运行批量跟进分析 Agent。参数键：customerName（可省略）", "HIGH", List.of()),
			assistantTool("email.draft.intelligent", "【高风险外发·生成审批单】结合已查阅的客户痛点、商机报价和知识库政策，起草个性化高转化待审批邮件（支持附带本次上传附件，等待人工批准后发送）。参数键：customerName、subject、body、reason（可选）", "HIGH", List.of("customerName", "subject", "body")),
			assistantTool("email.send.prepare", "【高风险外发·生成审批单】仅在用户要求直接发送附件方案/合同模板邮件时使用。参数键：customerName、documentType", "HIGH", List.of("customerName", "documentType")),
			assistantTool("approval.approve", "【高风险审批】批准指定审批并执行已批准动作。参数键：approvalId", "HIGH", List.of("approvalId")));

	private static final List<Map<String, Object>> AGENT_WRITER_ALL_TOOLS = combineTools(AGENT_READ_TOOLS, AGENT_WRITE_TOOLS);
	private static final List<Map<String, Object>> AGENT_MANAGER_ALL_TOOLS = combineTools(
			combineTools(AGENT_READ_TOOLS, AGENT_MANAGER_WRITE_TOOLS), AGENT_WRITE_TOOLS);
	private static final List<Map<String, Object>> AGENT_DESKTOP_TOOLS = List.of(
			clientTool("desktop.list_apps", "【端侧本机·只读】列出白名单内正在运行的本机桌面应用标识与窗口标题。参数键：无", "LOW", List.of()),
			clientTool("desktop.get_app_state", "【端侧本机·只读】读取本机指定应用窗口的界面控件树与 element_index（支持浏览器、Excel 等）。参数键：app（必填）", "LOW", List.of("app")),
			clientTool("desktop.click", "【端侧本机·需确认】点击指定应用控件或坐标。参数键：app（必填），element_index 或 x/y", "HIGH", List.of("app")),
			clientTool("desktop.secondary_click", "【端侧本机·需确认】触发控件的次级无障碍动作。参数键：app、element_index、action", "HIGH", List.of("app", "element_index", "action")),
			clientTool("desktop.type_text", "【端侧本机·需确认】向当前焦点文本框输入文本。参数键：app、text", "HIGH", List.of("app", "text")),
			clientTool("desktop.set_value", "【端侧本机·需确认】向网页输入框或 Excel 单元格直接写入中英文值（最稳定，优先使用）。参数键：app、element_index、value", "HIGH", List.of("app", "element_index", "value")),
			clientTool("desktop.press_key", "【端侧本机·需确认】发送按键或组合键（高危系统热键会被本地拦截）。参数键：app、key", "HIGH", List.of("app", "key")),
			clientTool("desktop.scroll", "【端侧本机·需确认】滚动指定应用区域。参数键：app、element_index、direction（up|down|left|right）、pages（可选）", "HIGH", List.of("app", "element_index", "direction")),
			clientTool("desktop.drag", "【端侧本机·需确认】拖拽窗口内坐标。参数键：app、from_x、from_y、to_x、to_y", "HIGH", List.of("app", "from_x", "from_y", "to_x", "to_y")),
			clientTool("desktop.docx_read", "【端侧本机·只读】直接读取授权目录内 Word 文档（.docx）的正文段落与 Markdown 表格。参数键：path（必填绝对路径）", "LOW", List.of("path")),
			clientTool("desktop.docx_fill_template", "【端侧本机·需确认】保留原模板排版样式，填充 Word（.docx）占位符与表格行，另存新文件并默认自动在本机 Word 打开预览。参数键：sourcePath、replacements（键值对象），可选 outputPath、appendTableRows、openAfterSave（默认 true）", "HIGH", List.of("sourcePath", "replacements")),
			clientTool("desktop.docx_edit", "【端侧本机·需确认】按原文替换或追加新段落修改 Word（.docx），另存新文件并默认自动在本机 Word 打开预览。参数键：sourcePath，可选 replacements、appendParagraphs、outputPath、openAfterSave（默认 true）", "HIGH", List.of("sourcePath")),
			clientTool("desktop.open_file", "【端侧本机·只读】在本机默认桌面应用（Word/Excel/浏览器）中打开授权目录文件。参数键：path", "LOW", List.of("path")));

	private final AssistantConversationMapper conversationMapper;
	private final CustomerService customerService;
	private final InteractionService interactionService;
	private final SalesFollowUpAgentService agentService;
	private final ApprovalService approvalService;
	private final FollowUpService followUpService;
	private final ObjectMapper objectMapper;
	private final Clock clock;
	private final AiModelService aiModelService;
	private final AiOrchestrationClient modelClient;
	private final ModelCallRecorder modelCallRecorder;
	private final FileStorageService fileStorageService;
	private final TransactionTemplate transactions;
	private final KnowledgeService knowledgeService;
	private final OpportunityService opportunityService;
	private final QuoteService quoteService;
	private final MailConversationService mailConversationService;
	private PlatformAccessService platformAccessService;
	private CatalogService catalogService;
	private ContractService contractService;
	private LeadService leadService;
	private LocalDesktopRunStore localDesktopRuns = new LocalDesktopRunStore();

	@Autowired(required = false)
	void setPlatformAccessService(PlatformAccessService platformAccessService) {
		this.platformAccessService = platformAccessService;
	}

	@Autowired(required = false)
	void setCatalogService(CatalogService catalogService) {
		this.catalogService = catalogService;
	}

	@Autowired(required = false)
	void setContractService(ContractService contractService) {
		this.contractService = contractService;
	}

	@Autowired(required = false)
	void setLeadService(LeadService leadService) {
		this.leadService = leadService;
	}

	@Autowired(required = false)
	public void setLocalDesktopRunStore(LocalDesktopRunStore localDesktopRunStore) {
		if (localDesktopRunStore != null) {
			this.localDesktopRuns = localDesktopRunStore;
		}
	}

	public AssistantChatService(
			AssistantConversationMapper conversationMapper,
			CustomerService customerService,
			InteractionService interactionService,
			SalesFollowUpAgentService agentService,
			ApprovalService approvalService,
			FollowUpService followUpService,
			ObjectMapper objectMapper,
			Clock clock,
			AiModelService aiModelService,
			AiOrchestrationClient modelClient,
			ModelCallRecorder modelCallRecorder,
			FileStorageService fileStorageService,
			PlatformTransactionManager transactionManager,
			KnowledgeService knowledgeService) {
		this(
				conversationMapper,
				customerService,
				interactionService,
				agentService,
				approvalService,
				followUpService,
				objectMapper,
				clock,
				aiModelService,
				modelClient,
				modelCallRecorder,
				fileStorageService,
				transactionManager,
				knowledgeService,
				null,
				null,
				null);
	}

	@Autowired
	public AssistantChatService(
			AssistantConversationMapper conversationMapper,
			CustomerService customerService,
			InteractionService interactionService,
			SalesFollowUpAgentService agentService,
			ApprovalService approvalService,
			FollowUpService followUpService,
			ObjectMapper objectMapper,
			Clock clock,
			AiModelService aiModelService,
			AiOrchestrationClient modelClient,
			ModelCallRecorder modelCallRecorder,
			FileStorageService fileStorageService,
			PlatformTransactionManager transactionManager,
			KnowledgeService knowledgeService,
			OpportunityService opportunityService,
			QuoteService quoteService,
			MailConversationService mailConversationService) {
		this.conversationMapper = conversationMapper;
		this.customerService = customerService;
		this.interactionService = interactionService;
		this.agentService = agentService;
		this.approvalService = approvalService;
		this.followUpService = followUpService;
		this.objectMapper = objectMapper;
		this.clock = clock;
		this.aiModelService = aiModelService;
		this.modelClient = modelClient;
		this.modelCallRecorder = modelCallRecorder;
		this.fileStorageService = fileStorageService;
		this.transactions = new TransactionTemplate(transactionManager);
		this.knowledgeService = knowledgeService;
		this.opportunityService = opportunityService;
		this.quoteService = quoteService;
		this.mailConversationService = mailConversationService;
	}

	@Transactional(readOnly = true)
	public AssistantCapabilitiesResponse capabilities(AuthPrincipal principal, boolean desktopClient) {
		var rawPlan = conversationMapper.selectOrganizationPlanCode(principal.organizationId());
		var planCode = StringUtils.hasText(rawPlan) ? rawPlan.strip().toUpperCase(java.util.Locale.ROOT) : "STARTER";
		var entitlements = platformAccessService != null
				? platformAccessService.resolvePlanEntitlements(planCode)
				: PlatformAccessService.defaultEntitlements(planCode);
		var agentAvailable = entitlements.agentModeEnabled();
		var customerServiceAvailable = entitlements.customerServiceEnabled();
		var svip = agentAvailable || customerServiceAvailable || "SVIP".equals(planCode);
		var desktopAvailable = desktopClient && agentAvailable;
		return new AssistantCapabilitiesResponse(
				planCode,
				svip,
				desktopClient,
				agentAvailable,
				"LIGHT",
				agentAvailable ? List.of("LIGHT", "AGENT") : List.of("LIGHT"),
				agentAvailable ? null : "当前团队暂未开通 Agent 模式权限，升级企业 SVIP 套餐后即可使用",
				List.of(
						"多轮对话短期上下文记忆",
						"ReAct 多步自主推理与错误自省",
						"客户/互动/商机/报价/邮件全景检索",
						"Agentic 知识库检索与合规引用",
						"基于上下文智能撰写个性化待审批邮件",
						"桌面客户端可选开启本机应用与 Word 文档协同（人工确认与急停保护）"),
				customerServiceAvailable,
				customerServiceAvailable ? null : "当前团队暂未开通智能客服权限，升级企业 SVIP 套餐后即可使用 Telegram 与飞书客服",
				desktopAvailable,
				desktopClient
						? (agentAvailable ? null : "本机电脑操作仅开放给企业 SVIP 团队的桌面客户端")
						: "请下载并使用 Windows 桌面客户端以启用本机电脑操作");
	}

	/** 在请求线程校验会话并提交用户消息，不让长时间模型请求占住数据库事务。 */
	public UUID beginStream(AuthPrincipal principal, AssistantChatRequest request) {
		return beginStream(principal, request, "DESKTOP".equalsIgnoreCase(request.channel()));
	}

	public UUID beginStream(AuthPrincipal principal, AssistantChatRequest request, boolean desktopClient) {
		var mode = request.resolvedMode();
		var storageMode = request.resolvedStorageMode();
		requireModeAuthorized(principal, mode, desktopClient);
		validateModeQuotaBeforeStart(principal, mode, request.model());
		if ("LOCAL".equals(storageMode)) {
			// 本地存储模式不落盘到服务器会话表，仅校验附件权限并返回客户端跟踪的会话 ID。
			resolveAttachmentContext(principal, request.attachmentIds());
			return request.conversationId() != null ? request.conversationId() : UUID.randomUUID();
		}
		return transactions.execute(status -> {
			var conversation = resolveConversation(principal, request.conversationId(), request.channel(), mode, request.message().strip());
			var attachments = resolveAttachmentContext(principal, request.attachmentIds());
			conversationMapper.insertMessage(UUID.randomUUID(), principal.organizationId(), conversation.id(),
					"USER", request.message().strip(), null, "[]", attachments.data(), clock.instant());
			return conversation.id();
		});
	}

	public void streamChat(AuthPrincipal principal, UUID conversationId, String message, List<UUID> attachmentIds, BiConsumer<String, Object> events) {
		streamChat(principal, conversationId, message, attachmentIds, "LIGHT", null, "CLOUD", null, false, events);
	}

	public void streamChat(AuthPrincipal principal, UUID conversationId, String message, List<UUID> attachmentIds,
			String rawMode, boolean desktopClient, BiConsumer<String, Object> events) {
		streamChat(principal, conversationId, message, attachmentIds, rawMode, null, "CLOUD", null, desktopClient, events);
	}

	public void streamChat(AuthPrincipal principal, UUID conversationId, String message, List<UUID> attachmentIds,
			String rawMode, String requestedModel, boolean desktopClient, BiConsumer<String, Object> events) {
		streamChat(principal, conversationId, message, attachmentIds, rawMode, requestedModel, "CLOUD", null, desktopClient, events);
	}

	/** 工具完成即发事件；模型增量即发事件；done 仅在最终消息提交后发送。 */
	public void streamChat(AuthPrincipal principal, UUID conversationId, String message, List<UUID> attachmentIds,
			String rawMode, String requestedModel, String rawStorageMode,
			List<AssistantChatRequest.LocalHistoryMessage> localHistory,
			boolean desktopClient, BiConsumer<String, Object> events) {
		streamChat(principal, conversationId, message, attachmentIds, rawMode, requestedModel, rawStorageMode,
				localHistory, desktopClient, null, events);
	}

	public void streamChat(AuthPrincipal principal, UUID conversationId, String message, List<UUID> attachmentIds,
			String rawMode, String requestedModel, String rawStorageMode,
			List<AssistantChatRequest.LocalHistoryMessage> localHistory,
			boolean desktopClient, AssistantChatRequest.DesktopControlContext desktopControl,
			BiConsumer<String, Object> events) {
		var mode = normalizeMode(rawMode);
		var storageMode = "AGENT".equals(mode) && "LOCAL".equalsIgnoreCase(rawStorageMode) ? "LOCAL" : "CLOUD";
		var localStorage = "LOCAL".equals(storageMode);
		requireModeAuthorized(principal, mode, desktopClient);
		var traces = createTraceList(events);
		Map<String, Object> data = new LinkedHashMap<>();
		data.put("assistantMode", mode);
		data.put("storageMode", storageMode);
		try {
			var attachments = resolveAttachmentContext(principal, attachmentIds);
			if (!attachments.isEmpty()) {
				data.putAll(attachments.data());
			}
			var history = "AGENT".equals(mode)
					? (localStorage ? sanitizeLocalHistory(localHistory) : loadConversationHistory(principal, conversationId, message))
					: List.<Map<String, Object>>of();
			events.accept("progress", Map.of("text", initialProgressText(mode, message)));
			var effectiveDesktop = desktopClient && "AGENT".equals(mode)
					&& desktopControl != null && desktopControl.enabled()
					? desktopControl
					: null;
			var result = "AGENT".equals(mode)
					? routeAgent(principal, conversationId, message.strip(), requestedModel, storageMode, traces, attachments, history, effectiveDesktop, events)
					: route(principal, conversationId, message.strip(), traces, attachments, events);
			if (result == null) {
				// 已下发 client_tool_request 并持久化断点快照，直接释放当前 SSE 线程等待端侧 resume。
				return;
			}
			finalizeStreamReply(principal, conversationId, message, mode, requestedModel, localStorage, history, traces, data, result, false, events);
		}
		catch (RuntimeException exception) {
			handleStreamFailure(principal, conversationId, mode, localStorage, traces, data, exception, events);
		}
	}

	public void resumeDesktopRun(
			AuthPrincipal principal,
			UUID runId,
			DesktopRunResumeRequest request,
			boolean desktopClient,
			BiConsumer<String, Object> events) {
		if (!desktopClient) {
			throw new AccessDeniedException("仅桌面客户端允许恢复本机操作任务");
		}
		requireModeAuthorized(principal, "AGENT", true);
		var now = clock.instant();
		var leaseExpiresAt = now.plus(DESKTOP_RUN_LEASE);
		boolean inMemoryLocalRun = false;
		AgentDesktopRunRow run;
		if (localDesktopRuns.contains(runId)) {
			run = localDesktopRuns.findOwned(principal.organizationId(), principal.memberId(), runId);
			if (run == null) {
				throw new ResponseStatusException(HttpStatus.NOT_FOUND, "未找到对应的本机操作任务");
			}
			if (!localDesktopRuns.claim(principal.organizationId(), principal.memberId(), runId, request.callId(), now, leaseExpiresAt)) {
				throw new ResponseStatusException(HttpStatus.CONFLICT, "该桌面操作步骤已处理或已过期，请重新发起任务。");
			}
			inMemoryLocalRun = true;
		}
		else {
			run = conversationMapper.selectDesktopRun(principal.organizationId(), runId);
			if (run == null || !Objects.equals(run.memberId(), principal.memberId())) {
				throw new ResponseStatusException(HttpStatus.NOT_FOUND, "未找到对应的本机操作任务");
			}
			int claimed = transactions.execute(status ->
					conversationMapper.claimDesktopRun(principal.organizationId(), runId, request.callId(), now, leaseExpiresAt));
			if (claimed == 0) {
				throw new ResponseStatusException(HttpStatus.CONFLICT, "该桌面操作步骤已处理或已过期，请重新发起任务。");
			}
		}

		events.accept("meta", Map.of("conversationId", run.conversationId()));
		var traces = createTraceList(events, restoreDesktopTraces(run));
		var storageMode = "LOCAL".equalsIgnoreCase(run.storageMode()) ? "LOCAL" : "CLOUD";
		var localStorage = "LOCAL".equals(storageMode);
		Map<String, Object> data = new LinkedHashMap<>();
		data.put("assistantMode", "AGENT");
		data.put("storageMode", storageMode);
		data.put("desktopRunId", runId.toString());

		var state = restoreDesktopRunState(run, traces);
		var toolName = StringUtils.hasText(run.pendingToolName()) ? run.pendingToolName() : "desktop.unknown";
		var pendingArgs = state.pendingArguments();
		var resultStatus = normalizeDesktopResumeStatus(request.status());
		var resultSummary = StringUtils.hasText(request.summary())
				? request.summary().strip()
				: ("ABORTED".equals(resultStatus) ? "用户已紧急停止本机操作" : "端侧工具执行完成");
		var resultOutput = new LinkedHashMap<String, Object>(request.output() == null ? Map.of() : request.output());
		if (StringUtils.hasText(request.approvalMode())) {
			resultOutput.put("approvalMode", request.approvalMode());
		}

		traces.add(new AssistantToolTrace(toolName, resultStatus, resultSummary));
		state.observations().add(agentObservation(
				state.currentStep(), toolName, pendingArgs, resultStatus, resultSummary, resultOutput));

		try {
			if ("ABORTED".equals(resultStatus)) {
				state.accumulatedData().put("desktopAborted", true);
				if (inMemoryLocalRun) {
					localDesktopRuns.remove(principal.organizationId(), runId);
				}
				else {
					var abortedSnapshot = serializeDesktopRunSnapshot(state, null);
					transactions.executeWithoutResult(tx -> conversationMapper.finishDesktopRun(
							principal.organizationId(), runId, "ABORTED", abortedSnapshot, clock.instant()));
				}
				var abortedResult = buildAgentResult(
						"已收到您的紧急停止指令，本机桌面操控已立即中断。当前已完成步骤和本地文档状态已保留。",
						state);
				finalizeStreamReply(
						principal, run.conversationId(), run.userMessage(), "AGENT", run.requestedModel(),
						localStorage, state.history(), traces, data, abortedResult, true, events);
				return;
			}

			var resolved = resolveAgentModel(principal, run.requestedModel());
			var attachments = resolveAttachmentContext(principal, state.attachmentIds());
			if (!attachments.isEmpty()) {
				data.putAll(attachments.data());
			}
			var result = runAgentLoop(
					principal,
					run.conversationId(),
					run.userMessage(),
					storageMode,
					run.requestedModel(),
					resolved.configuration(),
					resolved.independentChannel(),
					attachments,
					state,
					runId,
					events);
			if (result == null) {
				return;
			}
			if (inMemoryLocalRun) {
				localDesktopRuns.remove(principal.organizationId(), runId);
			}
			else {
				var doneSnapshot = serializeDesktopRunSnapshot(state, null);
				transactions.executeWithoutResult(tx -> conversationMapper.finishDesktopRun(
						principal.organizationId(), runId, "COMPLETED", doneSnapshot, clock.instant()));
			}
			finalizeStreamReply(
					principal, run.conversationId(), run.userMessage(), "AGENT", run.requestedModel(),
					localStorage, state.history(), traces, data, result, false, events);
		}
		catch (RuntimeException exception) {
			if (inMemoryLocalRun) {
				localDesktopRuns.remove(principal.organizationId(), runId);
			}
			else {
				var failSnapshot = serializeDesktopRunSnapshot(state, null);
				transactions.executeWithoutResult(tx -> conversationMapper.finishDesktopRun(
						principal.organizationId(), runId, "ABORTED", failSnapshot, clock.instant()));
			}
			handleStreamFailure(principal, run.conversationId(), "AGENT", localStorage, traces, data, exception, events);
		}
	}

	private static List<AssistantToolTrace> createTraceList(BiConsumer<String, Object> events) {
		return createTraceList(events, List.of());
	}

	private static List<AssistantToolTrace> createTraceList(
			BiConsumer<String, Object> events,
			List<AssistantToolTrace> restoredTraces) {
		var list = new ArrayList<AssistantToolTrace>() {
			@Override
			public boolean add(AssistantToolTrace trace) {
				events.accept("tool", trace);
				removeIf(previous -> previous.name().equals(trace.name()) && previous.status().equals("RUNNING"));
				return super.add(trace);
			}

			void seedRestored(List<AssistantToolTrace> initial) {
				if (initial != null && !initial.isEmpty()) {
					super.addAll(initial);
				}
			}
		};
		list.seedRestored(restoredTraces);
		return list;
	}

	private void finalizeStreamReply(
			AuthPrincipal principal,
			UUID conversationId,
			String message,
			String mode,
			String requestedModel,
			boolean localStorage,
			List<Map<String, Object>> history,
			List<AssistantToolTrace> traces,
			Map<String, Object> data,
			AssistantChatResponse result,
			boolean directContentOnly,
			BiConsumer<String, Object> events) {
		var content = new StringBuilder();
		String summary = result.reasoningSummary();
		data.putAll(result.data());
		data.put("assistantMode", mode);
		events.accept("summary", Map.of("text", summary));
		events.accept("result", result);
		String failure = null;
		boolean singleKnowledgeOnly = result.data().containsKey("knowledgeSources")
				&& !result.data().containsKey("agentMultiStep");
		if (directContentOnly || "HELP".equals(result.data().get("intent")) || singleKnowledgeOnly) {
			if (!directContentOnly) {
				events.accept("progress", Map.of("text", result.data().containsKey("knowledgeSources") ? "知识库检索已完成。" : "已返回助手支持的业务能力。"));
			}
			content.append(result.content());
			events.accept("delta", Map.of("text", result.content()));
		}
		else try {
			var resolvedAgent = "AGENT".equals(mode)
					? resolveAgentModel(principal, requestedModel)
					: null;
			var configuration = resolvedAgent != null
					? resolvedAgent.configuration()
					: aiModelService.requireRuntimeConfiguration(principal.organizationId(), principal.memberId());
			var independentAgentChannel = resolvedAgent != null && resolvedAgent.independentChannel();
			var verifiedResult = objectMapper.writeValueAsString(result);
			var startedAt = clock.instant();
			var streamUsage = new AtomicReference<ModelUsage>();
			var providerRequestId = new AtomicReference<String>();
			var responseModel = new AtomicReference<String>();
			events.accept("progress", Map.of("text", "AGENT".equals(mode)
					? "多步检索与业务执行已完成，正在汇总分析结论…"
					: "工作流处理完成，正在整理清晰回复…"));
			var replyFlux = "AGENT".equals(mode)
					? modelClient.streamAssistantReplyWithUsage(configuration, message, verifiedResult, mode, history)
					: modelClient.streamAssistantReplyWithUsage(configuration, message, verifiedResult);
			replyFlux
					.timeout(Duration.ofSeconds(60))
					.doOnNext(chunk -> {
						if (chunk.usage() != null) streamUsage.set(chunk.usage());
						if (StringUtils.hasText(chunk.providerRequestId())) providerRequestId.set(chunk.providerRequestId());
						if (StringUtils.hasText(chunk.model())) responseModel.set(chunk.model());
						if (chunk.text() != null && !chunk.text().isEmpty()) {
							content.append(chunk.text());
							events.accept("delta", Map.of("text", chunk.text()));
						}
					}).blockLast(Duration.ofMinutes(2));
			if (!StringUtils.hasText(content.toString())) throw new IllegalStateException("Empty model response");
			var completedAt = clock.instant();
			var usage = streamUsage.get();
			if (usage != null) {
				data.put("modelUsage", usageSnapshot(usage));
			}
			data.put("model", StringUtils.hasText(responseModel.get()) ? responseModel.get() : configuration.model());
			data.put("provider", configuration.provider());
			recordAssistantModelCall(
					principal,
					mode,
					independentAgentChannel,
					configuration.provider(),
					configuration.model(),
					responseModel.get(),
					providerRequestId.get(),
					usage,
					startedAt,
					completedAt,
					message,
					verifiedResult,
					content.toString());
		}
		catch (AiModelNotConfiguredException exception) {
			events.accept("progress", Map.of("text", "未配置模型，直接展示业务结果。"));
			content.append(result.content());
			events.accept("delta", Map.of("text", result.content()));
		}
		catch (RuntimeException exception) {
			failure = "模型回答生成中断，业务操作不会重试。请以工具结果为准。";
			var fallback = "\n\n" + failure + "\n" + result.content();
			content.append(fallback);
			events.accept("delta", Map.of("text", fallback));
		}
		commitAndEmitDone(principal, conversationId, mode, localStorage, content.toString(), summary, traces, data, failure, events);
	}

	private void handleStreamFailure(
			AuthPrincipal principal,
			UUID conversationId,
			String mode,
			boolean localStorage,
			List<AssistantToolTrace> traces,
			Map<String, Object> data,
			RuntimeException exception,
			BiConsumer<String, Object> events) {
		var unfinished = traces.stream().filter(trace -> trace.status().equals("RUNNING")).toList();
		unfinished.forEach(trace -> traces.add(new AssistantToolTrace(trace.name(), "FAILED", "执行未完成，请核对业务记录")));
		var failure = exception instanceof AssistantWorkflowException ? exception.getMessage()
				: "业务执行未完成，请检查客户、审批或运行记录后再决定是否重试。";
		events.accept("delta", Map.of("text", failure));
		commitAndEmitDone(principal, conversationId, mode, localStorage, failure, "", traces, data, failure, events);
	}

	private void commitAndEmitDone(
			AuthPrincipal principal,
			UUID conversationId,
			String mode,
			boolean localStorage,
			String content,
			String summary,
			List<AssistantToolTrace> traces,
			Map<String, Object> data,
			String failure,
			BiConsumer<String, Object> events) {
		data.put("streamStatus", failure == null ? "COMPLETED" : "INTERRUPTED");
		var response = new AssistantChatResponse(conversationId, UUID.randomUUID(), "assistant", content,
				summary, List.copyOf(traces), data, clock.instant());
		if (!localStorage) {
			var nextExpiresAt = expiresAtForMode(mode, response.createdAt());
			transactions.executeWithoutResult(status -> {
				conversationMapper.insertMessage(response.messageId(), principal.organizationId(), conversationId,
						"ASSISTANT", response.content(), response.reasoningSummary(), toJson(response.toolTraces()), data, response.createdAt());
				conversationMapper.touchConversation(principal.organizationId(), conversationId, nextExpiresAt, response.createdAt());
			});
		}
		if (failure != null) events.accept("error", Map.of("message", failure));
		events.accept("done", response);
	}

	@Transactional
	public AssistantChatResponse chat(AuthPrincipal principal, AssistantChatRequest request) {
		return chat(principal, request, "DESKTOP".equalsIgnoreCase(request.channel()));
	}

	@Transactional
	public AssistantChatResponse chat(AuthPrincipal principal, AssistantChatRequest request, boolean desktopClient) {
		var mode = normalizeMode(request.resolvedMode());
		var localStorage = "AGENT".equals(mode) && "LOCAL".equalsIgnoreCase(request.resolvedStorageMode());
		requireModeAuthorized(principal, mode, desktopClient);
		validateModeQuotaBeforeStart(principal, mode, request.model());
		var rawMessage = request.message();
		var message = rawMessage == null ? "" : rawMessage.strip();
		if (!StringUtils.hasText(message)) {
			throw new AssistantWorkflowException("请输入要自动化处理的业务指令");
		}
		var attachments = resolveAttachmentContext(principal, request.attachmentIds());
		UUID conversationId;
		if (localStorage) {
			conversationId = request.conversationId() != null ? request.conversationId() : UUID.randomUUID();
		}
		else {
			var conversation = resolveConversation(principal, request.conversationId(), request.channel(), mode, message);
			conversationId = conversation.id();
			var userMessageTime = clock.instant();
			conversationMapper.insertMessage(
					UUID.randomUUID(),
					principal.organizationId(),
					conversationId,
					"USER",
					message,
					null,
					"[]",
					attachments.data(),
					userMessageTime);
		}

		var history = "AGENT".equals(mode)
				? (localStorage ? sanitizeLocalHistory(request.history()) : loadConversationHistory(principal, conversationId, message))
				: List.<Map<String, Object>>of();
		var response = "AGENT".equals(mode)
				? routeAgent(principal, conversationId, message, request.model(), localStorage ? "LOCAL" : "CLOUD", new ArrayList<>(), attachments, history, null, (event, payload) -> {})
				: route(principal, conversationId, message, attachments);
		var data = new LinkedHashMap<>(response.data());
		data.put("assistantMode", mode);
		data.put("storageMode", localStorage ? "LOCAL" : "CLOUD");
		var assistantMessageId = UUID.randomUUID();
		if (!localStorage) {
			conversationMapper.insertMessage(
					assistantMessageId,
					principal.organizationId(),
					conversationId,
					"ASSISTANT",
					response.content(),
					response.reasoningSummary(),
					toJson(response.toolTraces()),
					data,
					response.createdAt());
			conversationMapper.touchConversation(
					principal.organizationId(),
					conversationId,
					expiresAtForMode(mode, response.createdAt()),
					response.createdAt());
		}
		return new AssistantChatResponse(
				conversationId,
				assistantMessageId,
				response.role(),
				response.content(),
				response.reasoningSummary(),
				response.toolTraces(),
				data,
				response.createdAt());
	}

	@Transactional(readOnly = true)
	public IPage<AssistantConversationResponse> findConversations(AuthPrincipal principal, int page, int size) {
		return findConversations(principal, "LIGHT", page, size);
	}

	@Transactional(readOnly = true)
	public IPage<AssistantConversationResponse> findConversations(AuthPrincipal principal, String rawMode, int page, int size) {
		var mode = normalizeMode(rawMode);
		requireModeAuthorized(principal, mode, false);
		var conversations = conversationMapper.selectConversations(
				Page.of(page + 1L, size),
				principal.organizationId(),
				principal.memberId(),
				mode,
				clock.instant());
		var records = conversations.getRecords().stream().map(this::toConversationResponse).toList();
		return new Page<AssistantConversationResponse>(conversations.getCurrent(), conversations.getSize(), conversations.getTotal())
				.setRecords(records);
	}

	@Transactional
	public void deleteConversation(AuthPrincipal principal, UUID conversationId) {
		var conversation = ensureConversation(principal, conversationId);
		requireModeAuthorized(principal, normalizeMode(conversation.mode()), false);
		conversationMapper.deleteConversation(principal.organizationId(), principal.memberId(), conversationId);
	}

	@Transactional(readOnly = true)
	public IPage<AssistantMessageResponse> findMessages(AuthPrincipal principal, UUID conversationId, int page, int size) {
		var conversation = ensureConversation(principal, conversationId);
		requireModeAuthorized(principal, normalizeMode(conversation.mode()), false);
		var messages = conversationMapper.selectMessages(
				Page.of(page + 1L, size),
				principal.organizationId(),
				conversationId);
		var liveActionsById = loadLiveWriteActionsById(principal.organizationId(), messages.getRecords());
		var records = messages.getRecords().stream()
				.map(row -> toMessageResponse(row, liveActionsById))
				.toList();
		return new Page<AssistantMessageResponse>(messages.getCurrent(), messages.getSize(), messages.getTotal())
				.setRecords(records);
	}

	private AssistantChatResponse route(AuthPrincipal principal, String message) {
		return route(principal, null, message, new ArrayList<>(), AttachmentContext.empty());
	}

	private AssistantChatResponse route(AuthPrincipal principal, UUID conversationId, String message) {
		return route(principal, conversationId, message, new ArrayList<>(), AttachmentContext.empty());
	}

	private AssistantChatResponse route(AuthPrincipal principal, UUID conversationId, String message, AttachmentContext attachments) {
		return route(principal, conversationId, message, new ArrayList<>(), attachments);
	}

	private AssistantChatResponse route(AuthPrincipal principal, UUID conversationId, String message, List<AssistantToolTrace> traces, AttachmentContext attachments) {
		return route(principal, conversationId, message, traces, attachments, (event, payload) -> {});
	}

	private AssistantChatResponse route(AuthPrincipal principal, UUID conversationId, String message, List<AssistantToolTrace> traces, AttachmentContext attachments, BiConsumer<String, Object> events) {
		if (isHelpRequest(message)) {
			return help(traces);
		}
		if (isAgentOnlyRequest(message)) {
			traces.add(new AssistantToolTrace("assistant.router", "SKIPPED", "MCP 助手不支持自主 Agent 功能"));
			return reply(
					"MCP 助手仅支持日常问答、企业知识库查询和标准业务工作流（新增客户、记录聊天、查看/处理审批、查看跟进任务、准备方案附件邮件），不支持运行自主 Agent。\n\n如需多步自主分析或运行客户跟进 Agent，请点击顶部工作台切换至 **自主 Agent** 空间。",
					"当前为 MCP 轻辅助模式，已阻止自主 Agent 调用并引导切换至自主 Agent 空间。",
					traces,
					Map.of("intent", "HELP", "agentModeRestricted", true));
		}
		com.yourcompany.salesagent.ai.application.AiModelRuntimeConfiguration configuration;
		try {
			configuration = aiModelService.requireRuntimeConfiguration(principal.organizationId(), principal.memberId());
		}
		catch (AiModelNotConfiguredException exception) {
			throw new AssistantWorkflowException("请先在设置中配置并启用 AI 模型，再使用 AI 助手。");
		}
		var context = new LinkedHashMap<String, Object>();
		context.put("attachmentCount", attachments.ids().size());
		context.put("attachments", attachments.preview());
		var startedAt = clock.instant();
		AssistantPlan plan;
		try {
			plan = modelClient.planAssistantAction(configuration, message, context, ASSISTANT_TOOLS);
		}
		catch (PythonAiException exception) {
			LOGGER.warn("FastAPI assistant planning request failed", exception);
			throw new AssistantWorkflowException(
					"AI 规划服务暂时不可用，请联系管理员检查 AI 服务地址和内部令牌配置。", exception);
		}
		var completedAt = clock.instant();
		recordPlannerModelCall(principal, configuration.provider(), configuration.model(), plan, startedAt, completedAt, message);
		traces.add(new AssistantToolTrace("assistant.langgraph.plan", "SUCCEEDED",
				"已识别意图：" + plan.intent() + (StringUtils.hasText(plan.toolName()) ? "，候选工具：" + plan.toolName() : "")));

		if (!plan.validationErrors().isEmpty()) {
			return reply(
					StringUtils.hasText(plan.response()) ? plan.response() : "还缺少执行所需的信息，请补充后重试。",
					"LangGraph 已生成候选计划，但 Java 执行前校验未通过：" + String.join("；", plan.validationErrors()),
					traces,
					planData(plan));
		}

		var arguments = plan.arguments();
		var toolName = plan.toolName() == null ? "" : plan.toolName();
		if ("KNOWLEDGE_QUERY".equals(plan.intent()) && toolName.isBlank()) toolName = "knowledge.query";
		if (StringUtils.hasText(toolName)) {
			events.accept("progress", Map.of("text", toolProgressText("LIGHT", toolName, 0)));
		}
		AssistantChatResponse result = switch (toolName) {
			case "customer.create" -> createCustomer(principal, customerDraft(arguments), traces);
			case "interaction.chat_import" -> importChatOnly(
					principal, importCommand(arguments), traces);
			case "email.send.prepare" -> proposeDocumentEmail(
					principal, conversationId, documentSendCommand(arguments), traces, attachments);
			case "approval.list" -> listPendingApprovals(principal, traces);
			case "approval.approve" -> approvePlanned(principal, message, stringArgument(arguments, "approvalId"), traces);
			case "agent.sales_follow_up.run" -> reply(
					"MCP 助手仅支持简单问答与标准工作流，不能直接触发跟进 Agent。请通过顶部栏切换至 **自主 Agent** 空间执行客户深度分析。",
					"已拦截 MCP 助手中的 Agent 运行请求。",
					traces,
					Map.of("intent", "HELP", "agentModeRestricted", true));
			case "follow_up.list" -> listFollowUps(principal, traces);
			case "knowledge.query" -> queryKnowledge(principal, stringArgument(arguments, "question"), message, traces);
			case "" -> reply(
					StringUtils.hasText(plan.response()) ? plan.response() : "请补充你希望完成的销售工作。",
					"LangGraph 将本次请求识别为 " + plan.intent() + "，未提出业务工具调用。",
					traces,
					planData(plan));
			default -> throw new AssistantWorkflowException("AI 计划引用了未授权工具，已阻止执行: " + plan.toolName());
		};
		var resultData = new LinkedHashMap<>(result.data());
		resultData.putAll(planData(plan));
		return new AssistantChatResponse(result.conversationId(), result.messageId(), result.role(), result.content(),
				result.reasoningSummary(), result.toolTraces(), resultData, result.createdAt());
	}

	private AssistantChatResponse routeAgent(
			AuthPrincipal principal,
			UUID conversationId,
			String message,
			String requestedModel,
			String storageMode,
			List<AssistantToolTrace> traces,
			AttachmentContext attachments,
			List<Map<String, Object>> history,
			AssistantChatRequest.DesktopControlContext desktopControl,
			BiConsumer<String, Object> events) {
		if (isHelpRequest(message)) {
			return agentHelp(traces);
		}
		AiModelService.ResolvedAgentModel resolved;
		try {
			resolved = resolveAgentModel(principal, requestedModel);
		}
		catch (AiModelNotConfiguredException exception) {
			throw new AssistantWorkflowException("请先在设置中配置并启用 AI 模型，再使用自主 Agent 模式。");
		}
		var configuration = resolved.configuration();
		var independentAgentChannel = resolved.independentChannel();

		var context = new LinkedHashMap<String, Object>();
		context.put("attachmentCount", attachments.ids().size());
		context.put("attachments", attachments.preview());
		context.put("memberName", principal.displayName());
		context.put("memberRole", principal.role());
		boolean desktopEnabled = desktopControl != null && desktopControl.enabled();
		if (desktopEnabled) {
			context.put("desktopControlEnabled", true);
			context.put("desktopPlatform", StringUtils.hasText(desktopControl.platform()) ? desktopControl.platform() : "windows");
			context.put("allowedDesktopApps", desktopControl.allowedApps() == null ? List.of() : desktopControl.allowedApps());
			context.put("allowedDesktopDirectories", desktopControl.allowedDirectories() == null ? List.of() : desktopControl.allowedDirectories());
		}

		int maxSteps = desktopEnabled ? MAX_DESKTOP_AGENT_STEPS : MAX_AGENT_STEPS;
		var state = new AgentLoopState(
				context,
				history == null ? List.of() : history,
				attachments.ids(),
				traces,
				desktopEnabled,
				maxSteps);

		return runAgentLoop(
				principal,
				conversationId,
				message,
				storageMode,
				requestedModel,
				configuration,
				independentAgentChannel,
				attachments,
				state,
				null,
				events);
	}

	private AssistantChatResponse runAgentLoop(
			AuthPrincipal principal,
			UUID conversationId,
			String message,
			String storageMode,
			String requestedModel,
			com.yourcompany.salesagent.ai.application.AiModelRuntimeConfiguration configuration,
			boolean independentAgentChannel,
			AttachmentContext attachments,
			AgentLoopState state,
			UUID existingRunId,
			BiConsumer<String, Object> events) {
		var baseTools = agentToolsFor(principal);
		var availableTools = state.desktopEnabled() ? combineTools(baseTools, AGENT_DESKTOP_TOOLS) : baseTools;
		int startStep = Math.max(1, state.currentStep() + 1);
		int maxSteps = state.maxSteps();

		for (int step = startStep; step <= maxSteps; step++) {
			state.setCurrentStep(step);
			var startedAt = clock.instant();
			AgentStepPlan plan;
			try {
				plan = modelClient.planAgentStep(
						configuration, message, "AGENT", state.context(), availableTools, state.history(), state.observations());
			}
			catch (PythonAiException exception) {
				LOGGER.warn("FastAPI autonomous agent planning request failed at step {}", step, exception);
				throw new AssistantWorkflowException(
						"自主 Agent 规划服务暂时不可用，请联系管理员检查 AI 服务地址和内部令牌配置。", exception);
			}
			state.setLastPlan(plan);
			recordAgentStepModelCall(principal, configuration.provider(), configuration.model(), independentAgentChannel, plan, startedAt, clock.instant(), message, step);

			if (StringUtils.hasText(plan.thought())) {
				events.accept("progress", Map.of("text", "第 " + step + " 步思考：" + plan.thought()));
				state.traces().add(new AssistantToolTrace("assistant.agent.step", "SUCCEEDED", "第 " + step + " 步：" + plan.thought()));
				state.agentSteps().add(compactMap("step", step, "thought", plan.thought(), "intent", plan.intent(), "tool", plan.toolName()));
			}
			else if (step == 1) {
				state.traces().add(new AssistantToolTrace("assistant.langgraph.plan", "SUCCEEDED",
						"已识别意图：" + plan.intent() + (StringUtils.hasText(plan.toolName()) ? "，候选工具：" + plan.toolName() : "")));
			}

			if (!plan.validationErrors().isEmpty()) {
				var errorSummary = String.join("；", plan.validationErrors());
				if (step < maxSteps) {
					state.observations().add(agentObservation(step, plan.toolName(), plan.arguments(), "FAILED", errorSummary, Map.of("error", errorSummary)));
					continue;
				}
				state.setFinalContent(StringUtils.hasText(plan.response()) ? plan.response() : "还缺少执行所需的信息：" + errorSummary);
				break;
			}

			var toolName = plan.toolName() == null ? "" : plan.toolName();
			if ("KNOWLEDGE_QUERY".equals(plan.intent()) && toolName.isBlank()) {
				toolName = "knowledge.query";
			}
			if (toolName.isBlank() || "ANSWER".equals(plan.intent()) || "CLARIFY".equals(plan.intent())) {
				state.setFinalContent(StringUtils.hasText(plan.response())
						? plan.response()
						: state.observations().isEmpty() ? "请补充你希望完成的销售工作。" : "已完成多步检索与处理。");
				break;
			}

			var arguments = plan.arguments() == null ? Map.<String, Object>of() : plan.arguments();
			if (!state.observations().isEmpty() && isDuplicateToolCall(state.observations(), toolName, arguments)) {
				state.setFinalContent(StringUtils.hasText(plan.response()) ? plan.response() : "已完成多步核查与分析。");
				break;
			}

			if (toolName.startsWith("desktop.")) {
				if (!state.desktopEnabled()) {
					var denied = "当前客户端或会话未启用本机电脑操作权限，无法执行 " + toolName;
					state.traces().add(new AssistantToolTrace(toolName, "FAILED", denied));
					state.observations().add(agentObservation(step, toolName, arguments, "FAILED", denied, Map.of("error", denied)));
					continue;
				}
				state.traces().add(new AssistantToolTrace(toolName, "RUNNING", "正在等待本机执行 " + toolName));
				events.accept("progress", Map.of("text", toolProgressText("AGENT", toolName, step)));

				UUID runId = existingRunId != null ? existingRunId : UUID.randomUUID();
				UUID callId = UUID.randomUUID();
				final var clientToolName = toolName;
				state.setPendingArguments(arguments);
				var now = clock.instant();
				var expiresAt = now.plus(DESKTOP_RUN_TTL);
				var snapshot = serializeDesktopRunSnapshot(state, arguments);
				if ("LOCAL".equalsIgnoreCase(storageMode)) {
					if (existingRunId == null) {
						localDesktopRuns.putWaiting(
								new AgentDesktopRunRow(
										runId,
										principal.organizationId(),
										principal.memberId(),
										principal.userId(),
										conversationId,
										"LOCAL",
										requestedModel,
										message,
										snapshot,
										callId,
										clientToolName,
										"WAITING_CLIENT",
										now,
										now,
										expiresAt),
								now,
								now.minus(DESKTOP_RUN_LEASE));
					}
					else {
						localDesktopRuns.pause(
								principal.organizationId(),
								runId,
								snapshot,
								callId,
								clientToolName,
								now,
								expiresAt);
					}
				}
				else if (existingRunId == null) {
					transactions.executeWithoutResult(tx -> conversationMapper.insertDesktopRun(
							runId,
							principal.organizationId(),
							principal.memberId(),
							principal.userId(),
							conversationId,
							storageMode,
							requestedModel,
							message,
							snapshot,
							callId,
							clientToolName,
							now,
							expiresAt));
				}
				else {
					transactions.executeWithoutResult(tx -> conversationMapper.pauseDesktopRun(
							principal.organizationId(),
							runId,
							snapshot,
							callId,
							clientToolName,
							now,
							expiresAt));
				}
				var requestPayload = new LinkedHashMap<String, Object>();
				requestPayload.put("runId", runId.toString());
				requestPayload.put("callId", callId.toString());
				requestPayload.put("conversationId", conversationId.toString());
				requestPayload.put("step", step);
				requestPayload.put("maxSteps", maxSteps);
				requestPayload.put("toolName", toolName);
				requestPayload.put("arguments", arguments);
				requestPayload.put("riskLevel", isDesktopHighRiskTool(toolName) ? "HIGH" : "LOW");
				requestPayload.put("thought", plan.thought() == null ? "" : plan.thought());
				requestPayload.put("expiresAt", expiresAt.toString());
				events.accept("client_tool_request", requestPayload);
				return null;
			}

			state.traces().add(new AssistantToolTrace(toolName, "RUNNING", "正在执行 " + toolName));
			events.accept("progress", Map.of("text", toolProgressText("AGENT", toolName, step)));
			AgentToolOutcome outcome;
			try {
				outcome = executeAgentTool(principal, conversationId, message, toolName, arguments, attachments, state.traces());
				state.traces().add(new AssistantToolTrace(toolName, "SUCCEEDED", outcome.summary()));
				state.observations().add(agentObservation(step, toolName, arguments, "SUCCEEDED", outcome.summary(), outcome.output()));
				if (!outcome.extraData().isEmpty()) {
					state.accumulatedData().putAll(outcome.extraData());
					appendApprovals(state.collectedApprovals(), outcome.extraData());
					appendPendingWriteActions(state.collectedWriteActions(), outcome.extraData());
					appendKnowledgeSources(state.knowledgeSources(), outcome.extraData());
				}
				if (outcome.terminalAfterSuccess()) {
					state.setFinalContent(outcome.summary());
					break;
				}
			}
			catch (RuntimeException exception) {
				var errorMessage = StringUtils.hasText(exception.getMessage()) ? exception.getMessage() : "工具执行失败";
				state.traces().add(new AssistantToolTrace(toolName, "FAILED", errorMessage));
				state.observations().add(agentObservation(step, toolName, arguments, "FAILED", errorMessage, Map.of("error", errorMessage)));
				if (step == maxSteps) {
					state.setFinalContent("第 " + step + " 步执行「" + toolName + "」未完成：" + errorMessage);
				}
			}
		}

		return buildAgentResult(state.finalContent(), state);
	}

	private AssistantChatResponse buildAgentResult(String resolvedFinalContent, AgentLoopState state) {
		var accumulatedData = new LinkedHashMap<String, Object>(state.accumulatedData());
		if (state.lastPlan() != null) {
			accumulatedData.putAll(agentPlanData(state.lastPlan()));
		}
		if (!state.agentSteps().isEmpty()) {
			accumulatedData.put("agentSteps", state.agentSteps());
		}
		if (!state.observations().isEmpty()) {
			accumulatedData.put("agentMultiStep", true);
			accumulatedData.put("observationCount", state.observations().size());
			accumulatedData.put("observations", state.observations());
		}
		if (!state.collectedApprovals().isEmpty()) {
			accumulatedData.put("approvals", state.collectedApprovals());
		}
		if (!state.collectedWriteActions().isEmpty()) {
			accumulatedData.put("pendingWriteActions", state.collectedWriteActions());
		}
		if (!state.knowledgeSources().isEmpty()) {
			accumulatedData.put("knowledgeSources", state.knowledgeSources());
		}
		var finalContent = resolvedFinalContent;
		if (!StringUtils.hasText(finalContent)) {
			finalContent = state.observations().isEmpty() ? "请补充你希望完成的销售工作。" : "自主 Agent 已完成多步执行。";
		}
		var reasoningSummary = buildAgentReasoningSummary(state.agentSteps(), state.observations(), state.lastPlan());
		return reply(finalContent, reasoningSummary, state.traces(), accumulatedData);
	}

	private AgentToolOutcome executeAgentTool(
			AuthPrincipal principal,
			UUID conversationId,
			String originalMessage,
			String toolName,
			Map<String, Object> arguments,
			AttachmentContext attachments,
			List<AssistantToolTrace> traces) {
		return switch (toolName) {
			case "product.list" -> toolListProducts(principal, arguments);
			case "catalog_settings.get" -> toolGetCatalogSettings(principal);
			case "price_book.list" -> toolListPriceBooks(principal, arguments);
			case "customer.search" -> toolSearchCustomers(principal, stringArgument(arguments, "keyword"));
			case "customer.detail" -> toolCustomerDetail(principal, stringArgument(arguments, "customerName"));
			case "lead.list" -> toolListLeads(principal, arguments);
			case "interaction.list" -> toolListInteractions(principal, stringArgument(arguments, "customerName"));
			case "opportunity.list" -> toolListOpportunities(principal, stringArgument(arguments, "customerName"));
			case "quote.list" -> toolListQuotes(principal, stringArgument(arguments, "customerName"));
			case "contract.list" -> toolListContracts(principal, arguments);
			case "receivable.list" -> toolListReceivables(principal, arguments);
			case "commercial.metrics" -> toolCommercialMetrics(principal);
			case "mail.list" -> toolListMail(principal, stringArgument(arguments, "customerName"));
			case "follow_up.list" -> fromChatResponse(listFollowUps(principal, new ArrayList<>()), false);
			case "approval.list" -> fromChatResponse(listPendingApprovals(principal, new ArrayList<>()), false);
			case "knowledge.query" -> toolQueryKnowledge(principal, stringArgument(arguments, "question"), originalMessage);
			// 以下写入操作在自主 Agent 模式下均拦截进入弹窗人工审核，严禁绕过用户确认直接修改系统数据
			case "product.batch_create" -> proposeBatchCreateProducts(principal, conversationId, arguments);
			case "product.update" -> proposeUpdateProduct(principal, conversationId, arguments);
			case "price_book.create" -> proposeCreatePriceBook(principal, conversationId, arguments);
			case "lead.create" -> proposeCreateLead(principal, conversationId, arguments);
			case "lead.convert" -> proposeConvertLead(principal, conversationId, arguments);
			case "customer.create" -> proposeCreateCustomer(principal, conversationId, arguments);
			case "customer.update" -> proposeUpdateCustomer(principal, conversationId, arguments);
			case "opportunity.create" -> proposeCreateOpportunity(principal, conversationId, arguments);
			case "opportunity.update_stage" -> proposeUpdateOpportunityStage(principal, conversationId, arguments);
			case "quote.create" -> proposeCreateQuote(principal, conversationId, arguments);
			case "follow_up.create" -> proposeCreateFollowUp(principal, conversationId, arguments);
			case "follow_up.complete" -> proposeCompleteFollowUp(principal, conversationId, arguments);
			case "interaction.chat_import" -> proposeImportChat(principal, conversationId, arguments, attachments);
			case "agent.sales_follow_up.run" -> proposeRunFollowUpAgent(principal, conversationId, arguments, attachments);
			case "email.draft.intelligent" -> {
				requireAgentWriter(principal);
				yield toolDraftIntelligentEmail(principal, conversationId, arguments, attachments);
			}
			case "email.send.prepare" -> {
				requireAgentWriter(principal);
				yield toolPrepareDocumentEmail(principal, conversationId, documentSendCommand(arguments), attachments);
			}
			case "approval.approve" -> {
				requireAgentWriter(principal);
				yield toolApprovePlanned(principal, originalMessage, stringArgument(arguments, "approvalId"));
			}
			default -> throw new AssistantWorkflowException("自主 Agent 引用了未授权工具：" + toolName);
		};
	}

	private AssistantChatResponse queryKnowledge(AuthPrincipal principal, String question, String message, List<AssistantToolTrace> traces) {
		traces.add(new AssistantToolTrace("knowledge.query", "RUNNING", "正在检索当前可访问的企业资料"));
		var answer = knowledgeService.ask(principal, new KnowledgeQueryRequest(StringUtils.hasText(question) ? question : message, null));
		traces.add(new AssistantToolTrace("knowledge.query", "SUCCEEDED", "引用 " + answer.sources().size() + " 个知识片段"));
		var data = new LinkedHashMap<String, Object>();
		data.put("knowledgeSources", answer.sources());
		if (answer.usage() != null) data.put("modelUsage", usageSnapshot(answer.usage()));
		return reply(answer.content(), "检索企业知识库并根据资料回答。", traces, data);
	}

	private AssistantChatResponse proposeDocumentEmail(AuthPrincipal principal, UUID conversationId, DocumentSendCommand command,
			List<AssistantToolTrace> traces, AttachmentContext attachments) {
		if (command == null || !StringUtils.hasText(command.customerName())) {
			return reply("我还缺准确的客户名称。可以这样发：给和成科技发送方案。",
					"识别为文件邮件发送意图，但未解析到客户名称，因此没有创建发送审批。", traces,
					Map.of("intent", "SEND_DOCUMENT_EMAIL"));
		}
		if (attachments.isEmpty()) {
			traces.add(new AssistantToolTrace("email.send.prepare", "FAILED", "发送" + command.documentType() + "需要先选择附件"));
			return reply(
					"发送" + command.documentType() + "需要带上文件。请先点击输入框旁的附件按钮选择方案文件，再发送同一句指令；文件会在你点击发送后上传，不会在选择时提前上传。",
					"识别到给客户发送文件的意图，但本次消息没有附件。为避免发错或漏发文件，未创建审批，也未发送邮件。",
					traces,
					Map.of("intent", "SEND_DOCUMENT_EMAIL", "customerName", command.customerName(), "attachmentRequired", true));
		}

		var customer = resolveCustomer(principal, command.customerName());
		traces.add(new AssistantToolTrace("customer.search", "SUCCEEDED", "已匹配客户：" + customer.name()));
		traces.add(new AssistantToolTrace("email.send.prepare", "RUNNING", "正在生成带附件的邮件发送审批"));
		var proposal = agentService.proposeDocumentEmailFromMcpAssistant(
				principal, customer, conversationId, command.documentType(), attachments.ids());
		traces.add(new AssistantToolTrace("email.send.prepare", "SUCCEEDED", "已生成待审批邮件：" + proposal.approvalId()));
		return reply(
				"已为客户「" + customer.name() + "」生成一封带 " + attachments.ids().size() + " 个附件的"
						+ command.documentType() + "邮件，当前尚未发送。请在审批中心核对收件人、主题、正文和附件，审批通过后系统才会发送。",
				"识别文件发送指令 → 校验客户与附件 → 生成邮件预览 → 创建高风险待审批动作；未直接发送邮件。",
				traces,
				Map.of(
						"customerId", customer.id(),
						"customerName", customer.name(),
						"agentRunId", proposal.runId(),
						"approvalId", proposal.approvalId(),
						"to", proposal.to(),
						"subject", proposal.subject(),
						"attachments", attachments.preview()));
	}

	private AssistantChatResponse importChatOnly(AuthPrincipal principal, ImportCommand command, List<AssistantToolTrace> traces) {
		if (command == null || !StringUtils.hasText(command.customerName()) || !StringUtils.hasText(command.content())) {
			return reply("我还缺客户名或聊天内容。可以这样发：\n\n给云岚科技导入聊天：客户说下周想看报价，需要私有化方案。", "识别为聊天导入意图，但缺少客户名或聊天正文，因此没有调用业务写入工具。", traces, Map.of("intent", "CHAT_IMPORT"));
		}
		var customer = resolveOrCreateCustomer(principal, command.customerName(), command.createCustomer(), traces);
		traces.add(new AssistantToolTrace("interaction.chat_import", "RUNNING", "正在保存聊天记录"));
		var interaction = interactionService.importChat(
				principal, customer.id(),
				new ChatImportRequest(ChatPlatform.OTHER, clock.instant(), "MCP 助手导入聊天", command.content().strip(), null));
		traces.add(new AssistantToolTrace("interaction.chat_import", "SUCCEEDED", "已导入聊天记录：" + interaction.id()));
		return reply(
				"已将聊天记录保存到客户「" + customer.name() + "」的互动时间线中。\n\n如需进一步运行自主跟进分析 Agent 并生成个性化邮件建议，请点击顶部栏切换至 **自主 Agent** 工作空间。",
				"识别聊天导入工作流 → 匹配或创建客户 → 写入互动记录（轻辅助模式不自动触发 Agent）。",
				traces,
				Map.of(
						"customerId", customer.id(),
						"customerName", customer.name(),
						"interactionId", interaction.id()));
	}

	private AssistantChatResponse importChatAndRunAgent(AuthPrincipal principal, UUID conversationId, ImportCommand command, List<AssistantToolTrace> traces, AttachmentContext attachments) {
		if (command == null || !StringUtils.hasText(command.customerName()) || !StringUtils.hasText(command.content())) {
			return reply("我还缺客户名或聊天内容。可以这样发：\n\n给云岚科技导入聊天：客户说下周想看报价，需要私有化方案。", "识别为聊天导入意图，但缺少客户名或聊天正文，因此没有调用业务写入工具。", traces, Map.of("intent", "CHAT_IMPORT"));
		}
		var customer = resolveOrCreateCustomer(principal, command.customerName(), command.createCustomer(), traces);
		traces.add(new AssistantToolTrace("interaction.chat_import", "RUNNING", "正在保存聊天记录"));
		var interaction = interactionService.importChat(
				principal, customer.id(),
				new ChatImportRequest(ChatPlatform.OTHER, clock.instant(), "MCP 助手导入聊天", command.content().strip(), null));
		traces.add(new AssistantToolTrace("interaction.chat_import", "SUCCEEDED", "已导入聊天记录：" + interaction.id()));
		traces.add(new AssistantToolTrace("agent.sales_follow_up.run", "RUNNING", "正在分析客户并生成待审批建议"));
		var run = agentService.runFromMcpAssistant(principal, new AgentRunCreateRequest(5, 30, List.of(customer.id())), conversationId, attachments.ids());
		var approvals = pendingApprovalsForRun(principal, run.id());
		traces.add(new AssistantToolTrace("agent.sales_follow_up.run", "SUCCEEDED", "已触发客户跟进建议 Agent：" + run.id()));
		return reply(
				"已完成自动化处理：我先找到客户「" + customer.name() + "」，导入聊天记录，然后只针对这个客户跑了一次跟进建议 Agent。"
						+ nextRunHint(run) + attachmentHint(attachments),
				"识别聊天导入指令 → 匹配或创建客户 → 写入互动记录 → 触发客户跟进建议 Agent → 返回待审批数量。",
				traces,
				Map.of(
						"customerId", customer.id(),
						"interactionId", interaction.id(),
						"agentRunId", run.id(),
						"agentRunStatus", run.status(),
						"pendingApprovalCount", run.pendingApprovalCount(),
						"approvals", approvals,
						"attachments", attachments.preview()));
	}

	private AssistantChatResponse runAgent(AuthPrincipal principal, UUID conversationId, String customerName, List<AssistantToolTrace> traces, AttachmentContext attachments) {
		traces.add(new AssistantToolTrace("agent.sales_follow_up.run", "RUNNING", "正在读取互动并调用模型分析客户"));
		AgentRunResponse run;
		if (StringUtils.hasText(customerName)) {
			var customer = resolveCustomer(principal, customerName);
			traces.add(new AssistantToolTrace("customer.search", "SUCCEEDED", "已匹配客户：" + customer.name()));
			run = agentService.runFromMcpAssistant(principal, new AgentRunCreateRequest(5, 30, List.of(customer.id())), conversationId, attachments.ids());
		}
		else {
			if (!attachments.isEmpty()) {
				return reply("我已收到附件，但为了避免把文件带给错误客户，请在指令里写清楚客户名，例如：运行 Agent 分析云岚科技。",
						"识别到 Agent 运行意图和附件，但未指定客户；附件类动作必须绑定明确客户，未执行 Agent。",
						traces,
						attachments.data());
			}
			run = agentService.runFromMcpAssistant(principal, new AgentRunCreateRequest(5, 30, null), conversationId);
		}
		traces.add(new AssistantToolTrace("agent.sales_follow_up.run", "SUCCEEDED", "已触发客户跟进建议 Agent：" + run.id()));
		var approvals = pendingApprovalsForRun(principal, run.id());
		return reply("Agent 已运行完成。" + nextRunHint(run) + attachmentHint(attachments), "识别 Agent 运行指令 → 判断是否指定客户 → 触发客户跟进建议 Agent → 汇总运行结果。", traces, Map.of(
				"agentRunId", run.id(),
				"agentRunStatus", run.status(),
				"processedCount", run.processedCount(),
				"pendingApprovalCount", run.pendingApprovalCount(),
				"approvals", approvals,
				"attachments", attachments.preview()));
	}

	private List<Map<String, Object>> pendingApprovalsForRun(AuthPrincipal principal, UUID runId) {
		return approvalService.findApprovals(principal, "PENDING", 0, 50).getRecords().stream()
				.filter(approval -> runId.equals(approval.runId()))
				.map(approval -> compactMap(
						"id", approval.id(),
						"customerName", approval.customerName(),
						"actionType", approval.actionType(),
						"riskLevel", approval.riskLevel(),
						"version", approval.version()))
				.toList();
	}

	private AssistantChatResponse createCustomer(AuthPrincipal principal, CustomerDraft draft, List<AssistantToolTrace> traces) {
		if (!StringUtils.hasText(draft.name())) {
			return reply("我还缺客户名称。可以这样发：\n\n新增客户：沐光医疗，行业：医疗科技，联系人：苏恬，电话：13800000007，邮箱：su@example.com", "识别为新增客户意图，但缺少客户名称，因此没有创建客户。", traces, Map.of("intent", "CUSTOMER_CREATE"));
		}
		traces.add(new AssistantToolTrace("customer.create", "RUNNING", "正在创建客户档案"));
		var customer = createCustomerFromDraft(principal, draft);
		traces.add(new AssistantToolTrace("customer.create", "SUCCEEDED", "已新增客户：" + customer.name()));
		return reply("客户「" + customer.name() + "」已经创建完成。你可以继续说：给" + customer.name() + "导入聊天：……，我会自动导入并运行 Agent。", "识别新增客户指令 → 抽取客户名称、行业和联系人字段 → 创建客户主档和主要联系人。", traces, Map.of(
				"customerId", customer.id(),
				"customerName", customer.name()));
	}

	private AssistantChatResponse listPendingApprovals(AuthPrincipal principal, List<AssistantToolTrace> traces) {
		traces.add(new AssistantToolTrace("approval.list", "RUNNING", "正在查询待审批建议"));
		var page = approvalService.findApprovals(principal, "PENDING", 0, 10);
		traces.add(new AssistantToolTrace("approval.list", "SUCCEEDED", "读取待审批建议 " + page.getTotal() + " 条"));
		var approvals = page.getRecords().stream()
				.map(approval -> compactMap(
						"id", approval.id(),
						"customerName", approval.customerName(),
						"actionType", approval.actionType(),
						"riskLevel", approval.riskLevel(),
						"version", approval.version(),
						"reason", approval.reason()))
				.toList();
		var content = approvals.isEmpty()
				? "现在没有待审批建议。"
				: "当前有 " + page.getTotal() + " 条待审批建议。你可以去审批中心处理，也可以输入：批准 <审批ID>。";
		return reply(content, "识别查询审批指令 → 读取待审批列表 → 返回最近 10 条建议摘要。", traces, Map.of("approvals", approvals));
	}

	private AssistantChatResponse approveById(AuthPrincipal principal, UUID approvalId, List<AssistantToolTrace> traces) {
		traces.add(new AssistantToolTrace("approval.approve", "RUNNING", "正在审批并执行对应动作"));
		var approval = approvalService.approve(principal, approvalId, new ApprovalDecisionRequest(null, "由 MCP 助手聊天入口批准"));
		var actionStatus = approval.actionStatus();
		var failureMessage = approval.failureMessage();
		var actionMessage = "FAILED".equals(actionStatus)
				? "已批准，但工具执行失败：" + (failureMessage == null ? "请查看审批记录" : failureMessage)
				: "SUCCEEDED".equals(actionStatus)
						? "已批准并执行成功"
						: "已批准，工具正在执行";
		traces.add(new AssistantToolTrace("approval.approve", "FAILED".equals(actionStatus) ? "FAILED" : "SUCCEEDED", actionMessage));
		return reply("已审批通过「" + approval.customerName() + "」的建议。" + actionMessage + "。", "识别审批通过指令 → 校验审批 ID → 调用审批通过接口 → 返回审批后的业务状态。", traces, Map.of(
				"approvalId", approval.id(),
				"status", approval.status(),
				"actionStatus", actionStatus,
				"customerName", approval.customerName()));
	}

	private AssistantChatResponse listFollowUps(AuthPrincipal principal, List<AssistantToolTrace> traces) {
		traces.add(new AssistantToolTrace("follow_up.list", "RUNNING", "正在查询跟进任务"));
		var page = followUpService.findFollowUps(principal, "ALL", "MINE", 0, 10);
		traces.add(new AssistantToolTrace("follow_up.list", "SUCCEEDED", "读取跟进任务 " + page.getTotal() + " 条"));
		var tasks = page.getRecords().stream()
				.map(task -> compactMap(
				"id", task.id(),
						"customerName", task.customerName(),
						"status", task.status(),
						"priority", task.priority(),
						"reason", task.reason()))
				.toList();
		return reply(tasks.isEmpty() ? "现在没有开放中的跟进任务。" : "当前有 " + page.getTotal() + " 条跟进任务，我列出了最近 10 条。", "识别查询跟进任务指令 → 读取开放和历史跟进任务 → 返回最近 10 条任务摘要。", traces, Map.of("followUps", tasks));
	}

	private AssistantChatResponse help(List<AssistantToolTrace> traces) {
		traces.add(new AssistantToolTrace("assistant.router", "SUCCEEDED", "已返回可用问答与工作流说明"));
		return reply("""
				我现在处于 **MCP 轻辅助模式**，支持以下日常问答与标准工作流：

				1. **企业知识库问答**
				   示例：`查知识库：发送报价前需要哪些审批？`
				2. **新增客户档案**
				   示例：`新增客户：沐光医疗，行业：医疗科技，联系人：苏恬，电话：13800000007`
				3. **保存客户聊天记录**
				   示例：`给云岚科技导入聊天：客户说下周想看报价，需要私有化方案。`
				4. **查看与处理待审批**
				   示例：`查看待审批` / `批准 <审批ID>`
				5. **查看跟进任务**
				   示例：`查看跟进任务`
				6. **准备带附件的方案/报价邮件（提交审批）**
				   示例：选择文件后输入 `给和成科技发送方案`

				> 如需多步自主调研、运行客户跟进分析 Agent 或跨模块生成定制邮件，请点击顶部栏切换至 **自主 Agent** 工作空间。
				""", "没有匹配到明确业务指令，因此返回当前支持的问答与工作流说明。", traces, Map.of("intent", "HELP"));
	}

	private boolean isAgentOnlyRequest(String message) {
		if (!StringUtils.hasText(message)) return false;
		var normalized = message.toLowerCase(java.util.Locale.ROOT).replaceAll("\\s+", "");
		return normalized.contains("运行agent")
				|| normalized.contains("跑agent")
				|| normalized.contains("启动agent")
				|| normalized.contains("自主agent")
				|| normalized.contains("跟进建议agent")
				|| normalized.contains("跟进分析agent")
				|| normalized.contains("agent分析");
	}

	private String initialProgressText(String mode, String message) {
		var text = message == null ? "" : message;
		if ("AGENT".equals(mode)) {
			if (text.contains("邮件") || text.contains("起草") || text.contains("发送")) {
				return "自主 Agent 已启动：正在梳理客户背景、商机与知识库政策，准备起草邮件…";
			}
			if (text.contains("商机") || text.contains("报价") || text.contains("客户")) {
				return "自主 Agent 已启动：正在读取上下文记忆并规划跨模块 CRM 检索步骤…";
			}
			return "自主 Agent 已启动：正在结合历史记忆拆解任务并规划多步执行…";
		}
		if (text.contains("审批")) {
			return "正在识别审批工作流指令，准备读取或处理审批单…";
		}
		if (text.contains("跟进") || text.contains("任务")) {
			return "正在识别任务工作流指令，准备查询开放中的跟进任务…";
		}
		if (text.contains("新增客户") || text.contains("导入聊天") || text.contains("发送方案") || text.contains("发送报价")) {
			return "正在解析工作流参数并校验目标客户信息…";
		}
		if (text.contains("知识库") || text.contains("政策") || text.contains("折扣") || text.contains("打折") || text.contains("制度") || text.contains("流程") || text.contains("怎么") || text.contains("如何")) {
			return "正在理解问题并准备检索企业知识库语义索引…";
		}
		return "正在理解你的需求并匹配对应问答或工作流…";
	}

	private String toolProgressText(String mode, String toolName, int step) {
		var prefix = "AGENT".equals(mode) && step > 0 ? "第 " + step + " 步执行：" : "";
		return switch (toolName) {
			case "knowledge.query" -> prefix + "正在执行向量语义与关键词混合检索，查找企业知识库资料…";
			case "product.list" -> prefix + "正在读取当前系统产品目录（SKU、单位、标准价与税率）…";
			case "catalog_settings.get" -> prefix + "正在读取团队产品编码规则与可用计量单位…";
			case "product.batch_create" -> prefix + "正在校验待新增产品清单并生成人工审核确认单…";
			case "product.update" -> prefix + "正在校验产品变更字段并生成人工审核确认单…";
			case "price_book.list" -> prefix + "正在读取当前系统价格表与协议价…";
			case "price_book.create" -> prefix + "正在校验价格表协议价并生成人工审核确认单…";
			case "lead.list" -> prefix + "正在读取当前系统销售线索与汇总统计…";
			case "lead.create" -> prefix + "正在校验新建线索参数并生成人工审核确认单…";
			case "lead.convert" -> prefix + "正在校验线索转化方案并生成人工审核确认单…";
			case "contract.list" -> prefix + "正在读取当前系统销售合同与回款进度…";
			case "receivable.list" -> prefix + "正在读取当前系统应收回款计划…";
			case "commercial.metrics" -> prefix + "正在汇总当前团队商业签约与回款指标…";
			case "customer.search" -> prefix + "正在检索当前系统客户列表…";
			case "customer.detail" -> prefix + "正在读取客户全景档案、联系人与商机摘要…";
			case "customer.create" -> prefix + "正在校验新建客户参数并生成人工审核确认单…";
			case "customer.update" -> prefix + "正在校验客户变更参数并生成人工审核确认单…";
			case "interaction.list" -> prefix + "正在查阅客户近期沟通记录…";
			case "interaction.chat_import" -> prefix + "正在整理聊天导入方案并生成人工审核确认单…";
			case "opportunity.list" -> prefix + "正在检索关联商机阶段与金额…";
			case "opportunity.create" -> prefix + "正在校验商机参数并生成人工审核确认单…";
			case "opportunity.update_stage" -> prefix + "正在校验商机阶段变更并生成人工审核确认单…";
			case "quote.list" -> prefix + "正在查阅系统历史报价单…";
			case "quote.create" -> prefix + "正在核算报价金额与税额并生成人工审核确认单…";
			case "mail.list" -> prefix + "正在检索客户往来邮件记录…";
			case "follow_up.list" -> prefix + "正在读取开放中的跟进任务…";
			case "follow_up.create" -> prefix + "正在整理跟进任务方案并生成人工审核确认单…";
			case "follow_up.complete" -> prefix + "正在核对跟进任务并生成完成确认单…";
			case "approval.list" -> prefix + "正在读取当前待审批事项…";
			case "approval.approve" -> prefix + "正在校验审批状态并执行批准动作…";
			case "email.send.prepare" -> prefix + "正在校验附件并生成待审批方案邮件…";
			case "email.draft.intelligent" -> prefix + "正在结合客户痛点与政策起草定制待审批邮件…";
			case "agent.sales_follow_up.run" -> prefix + "正在准备批量跟进分析方案并生成人工审核确认单…";
			case "desktop.list_apps" -> prefix + "正在检索本机白名单内运行中的桌面应用…";
			case "desktop.get_app_state" -> prefix + "正在读取本机目标窗口界面控件树…";
			case "desktop.click", "desktop.secondary_click" -> prefix + "正在请求本机执行界面点击（高风险操作）…";
			case "desktop.type_text", "desktop.set_value", "desktop.press_key", "desktop.scroll", "desktop.drag" -> prefix + "正在请求本机执行桌面交互操作…";
			case "desktop.docx_read" -> prefix + "正在读取本机授权目录中的 Word 文档…";
			case "desktop.docx_fill_template", "desktop.docx_edit" -> prefix + "正在请求修改 Word 文档并准备本机打开预览…";
			case "desktop.open_file" -> prefix + "正在本机默认应用中打开目标文件…";
			default -> prefix + "正在执行业务工具 " + toolName + "…";
		};
	}

	private boolean isHelpRequest(String message) {
		var normalized = message.toLowerCase()
				.replaceAll("[\\s?？!！。,.，]+", "");
		return switch (normalized) {
			case "你能做什么", "能做什么", "你可以做什么", "可以做什么", "有什么功能", "支持什么",
					"帮助", "使用说明", "help" -> true;
			default -> false;
		};
	}

	private CustomerResponse resolveCustomer(AuthPrincipal principal, String keyword) {
        var customer = findCustomerByName(principal, keyword);
        if (customer == null) throw new AssistantWorkflowException("没有找到客户：" + keyword);
        return customer;
    }

    private CustomerResponse findCustomerByName(AuthPrincipal principal, String keyword) {
        var customers = customerService.findCustomers(principal, keyword.strip(), null, null, 0, 5).getRecords();
        if (customers.isEmpty()) return null;
		var exact = customers.stream().filter(customer -> customer.name().equalsIgnoreCase(keyword.strip())).findFirst();
		if (exact.isPresent()) {
			return exact.get();
		}
		if (customers.size() > 1) {
			throw new AssistantWorkflowException("找到多个相似客户，请把客户名写准确一点：" + customers.stream().map(CustomerResponse::name).toList());
		}
		return customers.get(0);
	}

	private CustomerResponse resolveOrCreateCustomer(AuthPrincipal principal, String keyword, boolean allowCreate, List<AssistantToolTrace> traces) {
        var customer = findCustomerByName(principal, keyword);
        if (customer != null) {
            traces.add(new AssistantToolTrace("customer.search", "SUCCEEDED", "已匹配客户：" + customer.name()));
            return customer;
        }
        if (!allowCreate) throw new AssistantWorkflowException("没有找到客户：" + keyword);
        customer = createCustomerFromDraft(principal, new CustomerDraft(keyword, null, null, null, null, null, null));
        traces.add(new AssistantToolTrace("customer.create", "SUCCEEDED", "未找到现有客户，已新建：" + customer.name()));
        return customer;
    }

	private CustomerResponse createCustomerFromDraft(AuthPrincipal principal, CustomerDraft draft) {
		return customerService.createCustomer(principal, new CustomerUpsertRequest(
				draft.name(),
				draft.website(),
				draft.industry(),
				draft.employeeRange(),
				CustomerStage.LEAD,
				CustomerStatus.ACTIVE,
				CustomerSource.CHAT,
				null,
				null,
				null,
				null,
				null,
				draft.contactName(),
				draft.contactEmail(),
				draft.contactPhone()));
	}

	private static CustomerDraft customerDraft(Map<String, Object> arguments) {
		return new CustomerDraft(
				stringArgument(arguments, "name"),
				stringArgument(arguments, "website"),
				stringArgument(arguments, "industry"),
				stringArgument(arguments, "employeeRange"),
				stringArgument(arguments, "contactName"),
				stringArgument(arguments, "contactEmail"),
				stringArgument(arguments, "contactPhone"));
	}

	private static ImportCommand importCommand(Map<String, Object> arguments) {
		return new ImportCommand(
				stringArgument(arguments, "customerName"),
				stringArgument(arguments, "chatContent"),
				booleanArgument(arguments, "createCustomer"));
	}

	private static DocumentSendCommand documentSendCommand(Map<String, Object> arguments) {
		return new DocumentSendCommand(
				stringArgument(arguments, "customerName"),
				stringArgument(arguments, "documentType"));
	}

	private static Map<String, Object> assistantTool(String name, String description, String riskLevel, List<String> requiredFields) {
		return Map.of(
				"name", name,
				"description", description,
				"risk_level", riskLevel,
				"required_fields", requiredFields,
				"execution_target", "SERVER");
	}

	private static Map<String, Object> clientTool(String name, String description, String riskLevel, List<String> requiredFields) {
		return Map.of(
				"name", name,
				"description", description,
				"risk_level", riskLevel,
				"required_fields", requiredFields,
				"execution_target", "CLIENT");
	}

	private static boolean isDesktopHighRiskTool(String toolName) {
		return !Set.of("desktop.list_apps", "desktop.get_app_state", "desktop.docx_read", "desktop.open_file")
				.contains(toolName);
	}

	private static String stringArgument(Map<String, Object> arguments, String name) {
		var value = arguments == null ? null : arguments.get(name);
		return value == null ? null : value.toString().strip();
	}

	private static boolean booleanArgument(Map<String, Object> arguments, String name) {
		var value = arguments == null ? null : arguments.get(name);
		return value instanceof Boolean booleanValue
				? booleanValue
				: value != null && Boolean.parseBoolean(value.toString());
	}

	private AssistantChatResponse approvePlanned(
			AuthPrincipal principal, String originalMessage, String approvalId, List<AssistantToolTrace> traces) {
		if ((!originalMessage.contains("审批通过") && !originalMessage.contains("批准")) || !StringUtils.hasText(approvalId)) {
			return reply(
					"审批属于高风险动作，请明确输入“批准 <审批ID>”。",
					"LangGraph 提出了审批动作，但 Java 未检测到明确确认语句或完整审批 ID，因此阻止执行。",
					traces,
					Map.of("intent", "APPROVE", "requiresApproval", true));
		}
		try {
			return approveById(principal, UUID.fromString(approvalId), traces);
		}
		catch (IllegalArgumentException exception) {
			return reply("审批 ID 格式不正确，请提供完整 UUID。",
					"Java 在执行高风险审批前校验审批 ID 失败，因此阻止执行。", traces,
					Map.of("intent", "APPROVE", "requiresApproval", true));
		}
	}

	private static Map<String, Object> planData(AssistantPlan plan) {
		return compactMap(
				"assistantPlanIntent", plan.intent(),
				"assistantPlanTool", plan.toolName(),
				"assistantPlanConfidence", plan.confidence(),
				"assistantPlanRequiresApproval", plan.requiresApproval(),
				"assistantPlanValidationErrors", plan.validationErrors(),
				"assistantPlanUsage", plan.usage() == null ? null : usageSnapshot(plan.usage()));
	}

	private void recordPlannerModelCall(
			AuthPrincipal principal,
			String provider,
			String configuredModel,
			AssistantPlan plan,
			java.time.Instant startedAt,
			java.time.Instant completedAt,
			String userMessage) {
		try {
			modelCallRecorder.record(new ModelCallRecordRequest(
					principal.organizationId(),
					principal.memberId(),
					null,
					null,
					null,
					"PLANNING",
					StringUtils.hasText(provider) ? provider : "QWEN",
					StringUtils.hasText(plan.model()) ? plan.model() : configuredModel,
					plan.providerRequestId(),
					"mcp-assistant-langgraph-plan-v1",
					null,
					"SUCCEEDED",
					1,
					plan.usage(),
					Math.max(0, completedAt.toEpochMilli() - startedAt.toEpochMilli()),
					sha256(userMessage),
					sha256(plan.toString()),
					Map.of("channel", "MCP_ASSISTANT", "userMessageChars", userMessage.length()),
					compactMap("intent", plan.intent(), "tool", plan.toolName(), "confidence", plan.confidence()),
					null,
					null,
					startedAt,
					completedAt));
		}
		catch (RuntimeException exception) {
			LOGGER.warn("Failed to record LangGraph planner model usage", exception);
		}
	}

	private static String nextRunHint(AgentRunResponse run) {
		if (run.pendingApprovalCount() > 0) {
			return " 已生成 " + run.pendingApprovalCount() + " 条待审批建议，下一步去审批中心批准后会生成跟进任务。";
		}
		if (run.processedCount() == 0) {
			return " 这次没有找到符合条件的近期聊天记录，可以先导入客户聊天再运行。";
		}
		return " 没有产生待审批建议。";
	}

	private AttachmentContext resolveAttachmentContext(AuthPrincipal principal, List<UUID> attachmentIds) {
		if (CollectionUtils.isEmpty(attachmentIds)) {
			return AttachmentContext.empty();
		}
		var ids = attachmentIds.stream()
				.filter(Objects::nonNull)
				.distinct()
				.limit(10)
				.toList();
		if (ids.isEmpty()) {
			return AttachmentContext.empty();
		}
		try {
			var files = ids.stream()
					.map(id -> fileStorageService.requireActive(principal.organizationId(), id))
					.toList();
			return new AttachmentContext(ids, fileStorageService.preview(files));
		}
		catch (FileStorageException exception) {
			throw new AssistantWorkflowException(exception.getMessage(), exception);
		}
	}

	private static String attachmentHint(AttachmentContext attachments) {
		if (attachments.isEmpty()) {
			return "";
		}
		return " 本次已带上 " + attachments.ids().size() + " 个附件；如果后续建议是发送邮件，审批和发送时会优先使用这些附件。";
	}

	private AssistantConversationRow resolveConversation(
			AuthPrincipal principal,
			UUID conversationId,
			String rawChannel,
			String mode,
			String firstMessage) {
		if (conversationId != null) {
			var existing = ensureConversation(principal, conversationId);
			var existingMode = normalizeMode(existing.mode());
			if (!existingMode.equals(mode)) {
				throw new AssistantWorkflowException("该会话属于其他助手模式，请新建会话后继续");
			}
			if (existing.expiresAt() != null && !existing.expiresAt().isAfter(clock.instant())) {
				throw new AssistantWorkflowException("该 MCP 助手会话已超过 7 天保存期限并被清理，请新建会话继续");
			}
			return existing;
		}
		var id = UUID.randomUUID();
		var now = clock.instant();
		var expiresAt = expiresAtForMode(mode, now);
		conversationMapper.insertConversation(
				id,
				principal.organizationId(),
				principal.userId(),
				principal.memberId(),
				titleFrom(firstMessage),
				normalizeChannel(rawChannel),
				mode,
				expiresAt,
				now);
		return conversationMapper.selectConversation(principal.organizationId(), id);
	}

	private static java.time.Instant expiresAtForMode(String mode, java.time.Instant referenceTime) {
		return "LIGHT".equals(mode) ? referenceTime.plus(MCP_CONVERSATION_TTL) : null;
	}

	private List<Map<String, Object>> sanitizeLocalHistory(List<AssistantChatRequest.LocalHistoryMessage> localHistory) {
		if (localHistory == null || localHistory.isEmpty()) {
			return List.of();
		}
		int start = Math.max(0, localHistory.size() - HISTORY_LIMIT);
		var result = new ArrayList<Map<String, Object>>();
		for (int i = start; i < localHistory.size(); i++) {
			var item = localHistory.get(i);
			if (item == null || !StringUtils.hasText(item.content())) {
				continue;
			}
			var role = "user".equalsIgnoreCase(item.role()) ? "user" : "assistant";
			result.add(Map.of("role", role, "content", truncateText(item.content(), 600)));
		}
		return result;
	}

	private AssistantConversationRow ensureConversation(AuthPrincipal principal, UUID conversationId) {
		var conversation = conversationMapper.selectConversation(principal.organizationId(), conversationId);
		if (conversation == null || !principal.memberId().equals(conversation.memberId())) {
			throw new AssistantWorkflowException("没有找到这条助手会话，请刷新会话列表后重试");
		}
		return conversation;
	}

	private AssistantConversationResponse toConversationResponse(AssistantConversationRow row) {
		return new AssistantConversationResponse(
				row.id(),
				row.title(),
				row.channel(),
				normalizeMode(row.mode()),
				row.status(),
				row.lastMessageAt(),
				row.expiresAt(),
				row.createdAt(),
				row.updatedAt());
	}

	private AssistantMessageResponse toMessageResponse(AssistantMessageRow row) {
		return toMessageResponse(row, Map.of());
	}

	private AssistantMessageResponse toMessageResponse(
			AssistantMessageRow row,
			Map<UUID, AgentPendingWriteActionRow> liveActionsById) {
		return new AssistantMessageResponse(
				row.id(),
				row.conversationId(),
				row.role().toLowerCase(),
				row.content(),
				row.reasoningSummary(),
				parseToolTraces(row.toolTracesJson()),
				hydratePendingWriteActionsData(row.data(), liveActionsById),
				row.createdAt());
	}

	private Map<UUID, AgentPendingWriteActionRow> loadLiveWriteActionsById(
			UUID organizationId,
			List<AssistantMessageRow> rows) {
		if (CollectionUtils.isEmpty(rows)) {
			return Map.of();
		}
		var ids = new LinkedHashSet<UUID>();
		for (var row : rows) {
			if (row == null || row.data() == null) {
				continue;
			}
			var rawActions = row.data().get("pendingWriteActions");
			if (!(rawActions instanceof List<?> list)) {
				continue;
			}
			for (var item : list) {
				if (item instanceof Map<?, ?> map && map.get("id") != null) {
					var parsed = tryParseUuid(String.valueOf(map.get("id")));
					if (parsed != null) {
						ids.add(parsed);
					}
				}
			}
		}
		if (ids.isEmpty()) {
			return Map.of();
		}
		var liveRows = conversationMapper.selectPendingWriteActionsByIds(organizationId, new ArrayList<>(ids));
		if (CollectionUtils.isEmpty(liveRows)) {
			return Map.of();
		}
		var result = new LinkedHashMap<UUID, AgentPendingWriteActionRow>(liveRows.size());
		for (var actionRow : liveRows) {
			if (actionRow != null && actionRow.id() != null) {
				result.put(actionRow.id(), actionRow);
			}
		}
		return result;
	}

	private Map<String, Object> hydratePendingWriteActionsData(
			Map<String, Object> data,
			Map<UUID, AgentPendingWriteActionRow> liveActionsById) {
		if (data == null || liveActionsById == null || liveActionsById.isEmpty()) {
			return data;
		}
		var rawActions = data.get("pendingWriteActions");
		if (!(rawActions instanceof List<?> list) || list.isEmpty()) {
			return data;
		}
		var now = clock.instant();
		var hydratedList = new ArrayList<Object>(list.size());
		var changed = false;
		for (var item : list) {
			if (!(item instanceof Map<?, ?> map)) {
				hydratedList.add(item);
				continue;
			}
			var actionId = map.get("id") == null ? null : tryParseUuid(String.valueOf(map.get("id")));
			var liveRow = actionId == null ? null : liveActionsById.get(actionId);
			if (liveRow == null) {
				hydratedList.add(item);
				continue;
			}
			var copy = new LinkedHashMap<String, Object>();
			map.forEach((k, v) -> {
				if (k != null) {
					copy.put(String.valueOf(k), v);
				}
			});
			var effective = foldExpiredPendingWriteAction(liveRow, now);
			copy.put("status", effective.status());
			if (effective.resultSummary() != null) {
				copy.put("resultSummary", effective.resultSummary());
			}
			else {
				copy.remove("resultSummary");
			}
			if (effective.decidedAt() != null) {
				copy.put("decidedAt", effective.decidedAt());
			}
			if (effective.expiresAt() != null) {
				copy.put("expiresAt", effective.expiresAt());
			}
			hydratedList.add(copy);
			changed = true;
		}
		if (!changed) {
			return data;
		}
		var nextData = new LinkedHashMap<>(data);
		nextData.put("pendingWriteActions", hydratedList);
		return nextData;
	}

	private static AgentPendingWriteActionRow foldExpiredPendingWriteAction(AgentPendingWriteActionRow row, Instant now) {
		if ("PENDING".equals(row.status()) && row.expiresAt() != null && !row.expiresAt().isAfter(now)) {
			return new AgentPendingWriteActionRow(
					row.id(),
					row.organizationId(),
					row.memberId(),
					row.userId(),
					row.conversationId(),
					row.toolName(),
					row.title(),
					row.summary(),
					row.riskLevel(),
					row.arguments(),
					row.preview(),
					"FAILED",
					"该待确认写入操作已过期，请重新向 Agent 发起",
					row.createdAt(),
					row.decidedAt(),
					row.expiresAt());
		}
		return row;
	}

	private static UUID tryParseUuid(String raw) {
		if (!StringUtils.hasText(raw)) {
			return null;
		}
		try {
			return UUID.fromString(raw.trim());
		}
		catch (IllegalArgumentException ex) {
			return null;
		}
	}

	private String toJson(List<AssistantToolTrace> traces) {
		return objectMapper.writeValueAsString(traces == null ? List.of() : traces);
	}

	private List<AssistantToolTrace> parseToolTraces(String json) {
		if (!StringUtils.hasText(json)) {
			return List.of();
		}
		try {
			return objectMapper.readValue(json, TOOL_TRACE_LIST_TYPE);
		}
		catch (RuntimeException exception) {
			return List.of(new AssistantToolTrace("assistant.history.parse", "FAILED", "历史工具轨迹解析失败"));
		}
	}

	private AssistantChatResponse reply(String content, String reasoningSummary, List<AssistantToolTrace> traces, Map<String, Object> data) {
		return new AssistantChatResponse(null, null, "assistant", content, reasoningSummary,
				traces.stream().filter(trace -> !trace.status().equals("RUNNING")).toList(), data, clock.instant());
	}

	private void validateModeQuotaBeforeStart(AuthPrincipal principal, String mode, String requestedModel) {
		if ("AGENT".equals(mode)) {
			try {
				resolveAgentModel(principal, requestedModel);
			}
			catch (AiModelNotConfiguredException ignored) {
				// 允许在路由阶段返回清晰的未配置模型提示，保持既有降级体验。
			}
			return;
		}
		aiModelService.requireAvailableTokenQuota(principal.organizationId(), principal.memberId());
	}

	private AiModelService.ResolvedAgentModel resolveAgentModel(AuthPrincipal principal, String requestedModel) {
		var resolved = aiModelService.resolveAgentRuntimeConfiguration(
				principal.organizationId(), principal.memberId(), requestedModel);
		if (resolved != null) {
			return resolved;
		}
		var fallback = aiModelService.requireAgentRuntimeConfiguration(principal.organizationId(), principal.memberId());
		if (fallback == null) {
			throw new AiModelNotConfiguredException("请先在设置中配置 AI 模型 API Key。");
		}
		return new AiModelService.ResolvedAgentModel(fallback, !"QWEN".equalsIgnoreCase(fallback.provider()));
	}

	private void recordAssistantModelCall(
			AuthPrincipal principal,
			String mode,
			boolean independentAgentChannel,
			String provider,
			String configuredModel,
			String responseModel,
			String providerRequestId,
			ModelUsage usage,
			java.time.Instant startedAt,
			java.time.Instant completedAt,
			String userMessage,
			String verifiedResult,
			String output) {
		try {
			var inputSnapshot = new LinkedHashMap<String, Object>();
			inputSnapshot.put("channel", "AGENT".equals(mode) ? "AGENT_WORKSPACE" : "MCP_ASSISTANT");
			inputSnapshot.put("mode", mode);
			inputSnapshot.put("independentAgentChannel", independentAgentChannel);
			inputSnapshot.put("userMessageChars", userMessage == null ? 0 : userMessage.length());
			inputSnapshot.put("verifiedResultChars", verifiedResult == null ? 0 : verifiedResult.length());
			modelCallRecorder.record(new ModelCallRecordRequest(
					principal.organizationId(),
					principal.memberId(),
					null,
					null,
					null,
					"SUMMARY",
					StringUtils.hasText(provider) ? provider : "QWEN",
					StringUtils.hasText(responseModel) ? responseModel : configuredModel,
					providerRequestId,
					"mcp-assistant-summary-v1",
					null,
					"SUCCEEDED",
					1,
					usage,
					Math.max(0, completedAt.toEpochMilli() - startedAt.toEpochMilli()),
					sha256(userMessage + "\n\n" + verifiedResult),
					sha256(output == null ? "" : output),
					inputSnapshot,
					Map.of("outputChars", output == null ? 0 : output.length()),
					null,
					null,
					startedAt,
					completedAt));
		}
		catch (RuntimeException exception) {
			LOGGER.warn("Failed to record model usage for assistant summary", exception);
		}
	}

	private static Map<String, Object> usageSnapshot(ModelUsage usage) {
		var snapshot = new LinkedHashMap<String, Object>();
		snapshot.put("promptTokens", usage.promptTokens());
		snapshot.put("completionTokens", usage.completionTokens());
		snapshot.put("totalTokens", usage.totalTokens());
		snapshot.put("cachedInputTokens", usage.cachedInputTokens());
		return snapshot;
	}

	private static String normalizeChannel(String channel) {
		return "DESKTOP".equals(channel) ? "DESKTOP" : "WEB";
	}

	private static String titleFrom(String message) {
		var text = message == null ? "新的自动化会话" : message.strip().replaceAll("\\s+", " ");
		if (!StringUtils.hasText(text)) {
			return "新的自动化会话";
		}
		return text.length() <= 36 ? text : text.substring(0, 36) + "…";
	}

	private static Map<String, Object> compactMap(Object... values) {
		var map = new LinkedHashMap<String, Object>();
		for (var index = 0; index < values.length - 1; index += 2) {
			var key = values[index];
			var value = values[index + 1];
			if (key != null && value != null) {
				map.put(key.toString(), value);
			}
		}
		return map;
	}

	private static String sha256(String value) {
		try {
			var digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
			return HexFormat.of().formatHex(digest);
		}
		catch (NoSuchAlgorithmException exception) {
			throw new IllegalStateException("SHA-256 算法不可用", exception);
		}
	}

	private record AttachmentContext(List<UUID> ids, List<Map<String, Object>> preview) {

		static AttachmentContext empty() {
			return new AttachmentContext(List.of(), List.of());
		}

		boolean isEmpty() {
			return ids.isEmpty();
		}

		Map<String, Object> data() {
			if (isEmpty()) {
				return Map.of();
			}
			return Map.of("attachments", preview);
		}
	}

	private record ImportCommand(String customerName, String content, boolean createCustomer) {
	}

	private record DocumentSendCommand(String customerName, String documentType) {
	}

	private record CustomerDraft(
			String name,
			String website,
			String industry,
			String employeeRange,
			String contactName,
			String contactEmail,
			String contactPhone) {
	}

	private record AgentToolOutcome(
			String summary,
			Map<String, Object> output,
			Map<String, Object> extraData,
			boolean terminalAfterSuccess) {
	}

	private AgentToolOutcome toolSearchCustomers(AuthPrincipal principal, String keyword) {
		var query = StringUtils.hasText(keyword) ? keyword.strip() : "";
		var page = customerService.findCustomers(principal, query, null, null, 0, 20);
		var rows = page == null || page.getRecords() == null ? List.<CustomerResponse>of() : page.getRecords();
		var items = rows.stream()
				.map(c -> compactMap(
						"id", c.id(),
						"name", c.name(),
						"industry", c.industry(),
						"stage", c.stage() == null ? null : c.stage().name(),
						"score", c.score(),
						"ownerName", c.ownerName(),
						"contactName", c.primaryContact() == null ? null : c.primaryContact().name(),
						"contactEmail", c.primaryContact() == null ? null : c.primaryContact().email()))
				.toList();
		return new AgentToolOutcome(
				"找到 " + items.size() + " 位匹配客户",
				Map.of("count", items.size(), "total", page == null ? items.size() : page.getTotal(), "customers", items),
				items.size() == 1 ? Map.of("customerId", rows.get(0).id(), "customerName", rows.get(0).name()) : Map.of(),
				false);
	}

	private AgentToolOutcome toolListProducts(AuthPrincipal principal, Map<String, Object> arguments) {
		if (catalogService == null) {
			return new AgentToolOutcome("产品目录服务未启用", Map.of("products", List.of()), Map.of(), false);
		}
		var keyword = stringArgument(arguments, "keyword");
		var query = StringUtils.hasText(keyword) ? keyword : "";
		Boolean activeFilter = arguments != null && arguments.containsKey("activeOnly")
				? (booleanArgument(arguments, "activeOnly") ? Boolean.TRUE : null)
				: Boolean.TRUE;
		var page = catalogService.products(principal, query, activeFilter, 0, 50);
		var rows = page == null || page.getRecords() == null
				? List.<com.yourcompany.salesagent.commercial.infrastructure.ProductRow>of()
				: page.getRecords();
		var items = rows.stream()
				.map(p -> compactMap(
						"id", p.getId(),
						"sku", p.getSku(),
						"name", p.getName(),
						"unit", p.getUnit(),
						"listPrice", p.getListPrice(),
						"taxRate", p.getTaxRate(),
						"active", p.isActive(),
						"description", truncateText(p.getDescription(), 200)))
				.toList();
		long total = page == null ? items.size() : page.getTotal();
		return new AgentToolOutcome(
				"查询系统产品目录完成，共 " + total + " 个产品（当前展示 " + items.size() + " 个）",
				Map.of("count", items.size(), "total", total, "products", items),
				Map.of(),
				false);
	}

	private AgentToolOutcome toolGetCatalogSettings(AuthPrincipal principal) {
		if (catalogService == null) {
			return new AgentToolOutcome("产品目录设置服务未启用", Map.of(), Map.of(), false);
		}
		var settings = catalogService.catalogSettings(principal);
		var rule = settings.codeRule();
		var activeUnits = settings.units() == null ? List.<Map<String, Object>>of() : settings.units().stream()
				.filter(u -> u.isActive())
				.map(u -> compactMap("code", u.getCode(), "name", u.getName(), "symbol", u.getSymbol(), "isDefault", u.getIsDefault()))
				.toList();
		var out = new LinkedHashMap<String, Object>();
		out.put("codeRule", compactMap(
				"enabled", rule.enabled(),
				"prefix", rule.prefix(),
				"dateFormat", rule.dateFormat(),
				"separator", rule.separator(),
				"sequenceLength", rule.sequenceLength(),
				"nextSequence", rule.nextSequence(),
				"allowManualOverride", rule.allowManualOverride(),
				"preview", rule.preview()));
		out.put("activeUnits", activeUnits);
		return new AgentToolOutcome(
				"已读取产品编码规则（" + (rule.enabled() ? "已启用自动编码，下一预览 " + rule.preview() : "未启用自动编码") + "）与 " + activeUnits.size() + " 个可用计量单位",
				out,
				Map.of(),
				false);
	}

	private AgentToolOutcome toolListPriceBooks(AuthPrincipal principal, Map<String, Object> arguments) {
		if (catalogService == null) {
			return new AgentToolOutcome("价格表服务未启用", Map.of("priceBooks", List.of()), Map.of(), false);
		}
		boolean includeEntries = booleanArgument(arguments, "includeEntries");
		var books = catalogService.books(principal);
		var rows = books == null ? List.<com.yourcompany.salesagent.commercial.infrastructure.PriceBookRow>of() : books;
		var items = rows.stream()
				.limit(20)
				.map(b -> {
					var entryMap = compactMap(
							"id", b.getId(),
							"name", b.getName(),
							"validFrom", b.getValidFrom(),
							"validUntil", b.getValidUntil(),
							"active", b.isActive());
					if (includeEntries) {
						var detail = catalogService.book(principal, b.getId());
						var entries = detail == null || detail.entries() == null ? List.of() : detail.entries().stream()
								.limit(30)
								.map(e -> compactMap("sku", e.getSku(), "productName", e.getProductName(), "unitPrice", e.getUnitPrice()))
								.toList();
						entryMap.put("entries", entries);
					}
					return entryMap;
				})
				.toList();
		return new AgentToolOutcome(
				"查询系统价格表完成，共 " + items.size() + " 张价格表",
				Map.of("count", items.size(), "priceBooks", items),
				Map.of(),
				false);
	}

	private AgentToolOutcome toolListLeads(AuthPrincipal principal, Map<String, Object> arguments) {
		if (leadService == null) {
			return new AgentToolOutcome("销售线索服务未启用", Map.of("leads", List.of()), Map.of(), false);
		}
		var keyword = stringArgument(arguments, "keyword");
		var rawStatus = stringArgument(arguments, "status");
		LeadStatus status = null;
		if (StringUtils.hasText(rawStatus)) {
			try {
				status = LeadStatus.valueOf(rawStatus.toUpperCase(java.util.Locale.ROOT));
			}
			catch (IllegalArgumentException ignored) {
				status = null;
			}
		}
		var page = leadService.findLeads(principal, keyword == null ? "" : keyword, status, 0, 20);
		var metrics = leadService.metrics(principal);
		var items = page == null || page.getRecords() == null
				? List.<Map<String, Object>>of()
				: page.getRecords().stream()
						.map(l -> compactMap(
								"id", l.id(),
								"company", l.company(),
								"industry", l.industry(),
								"contactName", l.contactName(),
								"contactEmail", l.contactEmail(),
								"status", l.status() == null ? null : l.status().name(),
								"source", l.source() == null ? null : l.source().name(),
								"ownerName", l.ownerName(),
								"score", l.score(),
								"nextAction", l.nextAction()))
						.toList();
		long total = page == null ? items.size() : page.getTotal();
		var out = new LinkedHashMap<String, Object>();
		out.put("count", items.size());
		out.put("total", total);
		if (metrics != null) {
			out.put("metrics", compactMap(
					"pending", metrics.pending(),
					"qualified", metrics.qualified(),
					"unassigned", metrics.unassigned(),
					"averageScore", metrics.averageScore()));
		}
		out.put("leads", items);
		return new AgentToolOutcome("查询系统销售线索完成，共 " + total + " 条", out, Map.of(), false);
	}

	private AgentToolOutcome toolListContracts(AuthPrincipal principal, Map<String, Object> arguments) {
		if (contractService == null) {
			return new AgentToolOutcome("合同服务未启用", Map.of("contracts", List.of()), Map.of(), false);
		}
		var keyword = stringArgument(arguments, "keyword");
		var rawStatus = stringArgument(arguments, "status");
		var status = rawStatus != null && List.of("DRAFT", "SIGNED", "COMPLETED", "CANCELLED").contains(rawStatus.toUpperCase(java.util.Locale.ROOT))
				? rawStatus.toUpperCase(java.util.Locale.ROOT)
				: "";
		var page = contractService.list(principal, keyword == null ? "" : keyword, status, 0, 20);
		var items = page == null || page.getRecords() == null
				? List.<Map<String, Object>>of()
				: page.getRecords().stream()
						.map(c -> compactMap(
								"id", c.getId(),
								"number", c.getNumber(),
								"name", c.getName(),
								"customerName", c.getCustomerName(),
								"status", c.getStatus(),
								"total", c.getTotal(),
								"paid", c.getPaid(),
								"startsOn", c.getStartsOn(),
								"endsOn", c.getEndsOn()))
						.toList();
		long total = page == null ? items.size() : page.getTotal();
		return new AgentToolOutcome(
				"查询系统合同完成，共 " + total + " 份合同",
				Map.of("count", items.size(), "total", total, "contracts", items),
				Map.of(),
				false);
	}

	private AgentToolOutcome toolListReceivables(AuthPrincipal principal, Map<String, Object> arguments) {
		if (contractService == null) {
			return new AgentToolOutcome("应收回款服务未启用", Map.of("receivables", List.of()), Map.of(), false);
		}
		boolean overdueOnly = booleanArgument(arguments, "overdueOnly");
		var page = contractService.receivables(principal, overdueOnly, 0, 20);
		var items = page == null || page.getRecords() == null
				? List.<Map<String, Object>>of()
				: page.getRecords().stream()
						.map(r -> compactMap(
								"id", r.getId(),
								"contractNumber", r.getContractNumber(),
								"customerName", r.getCustomerName(),
								"name", r.getName(),
								"amount", r.getAmount(),
								"paid", r.getPaid(),
								"dueOn", r.getDueOn(),
								"status", r.getStatus()))
						.toList();
		long total = page == null ? items.size() : page.getTotal();
		return new AgentToolOutcome(
				"查询系统" + (overdueOnly ? "逾期" : "应收") + "回款计划完成，共 " + total + " 期",
				Map.of("count", items.size(), "total", total, "overdueOnly", overdueOnly, "receivables", items),
				Map.of(),
				false);
	}

	private AgentToolOutcome toolCommercialMetrics(AuthPrincipal principal) {
		if (contractService == null) {
			return new AgentToolOutcome("商业统计服务未启用", Map.of(), Map.of(), false);
		}
		var m = contractService.metrics(principal);
		var data = m == null ? Map.<String, Object>of() : compactMap(
				"draftQuotes", m.getDraftQuotes(),
				"awaitingCustomer", m.getAwaitingCustomer(),
				"signedAmount", m.getSignedAmount(),
				"receivable", m.getReceivable(),
				"overdueAmount", m.getOverdueAmount());
		return new AgentToolOutcome("已读取当前团队商业指标汇总", data, Map.of(), false);
	}

	@Transactional(readOnly = true)
	public AgentPendingWriteActionResponse getPendingWriteAction(AuthPrincipal principal, UUID actionId) {
		var row = requireAccessibleWriteAction(principal, actionId);
		return AgentPendingWriteActionResponse.from(foldExpiredPendingWriteAction(row, clock.instant()));
	}

	@Transactional
	public AgentPendingWriteActionResponse approvePendingWriteAction(AuthPrincipal principal, UUID actionId) {
		requireAgentWriter(principal);
		var row = requireAccessibleWriteAction(principal, actionId);
		if (!"PENDING".equals(row.status())) {
			throw new ResponseStatusException(HttpStatus.CONFLICT, "该写入操作已处理，当前状态：" + row.status());
		}
		var now = clock.instant();
		if (row.expiresAt() != null && !row.expiresAt().isAfter(now)) {
			conversationMapper.decidePendingWriteAction(principal.organizationId(), actionId, "FAILED", "该待确认写入操作已过期，请重新向 Agent 发起", now);
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "该待确认写入操作已过期，请重新向 Agent 发起");
		}
		try {
			var resultSummary = executeApprovedWriteAction(principal, row);
			if (conversationMapper.decidePendingWriteAction(principal.organizationId(), actionId, "APPROVED", resultSummary, now) != 1) {
				throw new ResponseStatusException(HttpStatus.CONFLICT, "该写入操作已被其他请求处理");
			}
			var updated = conversationMapper.selectPendingWriteAction(principal.organizationId(), actionId);
			return AgentPendingWriteActionResponse.from(updated != null ? updated : row);
		}
		catch (ResponseStatusException exception) {
			throw exception;
		}
		catch (RuntimeException exception) {
			var reason = StringUtils.hasText(exception.getMessage()) ? exception.getMessage() : "写入执行失败";
			conversationMapper.decidePendingWriteAction(principal.organizationId(), actionId, "FAILED", reason, now);
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, reason, exception);
		}
	}

	@Transactional
	public AgentPendingWriteActionResponse rejectPendingWriteAction(AuthPrincipal principal, UUID actionId) {
		var row = requireAccessibleWriteAction(principal, actionId);
		if (!"PENDING".equals(row.status())) {
			throw new ResponseStatusException(HttpStatus.CONFLICT, "该写入操作已处理，当前状态：" + row.status());
		}
		var now = clock.instant();
		if (conversationMapper.decidePendingWriteAction(principal.organizationId(), actionId, "REJECTED", "用户已人工拒绝写入，未修改系统数据", now) != 1) {
			throw new ResponseStatusException(HttpStatus.CONFLICT, "该写入操作已被其他请求处理");
		}
		var updated = conversationMapper.selectPendingWriteAction(principal.organizationId(), actionId);
		return AgentPendingWriteActionResponse.from(updated != null ? updated : row);
	}

	private AgentPendingWriteActionRow requireAccessibleWriteAction(AuthPrincipal principal, UUID actionId) {
		var row = conversationMapper.selectPendingWriteAction(principal.organizationId(), actionId);
		if (row == null) {
			throw new ResponseStatusException(HttpStatus.NOT_FOUND, "未找到对应的待确认写入操作");
		}
		boolean isAdmin = "OWNER".equalsIgnoreCase(principal.role()) || "ADMIN".equalsIgnoreCase(principal.role());
		if (!isAdmin && !Objects.equals(principal.userId(), row.userId()) && !Objects.equals(principal.memberId(), row.memberId())) {
			throw new AccessDeniedException("仅发起人或团队管理员可审核该写入操作");
		}
		return row;
	}

	private String executeApprovedWriteAction(AuthPrincipal principal, AgentPendingWriteActionRow row) {
		var args = row.arguments() == null ? Map.<String, Object>of() : row.arguments();
		return switch (row.toolName()) {
			case "product.batch_create" -> executeApprovedBatchCreateProducts(principal, args);
			case "product.update" -> executeApprovedUpdateProduct(principal, args);
			case "price_book.create" -> executeApprovedCreatePriceBook(principal, args);
			case "lead.create" -> executeApprovedCreateLead(principal, args);
			case "lead.convert" -> executeApprovedConvertLead(principal, args);
			case "customer.create" -> createCustomer(principal, customerDraft(args), new ArrayList<>()).content();
			case "customer.update" -> executeApprovedUpdateCustomer(principal, args);
			case "opportunity.create" -> toolCreateOpportunity(principal, args).summary();
			case "opportunity.update_stage" -> executeApprovedUpdateOpportunityStage(principal, args);
			case "quote.create" -> executeApprovedCreateQuote(principal, args);
			case "follow_up.create" -> toolCreateFollowUp(principal, args).summary();
			case "follow_up.complete" -> executeApprovedCompleteFollowUp(principal, args);
			case "interaction.chat_import" -> importChatAndRunAgent(principal, row.conversationId(), importCommand(args), new ArrayList<>(), AttachmentContext.empty()).content();
			case "agent.sales_follow_up.run" -> runAgent(principal, row.conversationId(), stringArgument(args, "customerName"), new ArrayList<>(), AttachmentContext.empty()).content();
			default -> throw new AssistantWorkflowException("不支持的写入操作类型：" + row.toolName());
		};
	}

	@SuppressWarnings("unchecked")
	private AgentToolOutcome proposeBatchCreateProducts(AuthPrincipal principal, UUID conversationId, Map<String, Object> arguments) {
		requireAgentManager(principal);
		if (catalogService == null) {
			throw new AssistantWorkflowException("产品目录服务暂不可用");
		}
		var rawItems = extractMapList(arguments, "items");
		if (rawItems.isEmpty() && StringUtils.hasText(stringArgument(arguments, "name"))) {
			rawItems = List.of(arguments);
		}
		if (rawItems.isEmpty() || rawItems.size() > 30) {
			throw new AssistantWorkflowException("新增产品请提供 1 ~ 30 条产品明细（items）");
		}

		boolean autoCodeEnabled = false;
		boolean lockAutoCode = false;
		String nextPreview = "";
		var disabledUnits = new java.util.HashSet<String>();
		String defaultUnit = "项";
		try {
			var settings = catalogService.catalogSettings(principal);
			if (settings != null && settings.codeRule() != null) {
				autoCodeEnabled = settings.codeRule().enabled();
				lockAutoCode = autoCodeEnabled && !settings.codeRule().allowManualOverride();
				nextPreview = settings.codeRule().preview();
			}
			if (settings != null && settings.units() != null) {
				for (var u : settings.units()) {
					if (!u.isActive()) disabledUnits.add(u.getName());
					else if (u.getIsDefault()) defaultUnit = u.getName();
				}
			}
		}
		catch (RuntimeException ignored) {
			// 允许单元测试未 mock catalogSettings 时继续按手工校验
		}

		var normalizedItems = new ArrayList<Map<String, Object>>(rawItems.size());
		var previewRows = new ArrayList<Map<String, Object>>(rawItems.size());
		for (int i = 0; i < rawItems.size(); i++) {
			var item = rawItems.get(i);
			var name = stringArgument(item, "name");
			if (!StringUtils.hasText(name)) {
				throw new AssistantWorkflowException("第 " + (i + 1) + " 项产品缺少产品名称（name）");
			}
			var unit = stringArgument(item, "unit");
			if (!StringUtils.hasText(unit)) unit = defaultUnit;
			if (disabledUnits.contains(unit)) {
				throw new AssistantWorkflowException("第 " + (i + 1) + " 项产品的计量单位「" + unit + "」已停用，请更换为已启用的单位");
			}
			var listPrice = parsePositiveDecimal(stringArgument(item, "listPrice"), "第 " + (i + 1) + " 项产品标准单价");
			var taxRateText = stringArgument(item, "taxRate");
			var taxRate = StringUtils.hasText(taxRateText)
					? parseRangeDecimal(taxRateText, BigDecimal.ZERO, new BigDecimal("100"), "第 " + (i + 1) + " 项产品税率")
					: new BigDecimal("6");
			boolean active = !item.containsKey("active") || booleanArgument(item, "active");
			var description = stringArgument(item, "description");
			var rawSku = stringArgument(item, "sku");
			String skuToSave = lockAutoCode ? "" : (rawSku == null ? "" : rawSku.toUpperCase(java.util.Locale.ROOT));
			if (skuToSave.isEmpty() && !autoCodeEnabled) {
				throw new AssistantWorkflowException("第 " + (i + 1) + " 项产品缺少产品编码（sku），请填写编码或先开启自动编码规则");
			}
			var savedItem = new LinkedHashMap<String, Object>();
			savedItem.put("sku", skuToSave);
			savedItem.put("name", name);
			savedItem.put("unit", unit);
			savedItem.put("listPrice", listPrice.toPlainString());
			savedItem.put("taxRate", taxRate.toPlainString());
			savedItem.put("active", active);
			savedItem.put("description", description == null ? "" : description);
			normalizedItems.add(savedItem);

			previewRows.add(compactMap(
					"产品名称", name,
					"产品编码", skuToSave.isEmpty() ? "保存时自动生成" : skuToSave,
					"计价单位", unit,
					"未税单价", "¥" + listPrice.toPlainString(),
					"税率", taxRate.stripTrailingZeros().toPlainString() + "%",
					"说明", truncateText(description, 60)));
		}

		var title = normalizedItems.size() == 1
				? "新增产品：" + normalizedItems.get(0).get("name")
				: "批量新增产品（共 " + normalizedItems.size() + " 项）";
		var preview = new LinkedHashMap<String, Object>();
		preview.put("操作类型", normalizedItems.size() == 1 ? "新增产品目录" : "批量新增产品目录");
		preview.put("新增数量", normalizedItems.size() + " 项");
		if (autoCodeEnabled && StringUtils.hasText(nextPreview)) {
			preview.put("编码规则", "自动顺序发号（起始预览：" + nextPreview + "）");
		}
		preview.put("明细清单", previewRows);

		return createPendingWriteOutcome(
				principal,
				conversationId,
				"product.batch_create",
				title,
				"拟向系统产品目录写入 " + normalizedItems.size() + " 项产品，请核对下方明细后决定是否确认写入。",
				"HIGH",
				Map.of("items", normalizedItems),
				preview);
	}

	private String executeApprovedBatchCreateProducts(AuthPrincipal principal, Map<String, Object> args) {
		requireAgentManager(principal);
		if (catalogService == null) throw new AssistantWorkflowException("产品目录服务暂不可用");
		var items = extractMapList(args, "items");
		if (items.isEmpty()) throw new AssistantWorkflowException("缺少待写入产品明细");
		var createdLabels = new ArrayList<String>(items.size());
		for (var item : items) {
			var req = new CatalogRequests.Product(
					stringArgument(item, "sku"),
					stringArgument(item, "name"),
					stringArgument(item, "unit"),
					new BigDecimal(stringArgument(item, "listPrice")),
					new BigDecimal(stringArgument(item, "taxRate")),
					!item.containsKey("active") || booleanArgument(item, "active"),
					stringArgument(item, "description") == null ? "" : stringArgument(item, "description"),
					null);
			var saved = catalogService.saveProduct(principal, null, req);
			createdLabels.add(saved.getSku() + "（" + saved.getName() + "）");
		}
		return "已成功写入 " + createdLabels.size() + " 项产品：" + String.join("、", createdLabels);
	}

	private AgentToolOutcome proposeUpdateProduct(AuthPrincipal principal, UUID conversationId, Map<String, Object> arguments) {
		requireAgentManager(principal);
		if (catalogService == null) throw new AssistantWorkflowException("产品目录服务暂不可用");
		var skuOrName = stringArgument(arguments, "skuOrName");
		if (!StringUtils.hasText(skuOrName)) {
			throw new AssistantWorkflowException("修改产品需要提供 skuOrName（产品编码或名称）");
		}
		var existing = resolveProduct(principal, skuOrName);
		var nextName = StringUtils.hasText(stringArgument(arguments, "name")) ? stringArgument(arguments, "name") : existing.getName();
		var nextUnit = StringUtils.hasText(stringArgument(arguments, "unit")) ? stringArgument(arguments, "unit") : existing.getUnit();
		var nextPrice = StringUtils.hasText(stringArgument(arguments, "listPrice"))
				? parsePositiveDecimal(stringArgument(arguments, "listPrice"), "标准单价")
				: existing.getListPrice();
		var nextTax = StringUtils.hasText(stringArgument(arguments, "taxRate"))
				? parseRangeDecimal(stringArgument(arguments, "taxRate"), BigDecimal.ZERO, new BigDecimal("100"), "税率")
				: existing.getTaxRate();
		boolean nextActive = arguments.containsKey("active") ? booleanArgument(arguments, "active") : existing.isActive();
		var nextDesc = arguments.containsKey("description")
				? (stringArgument(arguments, "description") == null ? "" : stringArgument(arguments, "description"))
				: (existing.getDescription() == null ? "" : existing.getDescription());

		var storedArgs = new LinkedHashMap<String, Object>();
		storedArgs.put("productId", existing.getId().toString());
		storedArgs.put("sku", existing.getSku());
		storedArgs.put("name", nextName);
		storedArgs.put("unit", nextUnit);
		storedArgs.put("listPrice", nextPrice.toPlainString());
		storedArgs.put("taxRate", nextTax.toPlainString());
		storedArgs.put("active", nextActive);
		storedArgs.put("description", nextDesc);

		var preview = compactMap(
				"操作类型", "修改产品信息",
				"产品编码", existing.getSku(),
				"产品名称", nextName,
				"计价单位", nextUnit,
				"未税标准单价", "¥" + existing.getListPrice() + " → ¥" + nextPrice.toPlainString(),
				"税率", existing.getTaxRate() + "% → " + nextTax.toPlainString() + "%",
				"状态", nextActive ? "已启用" : "已停用",
				"产品说明", truncateText(nextDesc, 160));
		return createPendingWriteOutcome(
				principal,
				conversationId,
				"product.update",
				"修改产品：" + existing.getSku() + " · " + nextName,
				"拟更新产品「" + existing.getName() + "（" + existing.getSku() + "）」的配置，请核对变更后确认。",
				"HIGH",
				storedArgs,
				preview);
	}

	private String executeApprovedUpdateProduct(AuthPrincipal principal, Map<String, Object> args) {
		requireAgentManager(principal);
		if (catalogService == null) throw new AssistantWorkflowException("产品目录服务暂不可用");
		var productId = UUID.fromString(stringArgument(args, "productId"));
		var fresh = catalogService.product(principal, productId);
		var req = new CatalogRequests.Product(
				fresh.getSku(),
				stringArgument(args, "name"),
				stringArgument(args, "unit"),
				new BigDecimal(stringArgument(args, "listPrice")),
				new BigDecimal(stringArgument(args, "taxRate")),
				booleanArgument(args, "active"),
				stringArgument(args, "description") == null ? "" : stringArgument(args, "description"),
				fresh.getVersion());
		var saved = catalogService.saveProduct(principal, productId, req);
		return "已更新产品「" + saved.getSku() + " · " + saved.getName() + "」（未税单价 ¥" + saved.getListPrice() + "，状态：" + (saved.isActive() ? "已启用" : "已停用") + "）";
	}

	private AgentToolOutcome proposeCreatePriceBook(AuthPrincipal principal, UUID conversationId, Map<String, Object> arguments) {
		requireAgentManager(principal);
		if (catalogService == null) throw new AssistantWorkflowException("价格表服务暂不可用");
		var name = stringArgument(arguments, "name");
		var validFromText = stringArgument(arguments, "validFrom");
		var validUntilText = stringArgument(arguments, "validUntil");
		var rawEntries = extractMapList(arguments, "entries");
		if (!StringUtils.hasText(name) || !StringUtils.hasText(validFromText) || !StringUtils.hasText(validUntilText) || rawEntries.isEmpty()) {
			throw new AssistantWorkflowException("新建价格表需要提供 name、validFrom、validUntil 与 entries");
		}
		LocalDate validFrom;
		LocalDate validUntil;
		try {
			validFrom = LocalDate.parse(validFromText);
			validUntil = LocalDate.parse(validUntilText);
		}
		catch (RuntimeException e) {
			throw new AssistantWorkflowException("价格表日期格式需为 YYYY-MM-DD");
		}
		if (validUntil.isBefore(validFrom)) {
			throw new AssistantWorkflowException("价格表结束日期不能早于开始日期");
		}
		boolean active = !arguments.containsKey("active") || booleanArgument(arguments, "active");
		var storedEntries = new ArrayList<Map<String, Object>>(rawEntries.size());
		var previewRows = new ArrayList<Map<String, Object>>(rawEntries.size());
		var seenProductIds = new java.util.HashSet<UUID>();
		for (int i = 0; i < rawEntries.size(); i++) {
			var entry = rawEntries.get(i);
			var key = stringArgument(entry, "skuOrName");
			if (!StringUtils.hasText(key)) key = stringArgument(entry, "sku");
			if (!StringUtils.hasText(key)) key = stringArgument(entry, "productName");
			if (!StringUtils.hasText(key)) throw new AssistantWorkflowException("第 " + (i + 1) + " 条协议价缺少产品标识（skuOrName）");
			var product = resolveProduct(principal, key);
			if (!seenProductIds.add(product.getId())) {
				throw new AssistantWorkflowException("价格表中不能重复添加产品：" + product.getName());
			}
			var unitPrice = parsePositiveDecimal(stringArgument(entry, "unitPrice"), "第 " + (i + 1) + " 条协议单价");
			storedEntries.add(Map.of("productId", product.getId().toString(), "unitPrice", unitPrice.toPlainString()));
			previewRows.add(compactMap("产品编码", product.getSku(), "产品名称", product.getName(), "标准单价", "¥" + product.getListPrice(), "协议单价", "¥" + unitPrice.toPlainString()));
		}

		var storedArgs = new LinkedHashMap<String, Object>();
		storedArgs.put("name", name);
		storedArgs.put("validFrom", validFrom.toString());
		storedArgs.put("validUntil", validUntil.toString());
		storedArgs.put("active", active);
		storedArgs.put("entries", storedEntries);

		var preview = new LinkedHashMap<String, Object>();
		preview.put("操作类型", "新建价格表");
		preview.put("价格表名称", name);
		preview.put("生效区间", validFrom + " 至 " + validUntil);
		preview.put("状态", active ? "已启用" : "已停用");
		preview.put("协议价明细", previewRows);

		return createPendingWriteOutcome(
				principal,
				conversationId,
				"price_book.create",
				"新建价格表：" + name,
				"拟新建价格表「" + name + "」（含 " + storedEntries.size() + " 项产品协议价），等待人工审核确认。",
				"HIGH",
				storedArgs,
				preview);
	}

	private String executeApprovedCreatePriceBook(AuthPrincipal principal, Map<String, Object> args) {
		requireAgentManager(principal);
		if (catalogService == null) throw new AssistantWorkflowException("价格表服务暂不可用");
		var rawEntries = extractMapList(args, "entries");
		var entries = rawEntries.stream()
				.map(e -> new CatalogRequests.PriceEntry(UUID.fromString(stringArgument(e, "productId")), new BigDecimal(stringArgument(e, "unitPrice"))))
				.toList();
		var req = new CatalogRequests.PriceBook(
				stringArgument(args, "name"),
				LocalDate.parse(stringArgument(args, "validFrom")),
				LocalDate.parse(stringArgument(args, "validUntil")),
				booleanArgument(args, "active"),
				entries,
				null);
		var saved = catalogService.saveBook(principal, null, req);
		return "已成功新建价格表「" + saved.book().getName() + "」（共 " + saved.entries().size() + " 项协议价）";
	}

	private AgentToolOutcome proposeCreateLead(AuthPrincipal principal, UUID conversationId, Map<String, Object> arguments) {
		requireAgentWriter(principal);
		if (leadService == null) throw new AssistantWorkflowException("销售线索服务暂不可用");
		var company = stringArgument(arguments, "company");
		var contactName = stringArgument(arguments, "contactName");
		if (!StringUtils.hasText(company) || !StringUtils.hasText(contactName)) {
			throw new AssistantWorkflowException("新建销售线索需要提供 company 和 contactName");
		}
		var source = parseCustomerSource(stringArgument(arguments, "source"));
		var preview = compactMap(
				"操作类型", "新建销售线索",
				"公司名称", company,
				"行业", stringArgument(arguments, "industry"),
				"联系人", contactName,
				"职位", stringArgument(arguments, "contactTitle"),
				"联系邮箱", stringArgument(arguments, "contactEmail"),
				"联系电话", stringArgument(arguments, "contactPhone"),
				"来源", source.name(),
				"下一步", stringArgument(arguments, "nextAction"));
		return createPendingWriteOutcome(
				principal,
				conversationId,
				"lead.create",
				"新建线索：" + company,
				"拟在系统中新增销售线索「" + company + "」（联系人：" + contactName + "），等待人工审核确认。",
				"MEDIUM",
				arguments,
				preview);
	}

	private String executeApprovedCreateLead(AuthPrincipal principal, Map<String, Object> args) {
		requireAgentWriter(principal);
		if (leadService == null) throw new AssistantWorkflowException("销售线索服务暂不可用");
		var req = new LeadUpsertRequest(
				stringArgument(args, "company"),
				stringArgument(args, "industry"),
				stringArgument(args, "contactName"),
				stringArgument(args, "contactEmail"),
				stringArgument(args, "contactPhone"),
				stringArgument(args, "contactTitle"),
				parseCustomerSource(stringArgument(args, "source")),
				LeadStatus.NEW,
				principal.memberId(),
				60,
				stringArgument(args, "nextAction"),
				null);
		var created = leadService.createLead(principal, req);
		return "已成功新建销售线索「" + created.company() + "」（联系人：" + created.contactName() + "）";
	}

	private AgentToolOutcome proposeConvertLead(AuthPrincipal principal, UUID conversationId, Map<String, Object> arguments) {
		requireAgentWriter(principal);
		if (leadService == null) throw new AssistantWorkflowException("销售线索服务暂不可用");
		var company = stringArgument(arguments, "company");
		var oppName = stringArgument(arguments, "opportunityName");
		var amountText = stringArgument(arguments, "amount");
		if (!StringUtils.hasText(company) || !StringUtils.hasText(oppName) || !StringUtils.hasText(amountText)) {
			throw new AssistantWorkflowException("线索转化需要提供 company、opportunityName 和 amount");
		}
		var lead = resolveConvertibleLead(principal, company);
		var amount = parseRangeDecimal(amountText, BigDecimal.ZERO, new BigDecimal("999999999.99"), "预计金额");
		var closeDateText = stringArgument(arguments, "expectedCloseDate");
		LocalDate closeDate = null;
		if (StringUtils.hasText(closeDateText)) {
			try {
				closeDate = LocalDate.parse(closeDateText);
			}
			catch (RuntimeException e) {
				throw new AssistantWorkflowException("预计成交日格式需为 YYYY-MM-DD");
			}
		}
		var storedArgs = new LinkedHashMap<String, Object>();
		storedArgs.put("leadId", lead.id().toString());
		storedArgs.put("company", lead.company());
		storedArgs.put("opportunityName", oppName);
		storedArgs.put("amount", amount.toPlainString());
		if (closeDate != null) storedArgs.put("expectedCloseDate", closeDate.toString());

		var preview = compactMap(
				"操作类型", "销售线索转化为客户与商机",
				"线索公司", lead.company(),
				"联系人", lead.contactName(),
				"新建商机名称", oppName,
				"预计金额（元）", "¥" + amount.toPlainString(),
				"预计成交日", closeDate == null ? "未指定" : closeDate.toString());
		return createPendingWriteOutcome(
				principal,
				conversationId,
				"lead.convert",
				"线索转化：" + lead.company() + " → " + oppName,
				"拟将线索「" + lead.company() + "」转为正式客户并创建商机「" + oppName + "」，等待人工审核确认。",
				"HIGH",
				storedArgs,
				preview);
	}

	private String executeApprovedConvertLead(AuthPrincipal principal, Map<String, Object> args) {
		requireAgentWriter(principal);
		if (leadService == null) throw new AssistantWorkflowException("销售线索服务暂不可用");
		var leadId = UUID.fromString(stringArgument(args, "leadId"));
		var lead = leadService.findLead(principal, leadId);
		if (lead.ownerMemberId() == null) {
			leadService.assign(principal, leadId, new LeadAssignRequest(principal.memberId()));
		}
		var closeDateText = stringArgument(args, "expectedCloseDate");
		LocalDate closeDate = StringUtils.hasText(closeDateText) ? LocalDate.parse(closeDateText) : null;
		leadService.convert(principal, leadId, new LeadConvertRequest(
				stringArgument(args, "opportunityName"),
				new BigDecimal(stringArgument(args, "amount")),
				closeDate));
		return "已成功将线索「" + lead.company() + "」转化为正式客户并创建商机「" + stringArgument(args, "opportunityName") + "」";
	}

	private AgentToolOutcome proposeUpdateCustomer(AuthPrincipal principal, UUID conversationId, Map<String, Object> arguments) {
		requireAgentWriter(principal);
		var customerName = stringArgument(arguments, "customerName");
		if (!StringUtils.hasText(customerName)) {
			throw new AssistantWorkflowException("更新客户需要提供 customerName");
		}
		var existing = resolveCustomer(principal, customerName);
		var rawStage = stringArgument(arguments, "stage");
		var nextStage = existing.stage() == null ? CustomerStage.LEAD : existing.stage();
		if (StringUtils.hasText(rawStage)) {
			try {
				nextStage = CustomerStage.valueOf(rawStage.toUpperCase(java.util.Locale.ROOT));
			}
			catch (IllegalArgumentException e) {
				throw new AssistantWorkflowException("不支持的客户阶段：" + rawStage);
			}
		}
		var storedArgs = new LinkedHashMap<String, Object>(arguments);
		storedArgs.put("customerId", existing.id().toString());
		storedArgs.put("stage", nextStage.name());

		var preview = compactMap(
				"操作类型", "更新客户档案",
				"客户名称", existing.name(),
				"客户阶段", (existing.stage() == null ? "LEAD" : existing.stage().name()) + " → " + nextStage.name(),
				"行业", StringUtils.hasText(stringArgument(arguments, "industry")) ? stringArgument(arguments, "industry") : existing.industry(),
				"规模", StringUtils.hasText(stringArgument(arguments, "employeeRange")) ? stringArgument(arguments, "employeeRange") : existing.employeeRange(),
				"官网", StringUtils.hasText(stringArgument(arguments, "website")) ? stringArgument(arguments, "website") : existing.website(),
				"下一步跟进", StringUtils.hasText(stringArgument(arguments, "nextAction")) ? stringArgument(arguments, "nextAction") : existing.nextAction(),
				"联系人", stringArgument(arguments, "contactName"),
				"联系邮箱", stringArgument(arguments, "contactEmail"),
				"联系电话", stringArgument(arguments, "contactPhone"));
		return createPendingWriteOutcome(
				principal,
				conversationId,
				"customer.update",
				"更新客户：" + existing.name(),
				"拟更新客户「" + existing.name() + "」的档案信息，等待人工审核确认。",
				"MEDIUM",
				storedArgs,
				preview);
	}

	private String executeApprovedUpdateCustomer(AuthPrincipal principal, Map<String, Object> args) {
		requireAgentWriter(principal);
		var customerId = UUID.fromString(stringArgument(args, "customerId"));
		var fresh = customerService.findCustomer(principal, customerId);
		var stage = StringUtils.hasText(stringArgument(args, "stage"))
				? CustomerStage.valueOf(stringArgument(args, "stage"))
				: fresh.stage();
		var updated = customerService.updateCustomer(principal, customerId, new CustomerUpsertRequest(
				fresh.name(),
				StringUtils.hasText(stringArgument(args, "website")) ? stringArgument(args, "website") : fresh.website(),
				StringUtils.hasText(stringArgument(args, "industry")) ? stringArgument(args, "industry") : fresh.industry(),
				StringUtils.hasText(stringArgument(args, "employeeRange")) ? stringArgument(args, "employeeRange") : fresh.employeeRange(),
				stage,
				fresh.status() == null ? CustomerStatus.ACTIVE : fresh.status(),
				fresh.source() == null ? CustomerSource.MANUAL : fresh.source(),
				fresh.ownerMemberId(),
				fresh.score(),
				fresh.estimatedValue(),
				StringUtils.hasText(stringArgument(args, "nextAction")) ? stringArgument(args, "nextAction") : fresh.nextAction(),
				fresh.nextFollowUpAt(),
				StringUtils.hasText(stringArgument(args, "contactName")) ? stringArgument(args, "contactName") : (fresh.primaryContact() == null ? null : fresh.primaryContact().name()),
				StringUtils.hasText(stringArgument(args, "contactEmail")) ? stringArgument(args, "contactEmail") : (fresh.primaryContact() == null ? null : fresh.primaryContact().email()),
				StringUtils.hasText(stringArgument(args, "contactPhone")) ? stringArgument(args, "contactPhone") : (fresh.primaryContact() == null ? null : fresh.primaryContact().phone())));
		return "已成功更新客户「" + updated.name() + "」（当前阶段：" + updated.stage().name() + "）";
	}

	private AgentToolOutcome proposeUpdateOpportunityStage(AuthPrincipal principal, UUID conversationId, Map<String, Object> arguments) {
		requireAgentWriter(principal);
		if (opportunityService == null) throw new AssistantWorkflowException("商机服务暂不可用");
		var rawStage = stringArgument(arguments, "stage");
		if (!StringUtils.hasText(rawStage)) {
			throw new AssistantWorkflowException("推进商机需要提供目标阶段（stage）");
		}
		OpportunityStage targetStage;
		try {
			targetStage = OpportunityStage.valueOf(rawStage.toUpperCase(java.util.Locale.ROOT));
		}
		catch (IllegalArgumentException e) {
			throw new AssistantWorkflowException("不支持的商机阶段：" + rawStage);
		}
		var reason = stringArgument(arguments, "reason");
		if (targetStage == OpportunityStage.LOST && !StringUtils.hasText(reason)) {
			throw new AssistantWorkflowException("将商机变更为输单（LOST）必须提供输单原因（reason）");
		}
		var opp = resolveOpenOpportunity(principal, stringArgument(arguments, "opportunityName"), stringArgument(arguments, "customerName"));
		if (opp.stage() == targetStage) {
			throw new AssistantWorkflowException("商机「" + opp.name() + "」已处于 " + targetStage.name() + " 阶段");
		}
		var storedArgs = new LinkedHashMap<String, Object>();
		storedArgs.put("opportunityId", opp.id().toString());
		storedArgs.put("stage", targetStage.name());
		if (StringUtils.hasText(reason)) storedArgs.put("reason", reason);

		var preview = compactMap(
				"操作类型", "推进商机阶段",
				"关联客户", opp.company(),
				"商机名称", opp.name(),
				"阶段变更", opp.stage().name() + " → " + targetStage.name(),
				"预计金额", opp.amount() == null ? "—" : "¥" + opp.amount(),
				"变更说明", reason);
		return createPendingWriteOutcome(
				principal,
				conversationId,
				"opportunity.update_stage",
				"推进商机：" + opp.name() + "（" + targetStage.name() + "）",
				"拟将客户「" + opp.company() + "」的商机「" + opp.name() + "」由 " + opp.stage().name() + " 变更为 " + targetStage.name() + "，等待人工审核确认。",
				targetStage == OpportunityStage.WON || targetStage == OpportunityStage.LOST ? "HIGH" : "MEDIUM",
				storedArgs,
				preview);
	}

	private String executeApprovedUpdateOpportunityStage(AuthPrincipal principal, Map<String, Object> args) {
		requireAgentWriter(principal);
		if (opportunityService == null) throw new AssistantWorkflowException("商机服务暂不可用");
		var oppId = UUID.fromString(stringArgument(args, "opportunityId"));
		var fresh = opportunityService.get(principal, oppId);
		var stage = OpportunityStage.valueOf(stringArgument(args, "stage"));
		var updated = opportunityService.changeStage(principal, oppId, new OpportunityStageRequest(stage, fresh.version(), stringArgument(args, "reason")));
		return "已将商机「" + updated.name() + "」推进至 " + updated.stage().name() + " 阶段（赢率 " + updated.probability() + "%）";
	}

	private AgentToolOutcome proposeCreateQuote(AuthPrincipal principal, UUID conversationId, Map<String, Object> arguments) {
		requireAgentWriter(principal);
		if (quoteService == null || catalogService == null || opportunityService == null) {
			throw new AssistantWorkflowException("报价单或产品目录服务暂不可用");
		}
		var title = stringArgument(arguments, "title");
		var rawLines = extractMapList(arguments, "lines");
		if (!StringUtils.hasText(title) || rawLines.isEmpty()) {
			throw new AssistantWorkflowException("创建报价单需要提供 title 和至少 1 条产品明细（lines）");
		}
		var opp = resolveOpenOpportunity(principal, stringArgument(arguments, "opportunityName"), stringArgument(arguments, "customerName"));
		UUID priceBookId = null;
		String priceBookName = "产品标准价";
		var requestedBookName = stringArgument(arguments, "priceBookName");
		if (StringUtils.hasText(requestedBookName)) {
			var matchedBook = catalogService.books(principal).stream()
					.filter(b -> b.getName().equalsIgnoreCase(requestedBookName) || b.getName().contains(requestedBookName))
					.findFirst()
					.orElseThrow(() -> new AssistantWorkflowException("未找到匹配的价格表：" + requestedBookName));
			priceBookId = matchedBook.getId();
			priceBookName = matchedBook.getName();
		}
		var validUntilText = stringArgument(arguments, "validUntil");
		LocalDate validUntil = LocalDate.ofInstant(clock.instant(), java.time.ZoneId.of("Asia/Shanghai")).plusDays(30);
		if (StringUtils.hasText(validUntilText)) {
			try {
				validUntil = LocalDate.parse(validUntilText);
			}
			catch (RuntimeException e) {
				throw new AssistantWorkflowException("报价有效期格式需为 YYYY-MM-DD");
			}
		}
		var terms = StringUtils.hasText(stringArgument(arguments, "terms"))
				? stringArgument(arguments, "terms")
				: "报价含税，具体交付范围与付款节点以双方签署合同为准。";

		var quoteLines = new ArrayList<QuoteRequests.Line>(rawLines.size());
		var storedLines = new ArrayList<Map<String, Object>>(rawLines.size());
		for (int i = 0; i < rawLines.size(); i++) {
			var item = rawLines.get(i);
			var key = stringArgument(item, "skuOrName");
			if (!StringUtils.hasText(key)) key = stringArgument(item, "sku");
			if (!StringUtils.hasText(key)) key = stringArgument(item, "productName");
			if (!StringUtils.hasText(key)) throw new AssistantWorkflowException("第 " + (i + 1) + " 行报价缺少产品标识（skuOrName）");
			var product = resolveProduct(principal, key);
			var qty = parseRangeDecimal(stringArgument(item, "quantity"), new BigDecimal("0.001"), new BigDecimal("1000000"), "第 " + (i + 1) + " 行数量");
			var discountText = stringArgument(item, "discountPercent");
			var discount = StringUtils.hasText(discountText)
					? parseRangeDecimal(discountText, BigDecimal.ZERO, new BigDecimal("99.99"), "第 " + (i + 1) + " 行折扣")
					: BigDecimal.ZERO;
			quoteLines.add(new QuoteRequests.Line(product.getId(), qty, discount));
			storedLines.add(Map.of(
					"productId", product.getId().toString(),
					"quantity", qty.toPlainString(),
					"discountPercent", discount.toPlainString()));
		}

		var upsert = new QuoteRequests.Upsert(opp.id(), title, priceBookId, validUntil, terms, quoteLines, null);
		var calculated = quoteService.preview(principal, upsert);
		var previewRows = calculated.lines().stream()
				.map(line -> compactMap(
						"产品", line.getSku() + " · " + line.getProductName(),
						"数量", line.getQuantity().stripTrailingZeros().toPlainString() + " " + line.getUnit(),
						"未税单价", "¥" + line.getUnitPrice(),
						"折扣", line.getDiscountPercent().stripTrailingZeros().toPlainString() + "%",
						"税率", line.getTaxRate().stripTrailingZeros().toPlainString() + "%",
						"含税小计", "¥" + line.getTotal()))
				.toList();

		var storedArgs = new LinkedHashMap<String, Object>();
		storedArgs.put("opportunityId", opp.id().toString());
		storedArgs.put("title", title);
		if (priceBookId != null) storedArgs.put("priceBookId", priceBookId.toString());
		storedArgs.put("validUntil", validUntil.toString());
		storedArgs.put("terms", terms);
		storedArgs.put("lines", storedLines);

		var preview = new LinkedHashMap<String, Object>();
		preview.put("操作类型", "创建报价单草稿");
		preview.put("关联客户 / 商机", opp.company() + " · " + opp.name());
		preview.put("报价标题", title);
		preview.put("价格来源", priceBookName);
		preview.put("有效期至", validUntil.toString());
		preview.put("未税合计 / 税额", "¥" + calculated.subtotal() + " / ¥" + calculated.tax());
		preview.put("含税总额", "¥" + calculated.total());
		preview.put("报价明细", previewRows);

		return createPendingWriteOutcome(
				principal,
				conversationId,
				"quote.create",
				"创建报价单：" + title,
				"拟为「" + opp.company() + "」创建报价单草稿（含税总额 ¥" + calculated.total() + "），请核对明细与金额后确认。",
				"HIGH",
				storedArgs,
				preview);
	}

	private String executeApprovedCreateQuote(AuthPrincipal principal, Map<String, Object> args) {
		requireAgentWriter(principal);
		if (quoteService == null) throw new AssistantWorkflowException("报价服务暂不可用");
		var rawLines = extractMapList(args, "lines");
		var lines = rawLines.stream()
				.map(e -> new QuoteRequests.Line(
						UUID.fromString(stringArgument(e, "productId")),
						new BigDecimal(stringArgument(e, "quantity")),
						new BigDecimal(stringArgument(e, "discountPercent"))))
				.toList();
		var bookIdText = stringArgument(args, "priceBookId");
		var req = new QuoteRequests.Upsert(
				UUID.fromString(stringArgument(args, "opportunityId")),
				stringArgument(args, "title"),
				StringUtils.hasText(bookIdText) ? UUID.fromString(bookIdText) : null,
				LocalDate.parse(stringArgument(args, "validUntil")),
				stringArgument(args, "terms"),
				lines,
				null);
		var saved = quoteService.save(principal, null, req);
		return "已成功创建报价单草稿「" + saved.quote().getNumber() + " · " + saved.snapshot().getTitle() + "」（含税总额 ¥" + saved.snapshot().getTotal() + "）";
	}

	private AgentToolOutcome proposeCompleteFollowUp(AuthPrincipal principal, UUID conversationId, Map<String, Object> arguments) {
		requireAgentWriter(principal);
		var idText = stringArgument(arguments, "followUpId");
		var customerName = stringArgument(arguments, "customerName");
		var titleKeyword = stringArgument(arguments, "title");
		com.yourcompany.salesagent.followup.api.FollowUpResponse target = null;
		if (StringUtils.hasText(idText)) {
			try {
				target = followUpService.get(principal, UUID.fromString(idText));
			}
			catch (IllegalArgumentException e) {
				throw new AssistantWorkflowException("跟进任务 ID 格式不正确");
			}
		}
		else {
			var scope = isManager(principal) ? "TEAM" : "MINE";
			var openList = followUpService.findFollowUps(principal, "ALL", scope, 0, 30).getRecords();
			var matches = openList.stream()
					.filter(f -> !StringUtils.hasText(customerName) || (f.customerName() != null && f.customerName().contains(customerName)))
					.filter(f -> !StringUtils.hasText(titleKeyword) || String.valueOf(f.recommendedAction().getOrDefault("title", "")).contains(titleKeyword))
					.toList();
			if (matches.isEmpty()) {
				throw new AssistantWorkflowException("未找到匹配的开放中跟进任务");
			}
			if (matches.size() > 1) {
				throw new AssistantWorkflowException("匹配到多条开放跟进任务，请指定更准确的客户名或任务标题");
			}
			target = matches.get(0);
		}
		var taskTitle = String.valueOf(target.recommendedAction().getOrDefault("title", "跟进任务"));
		var storedArgs = Map.<String, Object>of("followUpId", target.id().toString(), "title", taskTitle, "customerName", target.customerName() == null ? "" : target.customerName());
		var preview = compactMap(
				"操作类型", "完成跟进任务",
				"关联客户", target.customerName(),
				"任务标题", taskTitle,
				"当前状态", target.status());
		return createPendingWriteOutcome(
				principal,
				conversationId,
				"follow_up.complete",
				"完成跟进任务：" + taskTitle,
				"拟将客户「" + target.customerName() + "」的跟进任务「" + taskTitle + "」标记为已完成，等待人工审核确认。",
				"MEDIUM",
				storedArgs,
				preview);
	}

	private String executeApprovedCompleteFollowUp(AuthPrincipal principal, Map<String, Object> args) {
		requireAgentWriter(principal);
		var id = UUID.fromString(stringArgument(args, "followUpId"));
		var completed = followUpService.complete(principal, id, null);
		var title = String.valueOf(completed.recommendedAction().getOrDefault("title", "跟进任务"));
		return "已将跟进任务「" + title + "」标记为已完成";
	}

	private ProductRow resolveProduct(AuthPrincipal principal, String skuOrName) {
		var page = catalogService.products(principal, skuOrName.strip(), null, 0, 20);
		var rows = page == null || page.getRecords() == null ? List.<ProductRow>of() : page.getRecords();
		var exact = rows.stream()
				.filter(p -> p.getSku().equalsIgnoreCase(skuOrName.strip()) || p.getName().equalsIgnoreCase(skuOrName.strip()))
				.findFirst();
		if (exact.isPresent()) return exact.get();
		if (rows.size() == 1) return rows.get(0);
		if (rows.isEmpty()) throw new AssistantWorkflowException("未找到产品：" + skuOrName);
		throw new AssistantWorkflowException("匹配到多个产品，请写明准确 SKU：" + rows.stream().map(ProductRow::getSku).toList());
	}

	private LeadResponse resolveConvertibleLead(AuthPrincipal principal, String company) {
		var page = leadService.findLeads(principal, company.strip(), null, 0, 10);
		var rows = page == null || page.getRecords() == null ? List.<LeadResponse>of() : page.getRecords().stream()
				.filter(l -> l.status() != LeadStatus.DISQUALIFIED)
				.toList();
		var exact = rows.stream().filter(l -> l.company().equalsIgnoreCase(company.strip())).findFirst();
		if (exact.isPresent()) return exact.get();
		if (rows.size() == 1) return rows.get(0);
		if (rows.isEmpty()) throw new AssistantWorkflowException("未找到可转化的销售线索：" + company);
		throw new AssistantWorkflowException("找到多条相似线索，请写明准确公司名称：" + rows.stream().map(LeadResponse::company).toList());
	}

	private OpportunityResponse resolveOpenOpportunity(AuthPrincipal principal, String opportunityName, String customerName) {
		var keyword = StringUtils.hasText(opportunityName) ? opportunityName.strip() : (StringUtils.hasText(customerName) ? customerName.strip() : "");
		if (!StringUtils.hasText(keyword)) {
			throw new AssistantWorkflowException("请指定商机名称（opportunityName）或客户名称（customerName）");
		}
		var page = opportunityService.find(principal, keyword, null, null, 0, 15);
		var openRows = page == null || page.getRecords() == null ? List.<OpportunityResponse>of() : page.getRecords().stream()
				.filter(o -> "OPEN".equalsIgnoreCase(o.status()))
				.filter(o -> !StringUtils.hasText(customerName) || (o.company() != null && o.company().contains(customerName.strip())))
				.filter(o -> !StringUtils.hasText(opportunityName) || (o.name() != null && o.name().contains(opportunityName.strip())))
				.toList();
		var exact = openRows.stream()
				.filter(o -> StringUtils.hasText(opportunityName) && o.name().equalsIgnoreCase(opportunityName.strip()))
				.findFirst();
		if (exact.isPresent()) return exact.get();
		if (openRows.size() == 1) return openRows.get(0);
		if (openRows.isEmpty()) throw new AssistantWorkflowException("未找到匹配且进行中的商机：" + keyword);
		throw new AssistantWorkflowException("匹配到多个进行中的商机，请写明准确商机名称：" + openRows.stream().map(OpportunityResponse::name).toList());
	}

	@SuppressWarnings("unchecked")
	private static List<Map<String, Object>> extractMapList(Map<String, Object> arguments, String key) {
		if (arguments == null) return List.of();
		var value = arguments.get(key);
		if (!(value instanceof List<?> list)) return List.of();
		var result = new ArrayList<Map<String, Object>>();
		for (var item : list) {
			if (item instanceof Map<?, ?> map) {
				result.add((Map<String, Object>) map);
			}
		}
		return result;
	}

	private static BigDecimal parsePositiveDecimal(String raw, String fieldLabel) {
		if (!StringUtils.hasText(raw)) {
			throw new AssistantWorkflowException(fieldLabel + "不能为空");
		}
		try {
			var num = new BigDecimal(raw.replaceAll("[,，¥￥\\s]", ""));
			if (num.signum() <= 0 || num.compareTo(new BigDecimal("999999999.99")) > 0) {
				throw new AssistantWorkflowException(fieldLabel + "必须大于 0");
			}
			return num;
		}
		catch (NumberFormatException e) {
			throw new AssistantWorkflowException(fieldLabel + "格式不正确：" + raw);
		}
	}

	private static BigDecimal parseRangeDecimal(String raw, BigDecimal min, BigDecimal max, String fieldLabel) {
		if (!StringUtils.hasText(raw)) {
			throw new AssistantWorkflowException(fieldLabel + "不能为空");
		}
		try {
			var num = new BigDecimal(raw.replaceAll("[,，¥￥%\\s]", ""));
			if (num.compareTo(min) < 0 || num.compareTo(max) > 0) {
				throw new AssistantWorkflowException(fieldLabel + "超出允许范围（" + min + " ~ " + max + "）");
			}
			return num;
		}
		catch (NumberFormatException e) {
			throw new AssistantWorkflowException(fieldLabel + "格式不正确：" + raw);
		}
	}

	private static CustomerSource parseCustomerSource(String raw) {
		if (!StringUtils.hasText(raw)) return CustomerSource.CHAT;
		try {
			return CustomerSource.valueOf(raw.strip().toUpperCase(java.util.Locale.ROOT));
		}
		catch (IllegalArgumentException ignored) {
			return CustomerSource.CHAT;
		}
	}

	private AgentToolOutcome proposeCreateCustomer(AuthPrincipal principal, UUID conversationId, Map<String, Object> arguments) {
		requireAgentWriter(principal);
		var draft = customerDraft(arguments);
		if (!StringUtils.hasText(draft.name())) {
			throw new AssistantWorkflowException("新增客户需要提供客户名称（name）");
		}
		var preview = compactMap(
				"操作类型", "新建客户档案",
				"客户名称", draft.name(),
				"行业", draft.industry(),
				"规模", draft.employeeRange(),
				"官网", draft.website(),
				"联系人", draft.contactName(),
				"联系邮箱", draft.contactEmail(),
				"联系电话", draft.contactPhone());
		return createPendingWriteOutcome(
				principal,
				conversationId,
				"customer.create",
				"新建客户：" + draft.name(),
				"拟在系统中新增客户「" + draft.name() + "」，请核对客户与联系人信息后决定是否写入。",
				"MEDIUM",
				arguments,
				preview);
	}

	private AgentToolOutcome proposeCreateOpportunity(AuthPrincipal principal, UUID conversationId, Map<String, Object> arguments) {
		requireAgentWriter(principal);
		if (opportunityService == null) {
			throw new AssistantWorkflowException("商机创建服务暂不可用");
		}
		var customerName = stringArgument(arguments, "customerName");
		var name = stringArgument(arguments, "name");
		var amountText = stringArgument(arguments, "amount");
		if (!StringUtils.hasText(customerName) || !StringUtils.hasText(name) || !StringUtils.hasText(amountText)) {
			throw new AssistantWorkflowException("创建商机需要提供 customerName、name 和 amount");
		}
		var customer = resolveCustomer(principal, customerName);
		BigDecimal amount;
		try {
			amount = new BigDecimal(amountText.replaceAll("[,，\\s]", ""));
		}
		catch (NumberFormatException exception) {
			throw new AssistantWorkflowException("商机金额格式不正确：" + amountText);
		}
		var preview = compactMap(
				"操作类型", "创建销售商机",
				"关联客户", customer.name(),
				"商机名称", name,
				"预计金额（元）", amount.toPlainString(),
				"预计成交日", stringArgument(arguments, "expectedCloseDate"),
				"下一步推进", stringArgument(arguments, "nextStep"));
		return createPendingWriteOutcome(
				principal,
				conversationId,
				"opportunity.create",
				"创建商机：" + name,
				"拟为客户「" + customer.name() + "」创建商机「" + name + "」（金额 " + amount.toPlainString() + "），等待人工审核确认。",
				"MEDIUM",
				arguments,
				preview);
	}

	private AgentToolOutcome proposeCreateFollowUp(AuthPrincipal principal, UUID conversationId, Map<String, Object> arguments) {
		requireAgentWriter(principal);
		var customerName = stringArgument(arguments, "customerName");
		var title = stringArgument(arguments, "title");
		if (!StringUtils.hasText(customerName) || !StringUtils.hasText(title)) {
			throw new AssistantWorkflowException("创建跟进任务需要提供 customerName 和 title");
		}
		var customer = resolveCustomer(principal, customerName);
		var preview = compactMap(
				"操作类型", "创建客户跟进任务",
				"关联客户", customer.name(),
				"任务标题", title,
				"跟进方式", StringUtils.hasText(stringArgument(arguments, "actionType")) ? stringArgument(arguments, "actionType") : "CALL",
				"计划天数后", StringUtils.hasText(stringArgument(arguments, "dueDays")) ? stringArgument(arguments, "dueDays") + " 天" : "1 天",
				"跟进说明", stringArgument(arguments, "reason"));
		return createPendingWriteOutcome(
				principal,
				conversationId,
				"follow_up.create",
				"创建跟进任务：" + title,
				"拟为客户「" + customer.name() + "」创建跟进任务「" + title + "」，等待人工审核确认。",
				"MEDIUM",
				arguments,
				preview);
	}

	private AgentToolOutcome proposeImportChat(
			AuthPrincipal principal, UUID conversationId, Map<String, Object> arguments, AttachmentContext attachments) {
		requireAgentWriter(principal);
		var cmd = importCommand(arguments);
		if (!StringUtils.hasText(cmd.customerName()) || !StringUtils.hasText(cmd.content())) {
			throw new AssistantWorkflowException("导入聊天记录需要提供 customerName 和 chatContent");
		}
		var preview = compactMap(
				"操作类型", "导入客户聊天记录并分析",
				"客户名称", cmd.customerName(),
				"不存在时自动建档", cmd.createCustomer() ? "是" : "否",
				"聊天内容摘要", truncateText(cmd.content(), 240));
		return createPendingWriteOutcome(
				principal,
				conversationId,
				"interaction.chat_import",
				"导入聊天记录：" + cmd.customerName(),
				"拟向客户「" + cmd.customerName() + "」导入聊天记录并触发跟进分析，等待人工审核确认。",
				"MEDIUM",
				arguments,
				preview);
	}

	private AgentToolOutcome proposeRunFollowUpAgent(
			AuthPrincipal principal, UUID conversationId, Map<String, Object> arguments, AttachmentContext attachments) {
		requireAgentWriter(principal);
		var customerName = stringArgument(arguments, "customerName");
		var scopeLabel = StringUtils.hasText(customerName) ? "客户「" + customerName + "」" : "近期活跃客户";
		var preview = compactMap(
				"操作类型", "运行跟进分析 Agent",
				"目标范围", scopeLabel);
		return createPendingWriteOutcome(
				principal,
				conversationId,
				"agent.sales_follow_up.run",
				"运行跟进分析：" + scopeLabel,
				"拟对" + scopeLabel + "执行跟进分析并写入建议记录，等待人工审核确认。",
				"MEDIUM",
				arguments,
				preview);
	}

	private AgentToolOutcome createPendingWriteOutcome(
			AuthPrincipal principal,
			UUID conversationId,
			String toolName,
			String title,
			String summary,
			String riskLevel,
			Map<String, Object> arguments,
			Map<String, Object> preview) {
		var id = UUID.randomUUID();
		var now = clock.instant();
		var expiresAt = now.plus(WRITE_ACTION_TTL);
		var safeArgs = arguments == null ? Map.<String, Object>of() : new LinkedHashMap<>(arguments);
		var safePreview = preview == null ? Map.<String, Object>of() : new LinkedHashMap<>(preview);
		conversationMapper.insertPendingWriteAction(
				id,
				principal.organizationId(),
				principal.memberId(),
				principal.userId(),
				conversationId,
				toolName,
				title,
				summary,
				riskLevel,
				safeArgs,
				safePreview,
				now,
				expiresAt);
		var actionView = compactMap(
				"id", id,
				"toolName", toolName,
				"title", title,
				"summary", summary,
				"riskLevel", riskLevel,
				"preview", safePreview,
				"status", "PENDING",
				"createdAt", now,
				"expiresAt", expiresAt);
		var message = "已为您准备好写入操作「" + title + "」，但尚未修改系统数据。\n\n请在弹出的审核窗口（或下方确认卡片）中核对字段并点击「确认并写入系统」后执行。";
		return new AgentToolOutcome(
				message,
				Map.of("pendingConfirmation", true, "writeAction", actionView),
				Map.of("pendingWriteActions", List.of(actionView)),
				true);
	}

	private static boolean canWrite(AuthPrincipal principal) {
		if (principal == null || !StringUtils.hasText(principal.role())) {
			return false;
		}
		var role = principal.role().strip().toUpperCase(java.util.Locale.ROOT);
		return !"VIEWER".equals(role) && !"GUEST".equals(role);
	}

	private static void requireAgentWriter(AuthPrincipal principal) {
		if (!canWrite(principal)) {
			throw new AccessDeniedException("当前账号仅具备只读权限，无法执行写入操作");
		}
	}

	private static boolean isManager(AuthPrincipal principal) {
		if (principal == null || !StringUtils.hasText(principal.role())) {
			return false;
		}
		var role = principal.role().strip().toUpperCase(java.util.Locale.ROOT);
		return "OWNER".equals(role) || "ADMIN".equals(role) || "MANAGER".equals(role);
	}

	private static void requireAgentManager(AuthPrincipal principal) {
		if (!isManager(principal)) {
			throw new AccessDeniedException("该写入操作仅限团队经理或管理员执行");
		}
	}

	private static List<Map<String, Object>> agentToolsFor(AuthPrincipal principal) {
		if (!canWrite(principal)) return AGENT_READ_TOOLS;
		return isManager(principal) ? AGENT_MANAGER_ALL_TOOLS : AGENT_WRITER_ALL_TOOLS;
	}

	private static List<Map<String, Object>> combineTools(
			List<Map<String, Object>> first, List<Map<String, Object>> second) {
		var combined = new ArrayList<Map<String, Object>>(first.size() + second.size());
		combined.addAll(first);
		combined.addAll(second);
		return List.copyOf(combined);
	}

	@SuppressWarnings("unchecked")
	private static void appendPendingWriteActions(List<Map<String, Object>> target, Map<String, Object> extraData) {
		var items = extraData.get("pendingWriteActions");
		if (items instanceof List<?> list) {
			for (var item : list) {
				if (item instanceof Map<?, ?> map) {
					target.add((Map<String, Object>) map);
				}
			}
		}
	}

	private AgentToolOutcome toolCustomerDetail(AuthPrincipal principal, String customerName) {
		if (!StringUtils.hasText(customerName)) {
			throw new AssistantWorkflowException("查询客户详情需要指定 customerName");
		}
		var customer = resolveCustomer(principal, customerName);
		var profile = new LinkedHashMap<String, Object>();
		profile.put("id", customer.id());
		profile.put("name", customer.name());
		profile.put("industry", customer.industry());
		profile.put("employeeRange", customer.employeeRange());
		profile.put("stage", customer.stage() == null ? null : customer.stage().name());
		profile.put("score", customer.score());
		profile.put("estimatedValue", customer.estimatedValue());
		profile.put("nextAction", customer.nextAction());
		profile.put("ownerName", customer.ownerName());
		profile.put("lastInteractionAt", customer.lastInteractionAt());
		profile.put("nextFollowUpAt", customer.nextFollowUpAt());
		if (customer.primaryContact() != null) {
			profile.put("primaryContact", compactMap(
					"name", customer.primaryContact().name(),
					"email", customer.primaryContact().email(),
					"phone", customer.primaryContact().phone()));
		}
		var interactionPage = interactionService.findTimeline(principal, customer.id(), 0, 5);
		var recentInteractions = interactionPage == null || interactionPage.getRecords() == null
				? List.of()
				: interactionPage.getRecords().stream()
						.map(i -> compactMap("type", i.type(), "occurredAt", i.occurredAt(), "subject", i.subject(), "preview", i.bodyPreview()))
						.toList();
		profile.put("recentInteractions", recentInteractions);
		if (opportunityService != null) {
			var oppPage = opportunityService.find(principal, customer.name(), null, null, 0, 5);
			var opps = oppPage == null || oppPage.getRecords() == null ? List.of() : oppPage.getRecords().stream()
					.filter(o -> customer.id().equals(o.customerId()))
					.map(o -> compactMap("id", o.id(), "name", o.name(), "stage", o.stage(), "amount", o.amount(), "probability", o.probability(), "nextStep", o.nextStep()))
					.toList();
			profile.put("opportunities", opps);
		}
		return new AgentToolOutcome(
				"已读取客户「" + customer.name() + "」的全景档案",
				profile,
				Map.of("customerId", customer.id(), "customerName", customer.name()),
				false);
	}

	private AgentToolOutcome toolListInteractions(AuthPrincipal principal, String customerName) {
		if (!StringUtils.hasText(customerName)) {
			throw new AssistantWorkflowException("读取沟通记录需要指定 customerName");
		}
		var customer = resolveCustomer(principal, customerName);
		var page = interactionService.findTimeline(principal, customer.id(), 0, 10);
		var items = page == null || page.getRecords() == null
				? List.<Map<String, Object>>of()
				: page.getRecords().stream()
						.map(i -> compactMap(
								"id", i.id(),
								"type", i.type(),
								"direction", i.direction(),
								"occurredAt", i.occurredAt(),
								"subject", i.subject(),
								"body", truncateText(i.bodyText(), 400)))
						.toList();
		return new AgentToolOutcome(
				"读取到「" + customer.name() + "」最近 " + items.size() + " 条沟通记录",
				Map.of("customerId", customer.id(), "customerName", customer.name(), "count", items.size(), "interactions", items),
				Map.of("customerId", customer.id(), "customerName", customer.name()),
				false);
	}

	private AgentToolOutcome toolListOpportunities(AuthPrincipal principal, String customerName) {
		if (opportunityService == null) {
			return new AgentToolOutcome("商机服务未启用", Map.of("opportunities", List.of()), Map.of(), false);
		}
		var keyword = StringUtils.hasText(customerName) ? customerName.strip() : "";
		var page = opportunityService.find(principal, keyword, null, null, 0, 10);
		var items = page == null || page.getRecords() == null
				? List.<Map<String, Object>>of()
				: page.getRecords().stream()
						.map(o -> compactMap(
								"id", o.id(),
								"company", o.company(),
								"name", o.name(),
								"stage", o.stage(),
								"status", o.status(),
								"amount", o.amount(),
								"probability", o.probability(),
								"expectedCloseDate", o.expectedCloseDate(),
								"nextStep", o.nextStep()))
						.toList();
		return new AgentToolOutcome(
				"查询到 " + items.size() + " 条商机记录",
				Map.of("count", items.size(), "opportunities", items),
				Map.of(),
				false);
	}

	private AgentToolOutcome toolCreateOpportunity(AuthPrincipal principal, Map<String, Object> arguments) {
		if (opportunityService == null) {
			throw new AssistantWorkflowException("商机创建服务暂不可用");
		}
		var customerName = stringArgument(arguments, "customerName");
		var name = stringArgument(arguments, "name");
		var amountText = stringArgument(arguments, "amount");
		if (!StringUtils.hasText(customerName) || !StringUtils.hasText(name) || !StringUtils.hasText(amountText)) {
			throw new AssistantWorkflowException("创建商机需要提供 customerName、name 和 amount");
		}
		var customer = resolveCustomer(principal, customerName);
		BigDecimal amount;
		try {
			amount = new BigDecimal(amountText.replaceAll("[,，\\s]", ""));
		}
		catch (NumberFormatException exception) {
			throw new AssistantWorkflowException("商机金额格式不正确：" + amountText);
		}
		LocalDate closeDate = null;
		var closeDateText = stringArgument(arguments, "expectedCloseDate");
		if (StringUtils.hasText(closeDateText)) {
			try {
				closeDate = LocalDate.parse(closeDateText);
			}
			catch (RuntimeException ignored) {
				closeDate = LocalDate.now(clock).plusDays(30);
			}
		}
		var ownerId = customer.ownerMemberId() != null ? customer.ownerMemberId() : principal.memberId();
		var created = opportunityService.create(principal, new OpportunityUpsertRequest(
				customer.id(),
				name,
				ownerId,
				amount,
				20,
				closeDate,
				ForecastCategory.PIPELINE,
				stringArgument(arguments, "nextStep"),
				null));
		return new AgentToolOutcome(
				"已为客户「" + customer.name() + "」创建商机「" + created.name() + "」（金额 " + created.amount() + "）",
				compactMap("opportunityId", created.id(), "name", created.name(), "amount", created.amount(), "customerId", customer.id()),
				compactMap("opportunityId", created.id(), "customerId", customer.id(), "customerName", customer.name()),
				false);
	}

	private AgentToolOutcome toolListQuotes(AuthPrincipal principal, String customerName) {
		if (quoteService == null) {
			return new AgentToolOutcome("报价服务未启用", Map.of("quotes", List.of()), Map.of(), false);
		}
		var keyword = StringUtils.hasText(customerName) ? customerName.strip() : "";
		var page = quoteService.list(principal, keyword, "", 0, 10);
		var items = page == null || page.getRecords() == null
				? List.<Map<String, Object>>of()
				: page.getRecords().stream()
						.map(q -> compactMap(
								"id", q.getId(),
								"number", q.getNumber(),
								"customerName", q.getCustomerName(),
								"title", q.getTitle(),
								"status", q.getStatus(),
								"revision", q.getRevision(),
								"total", q.getTotal(),
								"validUntil", q.getValidUntil()))
						.toList();
		return new AgentToolOutcome(
				"查询到 " + items.size() + " 条报价单记录",
				Map.of("count", items.size(), "quotes", items),
				Map.of(),
				false);
	}

	private AgentToolOutcome toolListMail(AuthPrincipal principal, String customerName) {
		if (mailConversationService == null) {
			return new AgentToolOutcome("邮件同步服务未启用", Map.of("mails", List.of()), Map.of(), false);
		}
		var page = mailConversationService.list(principal, "ALL", 0, 15);
		var rows = page == null || page.getRecords() == null ? List.<com.yourcompany.salesagent.mail.infrastructure.MailMessageRow>of() : page.getRecords();
		var filterKeyword = StringUtils.hasText(customerName) ? customerName.strip().toLowerCase(java.util.Locale.ROOT) : null;
		var items = rows.stream()
				.filter(m -> filterKeyword == null || (m.getCustomerName() != null && m.getCustomerName().toLowerCase(java.util.Locale.ROOT).contains(filterKeyword)))
				.limit(10)
				.map(m -> compactMap(
						"id", m.getId(),
						"customerName", m.getCustomerName(),
						"direction", m.getDirection(),
						"status", m.getStatus(),
						"subject", m.getSubject(),
						"body", truncateText(m.getBodyText(), 350),
						"occurredAt", m.getOccurredAt()))
				.toList();
		return new AgentToolOutcome(
				"查询到 " + items.size() + " 封往来邮件",
				Map.of("count", items.size(), "mails", items),
				Map.of(),
				false);
	}

	private AgentToolOutcome toolCreateFollowUp(AuthPrincipal principal, Map<String, Object> arguments) {
		var customerName = stringArgument(arguments, "customerName");
		var title = stringArgument(arguments, "title");
		if (!StringUtils.hasText(customerName) || !StringUtils.hasText(title)) {
			throw new AssistantWorkflowException("创建跟进任务需要提供 customerName 和 title");
		}
		var customer = resolveCustomer(principal, customerName);
		var rawActionType = stringArgument(arguments, "actionType");
		var actionType = rawActionType != null && List.of("CALL", "EMAIL", "MEETING", "OTHER").contains(rawActionType.toUpperCase(java.util.Locale.ROOT))
				? rawActionType.toUpperCase(java.util.Locale.ROOT)
				: "CALL";
		int dueDays = 1;
		var dueDaysText = stringArgument(arguments, "dueDays");
		if (StringUtils.hasText(dueDaysText)) {
			try {
				dueDays = Math.max(1, Math.min(90, Integer.parseInt(dueDaysText)));
			}
			catch (NumberFormatException ignored) {
				dueDays = 1;
			}
		}
		var ownerId = customer.ownerMemberId() != null ? customer.ownerMemberId() : principal.memberId();
		var created = followUpService.create(principal, new FollowUpUpsertRequest(
				customer.id(),
				ownerId,
				title,
				clock.instant().plus(Duration.ofDays(dueDays)),
				80,
				StringUtils.hasText(stringArgument(arguments, "reason")) ? stringArgument(arguments, "reason") : "由自主 Agent 创建跟进任务",
				actionType,
				null));
		return new AgentToolOutcome(
				"已为客户「" + customer.name() + "」创建跟进任务：" + created.recommendedAction().getOrDefault("title", title),
				compactMap("followUpId", created.id(), "customerId", customer.id(), "dueAt", created.dueAt()),
				compactMap("customerId", customer.id(), "customerName", customer.name(), "followUpId", created.id()),
				false);
	}

	private AgentToolOutcome toolQueryKnowledge(AuthPrincipal principal, String question, String originalMessage) {
		var query = StringUtils.hasText(question) ? question : originalMessage;
		var answer = knowledgeService.ask(principal, new KnowledgeQueryRequest(query, null));
		var sources = answer.sources() == null ? List.<KnowledgeAnswerResponse.Source>of() : answer.sources();
		var sourcePreviews = sources.stream()
				.map(s -> compactMap("title", s.title(), "pageNumber", s.pageNumber(), "excerpt", truncateText(s.excerpt(), 400)))
				.toList();
		return new AgentToolOutcome(
				"检索知识库完成，引用 " + sources.size() + " 个片段",
				compactMap("answer", answer.content(), "sources", sourcePreviews),
				sources.isEmpty() ? Map.of() : Map.of("knowledgeSources", sources),
				false);
	}

	private AgentToolOutcome toolDraftIntelligentEmail(
			AuthPrincipal principal,
			UUID conversationId,
			Map<String, Object> arguments,
			AttachmentContext attachments) {
		var customerName = stringArgument(arguments, "customerName");
		var subject = stringArgument(arguments, "subject");
		var body = stringArgument(arguments, "body");
		if (!StringUtils.hasText(customerName) || !StringUtils.hasText(subject) || !StringUtils.hasText(body)) {
			throw new AssistantWorkflowException("生成个性化跟进邮件需要提供 customerName、subject 和 body");
		}
		var customer = resolveCustomer(principal, customerName);
		var proposal = agentService.proposeIntelligentEmailFromMcpAssistant(
				principal,
				customer,
				conversationId,
				subject,
				body,
				stringArgument(arguments, "reason"),
				attachments.ids());
		return new AgentToolOutcome(
				"已为客户「" + customer.name() + "」智能起草定制跟进邮件，待审批 ID：" + proposal.approvalId(),
				compactMap(
						"approvalId", proposal.approvalId(),
						"agentRunId", proposal.runId(),
						"to", proposal.to(),
						"subject", proposal.subject(),
						"body", body,
						"customerName", customer.name()),
				compactMap(
						"customerId", customer.id(),
						"customerName", customer.name(),
						"agentRunId", proposal.runId(),
						"approvalId", proposal.approvalId(),
						"to", proposal.to(),
						"subject", proposal.subject(),
						"attachments", attachments.preview()),
				true);
	}

	private AgentToolOutcome toolPrepareDocumentEmail(
			AuthPrincipal principal,
			UUID conversationId,
			DocumentSendCommand command,
			AttachmentContext attachments) {
		var result = proposeDocumentEmail(principal, conversationId, command, new ArrayList<>(), attachments);
		return fromChatResponse(result, result.data().containsKey("approvalId"));
	}

	private AgentToolOutcome toolApprovePlanned(AuthPrincipal principal, String originalMessage, String approvalId) {
		var result = approvePlanned(principal, originalMessage, approvalId, new ArrayList<>());
		return fromChatResponse(result, result.data().containsKey("status"));
	}

	private static AgentToolOutcome fromChatResponse(AssistantChatResponse response, boolean terminal) {
		return new AgentToolOutcome(response.content(), response.data(), response.data(), terminal);
	}

	private AssistantChatResponse agentHelp(List<AssistantToolTrace> traces) {
		traces.add(new AssistantToolTrace("assistant.router", "SUCCEEDED", "已返回自主 Agent 模式能力说明"));
		return reply("""
				当前处于【自主 Agent 模式】（桌面客户端与企业 SVIP 专享）。相比轻辅助模式，我具备以下能力：

				1. 全模块系统实时只读：可直接查询系统内的产品目录、价格表、客户、销售线索、商机、报价单、合同、应收回款、商业指标、沟通记录与企业知识库。
				2. 安全写入人工弹窗审核：默认仅自动执行只读查询；所有写入操作（新建客户、创建商机、创建跟进任务、导入聊天、起草外发邮件等）均会生成待审核方案并弹窗请您确认后才正式写入系统。
				3. 多轮上下文记忆：支持连续追问与最多 5 步 ReAct 跨模块推理。

				示例指令：
				- 查一下当前系统里有哪些产品和价格表，汇总给新销售看。
				- 帮我看看当前有哪些逾期应收和进行中的商机，优先该跟进哪家客户？
				- 先查云岚科技最近的沟通记录与报价，再帮我建一条下周跟进任务（弹窗确认后写入）。
				""", "返回自主 Agent 模式支持的跨模块只读与人工审核写入能力说明。", traces, Map.of("intent", "HELP", "assistantMode", "AGENT"));
	}

	private void requireModeAuthorized(AuthPrincipal principal, String mode, boolean desktopClient) {
		if (!"AGENT".equals(mode)) {
			return;
		}
		// 无论请求是否携带客户端标识或绕过前端，均强制校验当前团队套餐是否为 SVIP。
		if (!capabilities(principal, false).agentModeAvailable()) {
			throw new AccessDeniedException("当前团队暂未开通 Agent 模式权限，升级企业 SVIP 套餐后即可使用");
		}
	}

	private static String normalizeMode(String rawMode) {
		return "AGENT".equalsIgnoreCase(rawMode) ? "AGENT" : "LIGHT";
	}

	private List<Map<String, Object>> loadConversationHistory(AuthPrincipal principal, UUID conversationId, String currentMessage) {
		var rows = conversationMapper.selectRecentMessages(principal.organizationId(), conversationId, HISTORY_LIMIT);
		if (rows == null || rows.isEmpty()) {
			return List.of();
		}
		var ordered = new ArrayList<>(rows);
		Collections.reverse(ordered);
		// 跳过刚刚在 beginStream 阶段写入的当前轮次 USER 消息，避免模型把当前指令当成历史。
		if (!ordered.isEmpty()) {
			var last = ordered.get(ordered.size() - 1);
			if ("USER".equalsIgnoreCase(last.role()) && Objects.equals(currentMessage.strip(), last.content() == null ? "" : last.content().strip())) {
				ordered.remove(ordered.size() - 1);
			}
		}
		var history = new ArrayList<Map<String, Object>>();
		for (var row : ordered) {
			if (!StringUtils.hasText(row.content())) {
				continue;
			}
			var role = "USER".equalsIgnoreCase(row.role()) ? "user" : "assistant";
			history.add(Map.of("role", role, "content", truncateText(row.content(), 600)));
		}
		return history;
	}

	private static Map<String, Object> agentObservation(
			int step,
			String toolName,
			Map<String, Object> arguments,
			String status,
			String summary,
			Map<String, Object> output) {
		var entry = new LinkedHashMap<String, Object>();
		entry.put("step", step);
		entry.put("tool_name", toolName == null ? "" : toolName);
		entry.put("arguments", arguments == null ? Map.of() : arguments);
		entry.put("status", status);
		entry.put("summary", summary == null ? "" : summary);
		entry.put("output", output == null ? Map.of() : output);
		return entry;
	}

	private static boolean isDuplicateToolCall(List<Map<String, Object>> observations, String toolName, Map<String, Object> arguments) {
		if (toolName != null && toolName.startsWith("desktop.")) {
			boolean refreshable = Set.of(
					"desktop.get_app_state", "desktop.scroll", "desktop.press_key", "desktop.list_apps").contains(toolName);
			var lastObs = observations.get(observations.size() - 1);
			if (refreshable || "FAILED".equals(lastObs.get("status"))) {
				if (observations.size() < 2) {
					return false;
				}
				var prevObs = observations.get(observations.size() - 2);
				return "SUCCEEDED".equals(lastObs.get("status"))
						&& "SUCCEEDED".equals(prevObs.get("status"))
						&& Objects.equals(lastObs.get("tool_name"), toolName)
						&& Objects.equals(prevObs.get("tool_name"), toolName)
						&& Objects.equals(lastObs.get("arguments"), arguments)
						&& Objects.equals(prevObs.get("arguments"), arguments);
			}
		}
		return observations.stream().anyMatch(obs ->
				Objects.equals(obs.get("tool_name"), toolName) && Objects.equals(obs.get("arguments"), arguments));
	}

	private static String normalizeDesktopResumeStatus(String status) {
		if ("ABORTED".equalsIgnoreCase(status)) return "ABORTED";
		if ("REJECTED".equalsIgnoreCase(status)) return "REJECTED";
		if ("FAILED".equalsIgnoreCase(status)) return "FAILED";
		return "SUCCEEDED";
	}

	private Map<String, Object> serializeDesktopRunSnapshot(AgentLoopState state, Map<String, Object> pendingArgs) {
		var snapshot = new LinkedHashMap<String, Object>();
		snapshot.put("context", state.context());
		snapshot.put("history", state.history());
		snapshot.put("attachmentIds", state.attachmentIds().stream().map(UUID::toString).toList());
		snapshot.put("observations", state.observations());
		snapshot.put("agentSteps", state.agentSteps());
		snapshot.put("traces", state.traces().stream()
				.filter(trace -> trace != null && !"RUNNING".equals(trace.status()))
				.map(trace -> compactMap("name", trace.name(), "status", trace.status(), "summary", trace.summary()))
				.toList());
		snapshot.put("accumulatedData", state.accumulatedData());
		snapshot.put("collectedApprovals", state.collectedApprovals());
		snapshot.put("collectedWriteActions", state.collectedWriteActions());
		snapshot.put("knowledgeSources", state.knowledgeSources());
		snapshot.put("currentStep", state.currentStep());
		snapshot.put("maxSteps", state.maxSteps());
		snapshot.put("desktopEnabled", state.desktopEnabled());
		snapshot.put("pendingArguments", pendingArgs == null ? Map.of() : pendingArgs);
		return snapshot;
	}

	private static List<AssistantToolTrace> restoreDesktopTraces(AgentDesktopRunRow run) {
		var snapshot = run.snapshot() == null ? Map.<String, Object>of() : run.snapshot();
		var rawTraces = castMapList(snapshot.get("traces"));
		var restored = new ArrayList<AssistantToolTrace>(rawTraces.size());
		for (var item : rawTraces) {
			var name = item.get("name") == null ? "" : String.valueOf(item.get("name"));
			if (!StringUtils.hasText(name)) {
				continue;
			}
			var status = item.get("status") == null ? "SUCCEEDED" : String.valueOf(item.get("status"));
			if ("RUNNING".equals(status)) {
				continue;
			}
			var summary = item.get("summary") == null ? "" : String.valueOf(item.get("summary"));
			restored.add(new AssistantToolTrace(name, status, summary));
		}
		return restored;
	}

	@SuppressWarnings("unchecked")
	private AgentLoopState restoreDesktopRunState(AgentDesktopRunRow run, List<AssistantToolTrace> traces) {
		var snapshot = run.snapshot() == null ? Map.<String, Object>of() : run.snapshot();
		var context = snapshot.get("context") instanceof Map<?, ?> map
				? new LinkedHashMap<>((Map<String, Object>) map)
				: new LinkedHashMap<String, Object>();
		var history = castMapList(snapshot.get("history"));
		var attachmentIds = new ArrayList<UUID>();
		if (snapshot.get("attachmentIds") instanceof Iterable<?> rawIds) {
			for (var raw : rawIds) {
				if (raw != null) {
					try {
						attachmentIds.add(UUID.fromString(raw.toString()));
					}
					catch (IllegalArgumentException ignored) {
					}
				}
			}
		}
		boolean desktopEnabled = !Boolean.FALSE.equals(snapshot.get("desktopEnabled"));
		int maxSteps = snapshot.get("maxSteps") instanceof Number num ? num.intValue() : MAX_DESKTOP_AGENT_STEPS;
		var state = new AgentLoopState(context, history, attachmentIds, traces, desktopEnabled, maxSteps);
		state.observations().addAll(castMapList(snapshot.get("observations")));
		state.agentSteps().addAll(castMapList(snapshot.get("agentSteps")));
		if (snapshot.get("accumulatedData") instanceof Map<?, ?> acc) {
			state.accumulatedData().putAll((Map<String, Object>) acc);
		}
		state.collectedApprovals().addAll(castMapList(snapshot.get("collectedApprovals")));
		state.collectedWriteActions().addAll(castMapList(snapshot.get("collectedWriteActions")));
		if (snapshot.get("knowledgeSources") instanceof Iterable<?> sources) {
			for (var src : sources) {
				if (src instanceof Map<?, ?> srcMap) {
					state.knowledgeSources().add(objectMapper.convertValue(srcMap, KnowledgeAnswerResponse.Source.class));
				}
			}
		}
		state.setCurrentStep(snapshot.get("currentStep") instanceof Number num ? num.intValue() : 1);
		if (snapshot.get("pendingArguments") instanceof Map<?, ?> pending) {
			state.setPendingArguments((Map<String, Object>) pending);
		}
		return state;
	}

	@SuppressWarnings("unchecked")
	private static List<Map<String, Object>> castMapList(Object raw) {
		var list = new ArrayList<Map<String, Object>>();
		if (raw instanceof Iterable<?> items) {
			for (var item : items) {
				if (item instanceof Map<?, ?> map) {
					list.add(new LinkedHashMap<>((Map<String, Object>) map));
				}
			}
		}
		return list;
	}

	private static final class AgentLoopState {
		private final Map<String, Object> context;
		private final List<Map<String, Object>> history;
		private final List<UUID> attachmentIds;
		private final List<AssistantToolTrace> traces;
		private final boolean desktopEnabled;
		private final int maxSteps;
		private final List<Map<String, Object>> observations = new ArrayList<>();
		private final List<Map<String, Object>> agentSteps = new ArrayList<>();
		private final Map<String, Object> accumulatedData = new LinkedHashMap<>();
		private final List<KnowledgeAnswerResponse.Source> knowledgeSources = new ArrayList<>();
		private final List<Map<String, Object>> collectedApprovals = new ArrayList<>();
		private final List<Map<String, Object>> collectedWriteActions = new ArrayList<>();
		private int currentStep;
		private AgentStepPlan lastPlan;
		private String finalContent = "";
		private Map<String, Object> pendingArguments = Map.of();

		AgentLoopState(
				Map<String, Object> context,
				List<Map<String, Object>> history,
				List<UUID> attachmentIds,
				List<AssistantToolTrace> traces,
				boolean desktopEnabled,
				int maxSteps) {
			this.context = context;
			this.history = history;
			this.attachmentIds = attachmentIds;
			this.traces = traces;
			this.desktopEnabled = desktopEnabled;
			this.maxSteps = maxSteps;
		}

		Map<String, Object> context() { return context; }
		List<Map<String, Object>> history() { return history; }
		List<UUID> attachmentIds() { return attachmentIds; }
		List<AssistantToolTrace> traces() { return traces; }
		boolean desktopEnabled() { return desktopEnabled; }
		int maxSteps() { return maxSteps; }
		List<Map<String, Object>> observations() { return observations; }
		List<Map<String, Object>> agentSteps() { return agentSteps; }
		Map<String, Object> accumulatedData() { return accumulatedData; }
		List<KnowledgeAnswerResponse.Source> knowledgeSources() { return knowledgeSources; }
		List<Map<String, Object>> collectedApprovals() { return collectedApprovals; }
		List<Map<String, Object>> collectedWriteActions() { return collectedWriteActions; }
		int currentStep() { return currentStep; }
		void setCurrentStep(int currentStep) { this.currentStep = currentStep; }
		AgentStepPlan lastPlan() { return lastPlan; }
		void setLastPlan(AgentStepPlan lastPlan) { this.lastPlan = lastPlan; }
		String finalContent() { return finalContent; }
		void setFinalContent(String finalContent) { this.finalContent = finalContent; }
		Map<String, Object> pendingArguments() { return pendingArguments; }
		void setPendingArguments(Map<String, Object> pendingArguments) {
			this.pendingArguments = pendingArguments == null ? Map.of() : pendingArguments;
		}
	}

	@SuppressWarnings("unchecked")
	private static void appendApprovals(List<Map<String, Object>> collected, Map<String, Object> extraData) {
		if (extraData.get("approvalId") != null) {
			collected.add(compactMap(
					"id", extraData.get("approvalId"),
					"customerName", extraData.get("customerName"),
					"actionType", "SEND_EMAIL",
					"riskLevel", "HIGH"));
		}
		var list = extraData.get("approvals");
		if (list instanceof Iterable<?> items) {
			for (var item : items) {
				if (item instanceof Map<?, ?> map) {
					collected.add((Map<String, Object>) map);
				}
			}
		}
	}

	@SuppressWarnings("unchecked")
	private static void appendKnowledgeSources(List<KnowledgeAnswerResponse.Source> collected, Map<String, Object> extraData) {
		var list = extraData.get("knowledgeSources");
		if (list instanceof Iterable<?> items) {
			for (var item : items) {
				if (item instanceof KnowledgeAnswerResponse.Source source) {
					collected.add(source);
				}
			}
		}
	}

	private static Map<String, Object> agentPlanData(AgentStepPlan plan) {
		return compactMap(
				"assistantPlanIntent", plan.intent(),
				"assistantPlanTool", plan.toolName(),
				"assistantPlanConfidence", plan.confidence(),
				"assistantPlanRequiresApproval", plan.requiresApproval(),
				"assistantPlanValidationErrors", plan.validationErrors(),
				"assistantPlanUsage", plan.usage() == null ? null : usageSnapshot(plan.usage()));
	}

	private static String buildAgentReasoningSummary(
			List<Map<String, Object>> agentSteps,
			List<Map<String, Object>> observations,
			AgentStepPlan lastPlan) {
		if (observations.isEmpty()) {
			return lastPlan != null && StringUtils.hasText(lastPlan.thought())
					? lastPlan.thought()
					: "自主 Agent 已结合上下文完成判断，未调用业务工具。";
		}
		var tools = observations.stream()
				.map(obs -> String.valueOf(obs.get("tool_name")))
				.distinct()
				.toList();
		return "自主 Agent 共执行 " + observations.size() + " 步工具推理（" + String.join(" → ", tools) + "）。";
	}

	private void recordAgentStepModelCall(
			AuthPrincipal principal,
			String provider,
			String configuredModel,
			boolean independentAgentChannel,
			AgentStepPlan plan,
			java.time.Instant startedAt,
			java.time.Instant completedAt,
			String userMessage,
			int step) {
		try {
			var inputSnapshot = new LinkedHashMap<String, Object>();
			inputSnapshot.put("channel", "AGENT_WORKSPACE");
			inputSnapshot.put("mode", "AGENT");
			inputSnapshot.put("independentAgentChannel", independentAgentChannel);
			inputSnapshot.put("step", step);
			modelCallRecorder.record(new ModelCallRecordRequest(
					principal.organizationId(),
					principal.memberId(),
					null,
					null,
					null,
					"AGENT_PLAN",
					StringUtils.hasText(provider) ? provider : "QWEN",
					StringUtils.hasText(plan.model()) ? plan.model() : configuredModel,
					plan.providerRequestId(),
					"mcp-assistant-agent-react-v1",
					null,
					"SUCCEEDED",
					step,
					plan.usage(),
					Math.max(0, completedAt.toEpochMilli() - startedAt.toEpochMilli()),
					sha256(userMessage + "#step=" + step),
					sha256(plan.toString()),
					inputSnapshot,
					compactMap("intent", plan.intent(), "tool", plan.toolName(), "confidence", plan.confidence()),
					null,
					null,
					startedAt,
					completedAt));
		}
		catch (RuntimeException exception) {
			LOGGER.warn("Failed to record autonomous agent step model usage", exception);
		}
	}

	private static String truncateText(String value, int maxLength) {
		if (!StringUtils.hasText(value)) {
			return "";
		}
		var stripped = value.strip();
		return stripped.length() <= maxLength ? stripped : stripped.substring(0, maxLength) + "…";
	}
}
