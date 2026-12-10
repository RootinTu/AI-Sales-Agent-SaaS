package com.yourcompany.salesagent.feishu.application;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;
import org.springframework.web.server.ResponseStatusException;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yourcompany.salesagent.ai.application.AiModelService;
import com.yourcompany.salesagent.ai.application.ConversationAnalysisParser;
import com.yourcompany.salesagent.ai.application.ConversationLanguageDetector;
import com.yourcompany.salesagent.ai.application.DraftReplySanitizer;
import com.yourcompany.salesagent.ai.application.InteractionSyncFilter;
import com.yourcompany.salesagent.ai.application.ModelCallRecordRequest;
import com.yourcompany.salesagent.ai.application.ModelCallRecorder;
import com.yourcompany.salesagent.ai.application.ModelUsage;
import com.yourcompany.salesagent.ai.infrastructure.AiOrchestrationClient;
import com.yourcompany.salesagent.auth.security.AuthPrincipal;
import com.yourcompany.salesagent.auth.security.BusinessAccess;
import com.yourcompany.salesagent.customer.domain.CustomerSource;
import com.yourcompany.salesagent.customerservice.application.CustomerServiceEventHub;
import com.yourcompany.salesagent.feishu.api.FeishuAccountRequest;
import com.yourcompany.salesagent.feishu.api.FeishuAccountResponse;
import com.yourcompany.salesagent.feishu.api.FeishuAccountTestResponse;
import com.yourcompany.salesagent.feishu.api.FeishuAnalysisResponse;
import com.yourcompany.salesagent.feishu.api.FeishuConversationResponse;
import com.yourcompany.salesagent.feishu.api.FeishuCreateLeadRequest;
import com.yourcompany.salesagent.feishu.api.FeishuDraftRequest;
import com.yourcompany.salesagent.feishu.api.FeishuDraftResponse;
import com.yourcompany.salesagent.feishu.api.FeishuLinkRequest;
import com.yourcompany.salesagent.feishu.api.FeishuMessageResponse;
import com.yourcompany.salesagent.feishu.api.FeishuSendRequest;
import com.yourcompany.salesagent.feishu.config.FeishuProperties;
import com.yourcompany.salesagent.feishu.infrastructure.FeishuBotAccountRow;
import com.yourcompany.salesagent.feishu.infrastructure.FeishuBotClient;
import com.yourcompany.salesagent.feishu.infrastructure.FeishuConversationRow;
import com.yourcompany.salesagent.feishu.infrastructure.FeishuMapper;
import com.yourcompany.salesagent.feishu.infrastructure.FeishuMessageRow;
import com.yourcompany.salesagent.knowledge.api.KnowledgeQueryRequest;
import com.yourcompany.salesagent.knowledge.application.KnowledgeService;
import com.yourcompany.salesagent.lead.api.LeadUpsertRequest;
import com.yourcompany.salesagent.lead.application.LeadService;
import com.yourcompany.salesagent.lead.domain.LeadStatus;
import com.yourcompany.salesagent.shared.security.SecretCipher;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 飞书 / Lark 客户客服核心业务服务：
 * 机器人应用配置、连通性测试、私聊/外部群收件箱、建线索与客户关联、AI 意向分析、AI 起草与引用直发。
 */
@Service
public class FeishuService {

	private static final Logger log = LoggerFactory.getLogger(FeishuService.class);
	private static final Set<String> ADMIN_ROLES = Set.of("OWNER", "ADMIN");
	private static final Set<String> TEAM_SCOPE_ROLES = Set.of("OWNER", "ADMIN", "MANAGER");

	private final FeishuMapper mapper;
	private final FeishuProperties properties;
	private final FeishuBotClient botClient;
	private final SecretCipher secretCipher;
	private final LeadService leadService;
	private final AiModelService aiModelService;
	private final AiOrchestrationClient aiOrchestrationClient;
	private final ModelCallRecorder modelCallRecorder;
	private final KnowledgeService knowledgeService;
	private final ObjectMapper objectMapper;
	private final TransactionTemplate transactionTemplate;
	private final Clock clock;
	private final CustomerServiceEventHub eventHub;

	public FeishuService(
			FeishuMapper mapper,
			FeishuProperties properties,
			FeishuBotClient botClient,
			SecretCipher secretCipher,
			LeadService leadService,
			AiModelService aiModelService,
			AiOrchestrationClient aiOrchestrationClient,
			ModelCallRecorder modelCallRecorder,
			KnowledgeService knowledgeService,
			ObjectMapper objectMapper,
			PlatformTransactionManager transactionManager,
			Clock clock) {
		this(mapper, properties, botClient, secretCipher, leadService, aiModelService,
				aiOrchestrationClient, modelCallRecorder, knowledgeService, objectMapper, transactionManager, clock, null);
	}

	@Autowired
	public FeishuService(
			FeishuMapper mapper,
			FeishuProperties properties,
			FeishuBotClient botClient,
			SecretCipher secretCipher,
			LeadService leadService,
			AiModelService aiModelService,
			AiOrchestrationClient aiOrchestrationClient,
			ModelCallRecorder modelCallRecorder,
			KnowledgeService knowledgeService,
			ObjectMapper objectMapper,
			PlatformTransactionManager transactionManager,
			Clock clock,
			CustomerServiceEventHub eventHub) {
		this.mapper = mapper;
		this.properties = properties;
		this.botClient = botClient;
		this.secretCipher = secretCipher;
		this.leadService = leadService;
		this.aiModelService = aiModelService;
		this.aiOrchestrationClient = aiOrchestrationClient;
		this.modelCallRecorder = modelCallRecorder;
		this.knowledgeService = knowledgeService;
		this.objectMapper = objectMapper;
		this.transactionTemplate = new TransactionTemplate(transactionManager);
		this.clock = clock;
		this.eventHub = eventHub;
	}

	public void requireCustomerServiceAccess(AuthPrincipal actor) {
		var orgId = BusinessAccess.organizationId(actor);
		var rawPlan = mapper.selectOrganizationPlanCode(orgId);
		var planCode = StringUtils.hasText(rawPlan) ? rawPlan.strip().toUpperCase(Locale.ROOT) : "STARTER";
		if (!"SVIP".equals(planCode)) {
			throw new AccessDeniedException("当前团队未开通智能客服权限，请升级企业 SVIP 套餐");
		}
	}

	public FeishuAccountResponse getAccount(AuthPrincipal actor) {
		var orgId = BusinessAccess.organizationId(actor);
		var memberId = actor.memberId();
		return toAccountResponse(orgId, actor.userId() != null ? actor.userId() : memberId, mapper.selectAccount(orgId, memberId));
	}

	public FeishuAccountResponse saveAccount(AuthPrincipal actor, FeishuAccountRequest request) {
		BusinessAccess.requireWriter(actor);
		var orgId = actor.organizationId();
		var memberId = actor.memberId();
		var appId = request.appId().strip();
		var apiBaseUrl = validateApiBaseUrl(request.apiBaseUrl());
		var verificationToken = trimToNull(request.verificationToken());
		var now = clock.instant();

		var saved = transactionTemplate.execute(status -> {
			var existing = mapper.selectAccount(orgId, memberId);
			if (existing == null) {
				if (!StringUtils.hasText(request.appSecret())) {
					throw new FeishuWorkflowException("首次配置请填写飞书开放平台的 App Secret");
				}
				var row = new FeishuBotAccountRow();
				row.setOrganizationId(orgId);
				row.setMemberId(memberId);
				row.setUserId(actor.userId());
				row.setAppId(appId);
				row.setEncryptedAppSecret(secretCipher.encrypt(orgId, request.appSecret().strip()));
				row.setVerificationToken(verificationToken);
				row.setEncryptedEncryptKey(StringUtils.hasText(request.encryptKey())
						? secretCipher.encrypt(orgId, request.encryptKey().strip())
						: null);
				row.setApiBaseUrl(apiBaseUrl);
				row.setEnabled(request.enabled());
				row.setLastError(null);
				row.setVersion(0L);
				row.setCreatedAt(now);
				row.setUpdatedAt(now);
				mapper.insertAccount(row);
			}
			else {
				if (request.version() != null && request.version() != existing.getVersion()) {
					throw new OptimisticLockingFailureException("飞书配置已被修改，请刷新后重试");
				}
				var cipherOrgId = existing.getOrganizationId();
				existing.setAppId(appId);
				if (StringUtils.hasText(request.appSecret())) {
					existing.setEncryptedAppSecret(secretCipher.encrypt(cipherOrgId, request.appSecret().strip()));
				}
				if (verificationToken != null) {
					existing.setVerificationToken(verificationToken);
				}
				if (StringUtils.hasText(request.encryptKey())) {
					existing.setEncryptedEncryptKey(secretCipher.encrypt(cipherOrgId, request.encryptKey().strip()));
				}
				existing.setApiBaseUrl(apiBaseUrl);
				existing.setEnabled(request.enabled());
				existing.setLastError(null);
				existing.setUpdatedAt(now);
				if (mapper.updateAccount(existing) == 0) {
					throw new OptimisticLockingFailureException("飞书配置已被修改，请刷新后重试");
				}
			}
			return mapper.selectAccount(orgId, memberId);
		});
		botClient.invalidateToken(apiBaseUrl, appId);
		return toAccountResponse(orgId, actor.userId() != null ? actor.userId() : memberId, saved);
	}

	public FeishuAccountTestResponse testAccount(AuthPrincipal actor) {
		BusinessAccess.requireWriter(actor);
		var orgId = actor.organizationId();
		var memberId = actor.memberId();
		var account = requireConfiguredAccount(orgId, memberId);
		var appSecret = secretCipher.decrypt(account.getOrganizationId(), account.getEncryptedAppSecret());
		var now = clock.instant();
		try {
			var info = botClient.getBotInfo(account.getApiBaseUrl(), account.getAppId(), appSecret);
			transactionTemplate.executeWithoutResult(status -> mapper.updateAccountProfile(
					account.getOrganizationId(), account.getMemberId(), info.openId(), info.appName(), null, now));
			return new FeishuAccountTestResponse(
					true,
					info.openId(),
					info.appName(),
					"连接成功，已识别飞书机器人「" + info.appName() + "」");
		}
		catch (FeishuWorkflowException exception) {
			var errorMsg = truncate(exception.getMessage(), 480);
			transactionTemplate.executeWithoutResult(status -> mapper.updateAccountProfile(
					account.getOrganizationId(), account.getMemberId(), null, null, errorMsg, now));
			throw exception;
		}
	}

	public IPage<FeishuConversationResponse> findConversations(
			AuthPrincipal actor, String filter, String query, int page, int size) {
		var orgId = BusinessAccess.organizationId(actor);
		var rows = mapper.selectConversations(
				Page.of(page + 1L, size),
				orgId,
				actor.memberId(),
				false,
				normalizeFilter(filter),
				trimToNull(query));
		return rows.convert(FeishuConversationResponse::from);
	}

	public List<FeishuMessageResponse> getMessages(AuthPrincipal actor, UUID conversationId) {
		BusinessAccess.organizationId(actor);
		var conversation = requireConversation(actor, conversationId);
		var convOrgId = conversation.getOrganizationId();
		if (conversation.getUnreadCount() > 0) {
			var now = clock.instant();
			transactionTemplate.executeWithoutResult(status ->
					mapper.markConversationRead(convOrgId, conversationId, now));
		}
		return mapper.selectConversationMessages(convOrgId, conversationId, 200)
				.stream()
				.map(FeishuMessageResponse::from)
				.toList();
	}

	public FeishuConversationResponse linkCustomer(
			AuthPrincipal actor, UUID conversationId, FeishuLinkRequest request) {
		BusinessAccess.requireWriter(actor);
		var orgId = actor.organizationId();
		var conversation = requireConversation(actor, conversationId);
		var crossOrg = !conversation.getOrganizationId().equals(orgId);
		if (crossOrg && conversation.getCustomerId() != null) {
			throw new FeishuWorkflowException("该飞书会话已关联至原团队的客户档案，无法跨团队重复绑定");
		}
		var customer = mapper.selectCustomer(orgId, request.customerId());
		if (customer == null) {
			throw new ResponseStatusException(HttpStatus.NOT_FOUND, "未找到对应的客户档案");
		}
		var now = clock.instant();
		var ownerId = customer.ownerMemberId() != null ? customer.ownerMemberId() : actor.memberId();
		var nextStatus = "REPLIED".equals(conversation.getStatus()) ? "REPLIED" : "OPEN";

		var updated = transactionTemplate.execute(status -> {
			if (crossOrg) {
				var sourceOrgId = conversation.getOrganizationId();
				var claimed = mapper.claimConversationToOrg(
						sourceOrgId, conversationId, orgId, ownerId, customer.id(), nextStatus, now);
				if (claimed == 0) {
					throw new FeishuWorkflowException("该飞书会话已在当前团队存在同 chatId 记录或已被关联，请刷新后重试");
				}
				mapper.migrateConversationMessagesToOrg(sourceOrgId, conversationId, orgId, actor.memberId());
				conversation.setOrganizationId(orgId);
			}
			else {
				mapper.linkConversationCustomer(orgId, conversationId, customer.id(), ownerId, nextStatus, now);
			}
			backfillInteractions(orgId, conversation, customer.id(), now);
			return mapper.selectConversation(orgId, conversationId);
		});
		return FeishuConversationResponse.from(updated);
	}

	public FeishuConversationResponse createLeadFromConversation(
			AuthPrincipal actor, UUID conversationId, FeishuCreateLeadRequest request) {
		BusinessAccess.requireWriter(actor);
		var orgId = actor.organizationId();
		var conversation = requireConversation(actor, conversationId);
		var crossOrg = !conversation.getOrganizationId().equals(orgId);
		if (crossOrg && conversation.getCustomerId() != null) {
			throw new FeishuWorkflowException("该飞书会话已关联至原团队客户，无法在当前团队重复建线索关联");
		}
		var nextAction = StringUtils.hasText(request.nextAction())
				? request.nextAction().strip()
				: "跟进飞书客户询盘（" + conversation.getDisplayName() + "）";

		var lead = leadService.createLead(actor, new LeadUpsertRequest(
				request.company().strip(),
				trimToNull(request.industry()),
				request.contactName().strip(),
				trimToNull(request.contactEmail()),
				trimToNull(request.contactPhone()),
				trimToNull(request.contactTitle()),
				CustomerSource.API,
				LeadStatus.NEW,
				actor.memberId(),
				70,
				nextAction,
				null));

		var now = clock.instant();
		var nextStatus = "REPLIED".equals(conversation.getStatus()) ? "REPLIED" : "OPEN";
		var updated = transactionTemplate.execute(status -> {
			if (crossOrg) {
				var sourceOrgId = conversation.getOrganizationId();
				var claimed = mapper.claimConversationToOrg(
						sourceOrgId, conversationId, orgId, actor.memberId(), lead.id(), nextStatus, now);
				if (claimed == 0) {
					throw new FeishuWorkflowException("线索已创建，但当前团队已存在同 chatId 会话，请刷新列表核对");
				}
				mapper.migrateConversationMessagesToOrg(sourceOrgId, conversationId, orgId, actor.memberId());
				conversation.setOrganizationId(orgId);
			}
			else {
				mapper.linkConversationCustomer(orgId, conversationId, lead.id(), actor.memberId(), nextStatus, now);
			}
			backfillInteractions(orgId, conversation, lead.id(), now);
			return mapper.selectConversation(orgId, conversationId);
		});
		return FeishuConversationResponse.from(updated);
	}

	public FeishuAnalysisResponse analyzeConversation(AuthPrincipal actor, UUID conversationId) {
		BusinessAccess.requireWriter(actor);
		var orgId = actor.organizationId();
		var conversation = requireConversation(actor, conversationId);
		var messages = mapper.selectConversationMessages(conversation.getOrganizationId(), conversationId, 40);
		if (messages.isEmpty()) {
			throw new FeishuWorkflowException("当前飞书会话暂无消息可供分析");
		}
		aiModelService.requireAvailableTokenQuota(orgId, actor.memberId());
		var runtime = aiModelService.requireRuntimeConfiguration(orgId, actor.memberId());

		var buyerContext = buildBuyerContext(conversation);
		var transcript = buildTranscript(messages);
		var promptContext = buyerContext + "\n请以 JSON 格式输出分析，包含字段：summary（中文简述客户核心诉求与采购意向）, "
				+ "sentiment（POSITIVE/NEUTRAL/URGENT/NEGATIVE）, intentLevel（HIGH/MEDIUM/LOW）, "
				+ "keySignals（字符串数组，如产品型号/采购数量/预算/交期要求等）, risks（字符串数组）, "
				+ "nextAction（中文建议下一步动作）, suggestedLanguage（推荐回复语种代码，默认 ZH，外籍客户可用 EN 等）。";

		var startedAt = clock.instant();
		var result = aiOrchestrationClient.analyzeChat(runtime, promptContext, transcript);
		var completedAt = clock.instant();
		var usedModel = StringUtils.hasText(result.model()) ? result.model() : runtime.model();
		var usage = result.usage() != null ? result.usage() : new ModelUsage(0, 0, 0, 0L, null);

		recordModelCall(
				orgId,
				actor.memberId(),
				conversation.getOrganizationId().equals(orgId) ? conversation.getCustomerId() : null,
				"FEISHU_ANALYSIS",
				runtime.provider(),
				usedModel,
				result.providerRequestId(),
				usage,
				Duration.between(startedAt, completedAt).toMillis(),
				transcript,
				result.content(),
				Map.of("conversationId", conversationId.toString(), "messageCount", messages.size()),
				Map.of("content", truncate(result.content(), 2000)),
				startedAt,
				completedAt);

		var inboundTexts = messages.stream()
				.filter(item -> "INBOUND".equals(item.getDirection()))
				.map(FeishuMessageRow::getBodyText)
				.toList();
		var detectedFallbackLang = ConversationLanguageDetector.resolveTargetLanguage(
				"AUTO", null, inboundTexts, null, "ZH");
		return parseAnalysis(result.content(), detectedFallbackLang, usedModel);
	}

	public FeishuDraftResponse draftReply(
			AuthPrincipal actor, UUID conversationId, FeishuDraftRequest request) {
		BusinessAccess.requireWriter(actor);
		var orgId = actor.organizationId();
		var conversation = requireConversation(actor, conversationId);
		var messages = mapper.selectConversationMessages(conversation.getOrganizationId(), conversationId, 30);
		if (messages.isEmpty()) {
			throw new FeishuWorkflowException("当前飞书会话暂无客户消息，无法起草回复");
		}
		aiModelService.requireAvailableTokenQuota(orgId, actor.memberId());
		var runtime = aiModelService.requireRuntimeConfiguration(orgId, actor.memberId());

		var useKb = request != null && request.useKnowledgeBase();
		var extraInstruction = request == null ? null : trimToNull(request.extraInstruction());
		var replyToMessageId = request == null ? null : trimToNull(request.replyToFeishuMessageId());
		FeishuMessageRow quotedMessage = replyToMessageId == null ? null : messages.stream()
				.filter(item -> replyToMessageId.equals(item.getFeishuMessageId()))
				.findFirst()
				.orElse(null);

		var inboundTexts = messages.stream()
				.filter(item -> "INBOUND".equals(item.getDirection()))
				.map(FeishuMessageRow::getBodyText)
				.toList();
		var quotedText = quotedMessage != null ? quotedMessage.getBodyText() : null;
		var targetLang = ConversationLanguageDetector.resolveTargetLanguage(
				request != null ? request.targetLanguage() : null,
				quotedText,
				inboundTexts,
				null,
				"ZH");

		var kbSources = new ArrayList<String>();
		var verifiedKnowledge = new StringBuilder();
		if (useKb) {
			var queryText = ConversationLanguageDetector.extractLatestSubstantiveText(quotedText, inboundTexts);
			if (StringUtils.hasText(queryText)) {
				try {
					var answer = knowledgeService.ask(actor, new KnowledgeQueryRequest(truncate(queryText, 1500), null));
					if (answer != null && StringUtils.hasText(answer.content())
							&& answer.sources() != null && !answer.sources().isEmpty()) {
						verifiedKnowledge.append("知识库参考摘要：\n").append(answer.content()).append("\n");
						answer.sources().stream()
								.map(source -> source.title())
								.filter(StringUtils::hasText)
								.distinct()
								.limit(5)
								.forEach(kbSources::add);
					}
				}
				catch (Exception exception) {
					log.debug("飞书起草回复检索知识库时跳过: {}", exception.getMessage());
				}
			}
		}

		var prompt = buildDraftPrompt(conversation, messages, targetLang, extraInstruction, quotedMessage);
		var verifiedContext = verifiedKnowledge.isEmpty()
				? buildBuyerContext(conversation)
				: buildBuyerContext(conversation) + "\n\n" + verifiedKnowledge;

		var startedAt = clock.instant();
		var chunks = aiOrchestrationClient
				.streamAssistantReplyWithUsage(runtime, prompt, verifiedContext, "DRAFT", List.of())
				.collectList()
				.block();
		var completedAt = clock.instant();

		var textBuilder = new StringBuilder();
		ModelUsage finalUsage = null;
		String providerRequestId = null;
		String usedModel = runtime.model();
		if (chunks != null) {
			for (var chunk : chunks) {
				if (StringUtils.hasText(chunk.text())) {
					textBuilder.append(chunk.text());
				}
				if (chunk.usage() != null) {
					finalUsage = chunk.usage();
				}
				if (StringUtils.hasText(chunk.providerRequestId())) {
					providerRequestId = chunk.providerRequestId();
				}
				if (StringUtils.hasText(chunk.model())) {
					usedModel = chunk.model();
				}
			}
		}
		var draftText = DraftReplySanitizer.sanitize(textBuilder.toString());
		if (!StringUtils.hasText(draftText)) {
			throw new FeishuWorkflowException("AI 未能生成有效回复草稿，请稍后重试");
		}
		var usage = finalUsage != null ? finalUsage : new ModelUsage(0, 0, 0, 0L, null);
		recordModelCall(
				orgId,
				actor.memberId(),
				conversation.getOrganizationId().equals(orgId) ? conversation.getCustomerId() : null,
				"FEISHU_DRAFT",
				runtime.provider(),
				usedModel,
				providerRequestId,
				usage,
				Duration.between(startedAt, completedAt).toMillis(),
				prompt,
				draftText,
				Map.of("conversationId", conversationId.toString(), "language", targetLang, "useKnowledgeBase", useKb),
				Map.of("draft", truncate(draftText, 2000)),
				startedAt,
				completedAt);

		return new FeishuDraftResponse(draftText, targetLang, kbSources, usedModel);
	}

	public FeishuMessageResponse sendMessage(
			AuthPrincipal actor, UUID conversationId, FeishuSendRequest request) {
		BusinessAccess.requireWriter(actor);
		var orgId = actor.organizationId();
		var conversation = requireConversation(actor, conversationId);
		var convOrgId = conversation.getOrganizationId();
		var convSenderMemberId = convOrgId.equals(orgId)
				? actor.memberId()
				: (conversation.getOwnerMemberId() != null ? conversation.getOwnerMemberId() : actor.memberId());
		var account = requireConfiguredAccount(orgId, actor.memberId());
		if (!account.isEnabled()) {
			throw new FeishuWorkflowException("飞书机器人当前处于停用状态，请先在设置中启用");
		}
		var text = request.text().strip();
		var replyToMessageId = trimToNull(request.replyToFeishuMessageId());
		var appSecret = secretCipher.decrypt(account.getOrganizationId(), account.getEncryptedAppSecret());
		var now = clock.instant();

		var messageRow = new FeishuMessageRow();
		messageRow.setId(UUID.randomUUID());
		messageRow.setOrganizationId(convOrgId);
		messageRow.setConversationId(conversationId);
		messageRow.setDirection("OUTBOUND");
		messageRow.setMessageType("TEXT");
		messageRow.setBodyText(text);
		messageRow.setDeliveryStatus("SENDING");
		messageRow.setSenderMemberId(convSenderMemberId);
		messageRow.setSenderMemberName(actor.displayName());
		messageRow.setReplyToFeishuMessageId(replyToMessageId);
		messageRow.setOccurredAt(now);
		messageRow.setCreatedAt(now);

		transactionTemplate.executeWithoutResult(status -> mapper.insertOutboundMessage(messageRow));

		try {
			var sentMessageId = botClient.sendTextMessage(
					account.getApiBaseUrl(), account.getAppId(), appSecret, conversation.getChatId(), text, replyToMessageId);
			var sentAt = clock.instant();
			var preview = preview(text);

			transactionTemplate.executeWithoutResult(status -> {
				UUID interactionId = null;
				if (conversation.getCustomerId() != null
						&& InteractionSyncFilter.shouldRecordAsInteraction("OUTBOUND", "TEXT", text, convSenderMemberId)) {
					var candidateId = UUID.randomUUID();
					var externalId = sentMessageId != null
							? "fs:" + conversation.getChatId() + ":" + sentMessageId
							: "fs:" + conversation.getChatId() + ":" + messageRow.getId();
					if (mapper.insertInteraction(
							candidateId,
							convOrgId,
							conversation.getCustomerId(),
							"OUTBOUND",
							"飞书回复 · " + conversation.getDisplayName(),
							text,
							preview,
							externalId,
							sentAt,
							sentAt) > 0) {
						interactionId = candidateId;
						mapper.touchCustomerLastInteraction(convOrgId, conversation.getCustomerId(), sentAt, sentAt);
					}
				}
				mapper.updateOutboundResult(convOrgId, messageRow.getId(), sentMessageId, "SENT", null, interactionId);
				mapper.updateConversationOutbound(convOrgId, conversationId, "REPLIED", sentAt, preview, sentAt);
				messageRow.setFeishuMessageId(sentMessageId);
				messageRow.setDeliveryStatus("SENT");
				messageRow.setInteractionId(interactionId);
			});
			if (eventHub != null) {
				var userId = actor.userId() != null ? actor.userId() : actor.memberId();
				eventHub.publish(userId, "FEISHU", conversationId, "OUTBOUND_MESSAGE");
			}
			return FeishuMessageResponse.from(messageRow);
		}
		catch (FeishuWorkflowException exception) {
			var errorMsg = truncate(exception.getMessage(), 480);
			transactionTemplate.executeWithoutResult(status ->
					mapper.updateOutboundResult(convOrgId, messageRow.getId(), null, "FAILED", errorMsg, null));
			throw exception;
		}
	}

	private void backfillInteractions(
			UUID orgId, FeishuConversationRow conversation, UUID customerId, Instant now) {
		var messages = mapper.selectConversationMessages(orgId, conversation.getId(), 200);
		Instant latestOccurredAt = null;
		for (var message : messages) {
			if (message.getInteractionId() != null) {
				continue;
			}
			if (!"RECEIVED".equals(message.getDeliveryStatus()) && !"SENT".equals(message.getDeliveryStatus())) {
				continue;
			}
			if (!InteractionSyncFilter.shouldRecordAsInteraction(
					message.getDirection(), message.getMessageType(), message.getBodyText(), message.getSenderMemberId())) {
				continue;
			}
			var interactionId = UUID.randomUUID();
			var externalId = message.getFeishuMessageId() != null
					? "fs:" + conversation.getChatId() + ":" + message.getFeishuMessageId()
					: "fs:" + conversation.getChatId() + ":" + message.getId();
			var subject = "INBOUND".equals(message.getDirection())
					? "飞书客户消息 · " + conversation.getDisplayName()
					: "飞书回复 · " + conversation.getDisplayName();
			if (mapper.insertInteraction(
					interactionId,
					orgId,
					customerId,
					message.getDirection(),
					subject,
					message.getBodyText(),
					preview(message.getBodyText()),
					externalId,
					message.getOccurredAt(),
					now) > 0) {
				mapper.attachMessageInteraction(orgId, message.getId(), interactionId);
				if (latestOccurredAt == null || message.getOccurredAt().isAfter(latestOccurredAt)) {
					latestOccurredAt = message.getOccurredAt();
				}
			}
		}
		if (latestOccurredAt != null) {
			mapper.touchCustomerLastInteraction(orgId, customerId, latestOccurredAt, now);
		}
	}

	private FeishuBotAccountRow requireConfiguredAccount(UUID organizationId, UUID memberId) {
		var account = mapper.selectAccount(organizationId, memberId);
		if (account == null || !StringUtils.hasText(account.getAppId()) || !StringUtils.hasText(account.getEncryptedAppSecret())) {
			throw new FeishuWorkflowException("请先在个人设置中保存你的飞书 App ID 与 App Secret");
		}
		return account;
	}

	private FeishuConversationRow requireConversation(AuthPrincipal actor, UUID conversationId) {
		var conversation = mapper.selectConversationForUser(actor.organizationId(), actor.memberId(), conversationId);
		if (conversation == null) {
			throw new ResponseStatusException(HttpStatus.NOT_FOUND, "未找到对应的飞书会话");
		}
		return conversation;
	}

	private FeishuAccountResponse toAccountResponse(UUID organizationId, UUID memberId, FeishuBotAccountRow row) {
		var recommendedWebhookPath = "/api/public/feishu/webhook/" + memberId;
		if (row == null) {
			return new FeishuAccountResponse(
					false,
					organizationId,
					"",
					false,
					false,
					false,
					properties.resolvedDefaultApiBaseUrl(),
					null,
					null,
					recommendedWebhookPath,
					false,
					null,
					null,
					0L,
					null);
		}
		return new FeishuAccountResponse(
				StringUtils.hasText(row.getAppId()) && StringUtils.hasText(row.getEncryptedAppSecret()),
				organizationId,
				row.getAppId() == null ? "" : row.getAppId(),
				StringUtils.hasText(row.getEncryptedAppSecret()),
				StringUtils.hasText(row.getVerificationToken()),
				StringUtils.hasText(row.getEncryptedEncryptKey()),
				StringUtils.hasText(row.getApiBaseUrl()) ? row.getApiBaseUrl() : properties.resolvedDefaultApiBaseUrl(),
				row.getBotOpenId(),
				row.getBotName(),
				recommendedWebhookPath,
				row.isEnabled(),
				row.getLastEventAt(),
				row.getLastError(),
				row.getVersion(),
				row.getUpdatedAt());
	}

	private FeishuAnalysisResponse parseAnalysis(String rawContent, String fallbackLang, String model) {
		var parsed = ConversationAnalysisParser.parse(
				objectMapper,
				rawContent,
				fallbackLang,
				"建议尽快确认客户具体型号、数量与交付周期并给出方案报价",
				"建议尽快与客户确认采购清单、预算范围和交付时间");
		return new FeishuAnalysisResponse(
				parsed.summary(),
				parsed.sentiment(),
				parsed.intentLevel(),
				parsed.keySignals(),
				parsed.risks(),
				parsed.nextAction(),
				parsed.suggestedLanguage(),
				model);
	}

	private static String buildBuyerContext(FeishuConversationRow conversation) {
		var isGroup = "GROUP".equalsIgnoreCase(conversation.getChatType());
		var builder = new StringBuilder();
		builder.append("渠道：").append(isGroup ? "飞书外部客户群聊" : "飞书客户私聊").append("\n");
		builder.append(isGroup ? "群聊名称：" : "客户称呼：").append(conversation.getDisplayName()).append("\n");
		if (StringUtils.hasText(conversation.getCustomerName())) {
			builder.append("已关联 CRM 客户：").append(conversation.getCustomerName()).append("\n");
		}
		else {
			builder.append("CRM 状态：尚未建档的新客户询盘\n");
		}
		return builder.toString();
	}

	private static String buildTranscript(List<FeishuMessageRow> messages) {
		var builder = new StringBuilder();
		for (var msg : messages) {
			String speaker;
			if ("INBOUND".equals(msg.getDirection())) {
				speaker = StringUtils.hasText(msg.getSenderDisplayName()) ? "客户·" + msg.getSenderDisplayName() : "客户";
			}
			else {
				speaker = StringUtils.hasText(msg.getSenderMemberName()) ? "我方·" + msg.getSenderMemberName() : "我方销售";
			}
			builder.append("[").append(speaker).append("] ").append(msg.getBodyText()).append("\n");
		}
		return builder.toString();
	}

	private static String buildDraftPrompt(
			FeishuConversationRow conversation,
			List<FeishuMessageRow> messages,
			String targetLang,
			String extraInstruction,
			FeishuMessageRow quotedMessage) {
		var languageLabel = switch (targetLang) {
			case "EN" -> "专业商务英语（English）";
			case "JA" -> "专业商务日语（Japanese）";
			case "ES" -> "西班牙语（Spanish）";
			case "DE" -> "德语（German）";
			case "FR" -> "法语（French）";
			case "RU" -> "俄语（Russian）";
			default -> "专业得体的简体中文";
		};
		var isGroup = "GROUP".equalsIgnoreCase(conversation.getChatType());
		var builder = new StringBuilder();
		builder.append("你是一名专业高效的 B2B 销售顾问。请根据下面的飞书")
				.append(isGroup ? "外部客户群聊" : "单聊")
				.append("记录，直接起草一条可直接发送的即时消息回复。\n");
		builder.append("要求：\n");
		builder.append("1. 使用").append(languageLabel).append("撰写，语气真诚专业、重点清晰，适合飞书聊天阅读。\n");
		builder.append("2. 绝不编造未在知识库或上下文中出现的价格、交期或合同条款；如需补充型号/数量/部署方式，礼貌引导客户确认。\n");
		builder.append("3. 只输出一条可直接发送给客户的纯文本回复正文；严禁输出 Markdown 标题/加粗/列表模板、分析汇报、前后解释语或下一步建议。\n");
		if (quotedMessage != null) {
			var targetSpeaker = StringUtils.hasText(quotedMessage.getSenderDisplayName())
					? quotedMessage.getSenderDisplayName()
					: conversation.getDisplayName();
			builder.append("4. 本次为精准引用回复，请直接针对 ").append(targetSpeaker)
					.append(" 提出的这条消息作答：\"").append(quotedMessage.getBodyText()).append("\"\n");
		}
		if (StringUtils.hasText(extraInstruction)) {
			builder.append(quotedMessage != null ? "5. " : "4. ")
					.append("销售补充要求：").append(extraInstruction).append("\n");
		}
		builder.append("\n").append(isGroup ? "群聊名称：" : "客户称呼：").append(conversation.getDisplayName());
		builder.append("\n最近对话：\n").append(buildTranscript(messages));
		return builder.toString();
	}

	private void recordModelCall(
			UUID organizationId,
			UUID memberId,
			UUID customerId,
			String purpose,
			String provider,
			String model,
			String providerRequestId,
			ModelUsage usage,
			long latencyMs,
			String inputText,
			String outputText,
			Map<String, Object> inputSnapshot,
			Map<String, Object> outputSnapshot,
			Instant startedAt,
			Instant completedAt) {
		try {
			modelCallRecorder.record(new ModelCallRecordRequest(
					organizationId,
					memberId,
					null,
					null,
					customerId,
					purpose,
					provider,
					model,
					providerRequestId,
					"feishu-v1",
					"v1",
					"SUCCEEDED",
					1,
					usage,
					Math.max(latencyMs, 0L),
					sha256(inputText),
					sha256(outputText),
					inputSnapshot,
					outputSnapshot,
					null,
					null,
					startedAt,
					completedAt));
		}
		catch (Exception exception) {
			log.warn("记录飞书 AI 模型调用日志失败: {}", exception.getMessage());
		}
	}

	private String validateApiBaseUrl(String rawUrl) {
		var candidate = StringUtils.hasText(rawUrl)
				? FeishuBotClient.normalizeBaseUrl(rawUrl)
				: properties.resolvedDefaultApiBaseUrl();
		try {
			var uri = URI.create(candidate);
			var scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
			var host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
			var isLocalHttp = "http".equals(scheme) && ("localhost".equals(host) || "127.0.0.1".equals(host));
			if (!"https".equals(scheme) && !isLocalHttp) {
				throw new FeishuWorkflowException("飞书 API 地址必须使用 https:// 协议");
			}
			if (!StringUtils.hasText(host)) {
				throw new FeishuWorkflowException("飞书 API 地址缺少有效域名");
			}
			return candidate;
		}
		catch (IllegalArgumentException exception) {
			throw new FeishuWorkflowException("飞书 API 地址格式无效");
		}
	}

	private static void requireAdmin(AuthPrincipal actor) {
		BusinessAccess.organizationId(actor);
		if (actor.role() == null || !ADMIN_ROLES.contains(actor.role())) {
			throw new AccessDeniedException("仅组织负责人或管理员可管理飞书机器人配置");
		}
	}

	private static boolean hasTeamScope(AuthPrincipal actor) {
		return actor != null && actor.role() != null && TEAM_SCOPE_ROLES.contains(actor.role());
	}

	private static String normalizeFilter(String filter) {
		if (!StringUtils.hasText(filter)) {
			return "PENDING";
		}
		return switch (filter.strip().toUpperCase(Locale.ROOT)) {
			case "UNMATCHED", "REPLIED", "ALL" -> filter.strip().toUpperCase(Locale.ROOT);
			default -> "PENDING";
		};
	}

	private static String stripCodeFence(String text) {
		if (!StringUtils.hasText(text)) return "";
		var trimmed = text.strip();
		if (trimmed.startsWith("```")) {
			var firstNewline = trimmed.indexOf('\n');
			if (firstNewline > 0) trimmed = trimmed.substring(firstNewline + 1);
			if (trimmed.endsWith("```")) trimmed = trimmed.substring(0, trimmed.length() - 3);
		}
		return trimmed.strip();
	}

	private static String preview(String text) {
		if (!StringUtils.hasText(text)) return "";
		var normalized = text.replaceAll("\\s+", " ").strip();
		return normalized.length() <= 160 ? normalized : normalized.substring(0, 157) + "...";
	}

	private static String trimToNull(String value) {
		return StringUtils.hasText(value) ? value.strip() : null;
	}

	private static String truncate(String value, int maxLength) {
		if (!StringUtils.hasText(value)) return null;
		var clean = value.strip();
		return clean.length() <= maxLength ? clean : clean.substring(0, maxLength);
	}

	private static String sha256(String input) {
		try {
			var digest = MessageDigest.getInstance("SHA-256");
			return HexFormat.of().formatHex(digest.digest((input == null ? "" : input).getBytes(StandardCharsets.UTF_8)));
		}
		catch (NoSuchAlgorithmException exception) {
			return "";
		}
	}
}
