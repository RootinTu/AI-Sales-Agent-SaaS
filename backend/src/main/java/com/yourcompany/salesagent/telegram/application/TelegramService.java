package com.yourcompany.salesagent.telegram.application;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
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
import com.yourcompany.salesagent.knowledge.api.KnowledgeQueryRequest;
import com.yourcompany.salesagent.knowledge.application.KnowledgeService;
import com.yourcompany.salesagent.lead.api.LeadUpsertRequest;
import com.yourcompany.salesagent.lead.application.LeadService;
import com.yourcompany.salesagent.lead.domain.LeadStatus;
import com.yourcompany.salesagent.shared.security.SecretCipher;
import com.yourcompany.salesagent.telegram.api.TelegramAccountRequest;
import com.yourcompany.salesagent.telegram.api.TelegramAccountResponse;
import com.yourcompany.salesagent.telegram.api.TelegramAccountTestResponse;
import com.yourcompany.salesagent.telegram.api.TelegramAnalysisResponse;
import com.yourcompany.salesagent.telegram.api.TelegramConversationResponse;
import com.yourcompany.salesagent.telegram.api.TelegramCreateLeadRequest;
import com.yourcompany.salesagent.telegram.api.TelegramDraftRequest;
import com.yourcompany.salesagent.telegram.api.TelegramDraftResponse;
import com.yourcompany.salesagent.telegram.api.TelegramLinkRequest;
import com.yourcompany.salesagent.telegram.api.TelegramMessageResponse;
import com.yourcompany.salesagent.telegram.api.TelegramSendRequest;
import com.yourcompany.salesagent.telegram.api.TelegramSyncResponse;
import com.yourcompany.salesagent.telegram.config.TelegramProperties;
import com.yourcompany.salesagent.telegram.infrastructure.TelegramBotAccountRow;
import com.yourcompany.salesagent.telegram.infrastructure.TelegramBotClient;
import com.yourcompany.salesagent.telegram.infrastructure.TelegramConversationRow;
import com.yourcompany.salesagent.telegram.infrastructure.TelegramMapper;
import com.yourcompany.salesagent.telegram.infrastructure.TelegramMessageRow;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Telegram 外贸客服核心业务服务：
 * Bot 账号配置、Webhook 绑定/解绑、会话收件箱、建线索与客户关联、AI 意向分析、AI 多语种起草与人工确认直发。
 */
@Service
public class TelegramService {

	private static final Logger log = LoggerFactory.getLogger(TelegramService.class);
	private static final Set<String> ADMIN_ROLES = Set.of("OWNER", "ADMIN");
	private static final Set<String> TEAM_SCOPE_ROLES = Set.of("OWNER", "ADMIN", "MANAGER");
	private static final SecureRandom SECURE_RANDOM = new SecureRandom();
	private static final String DEFAULT_WELCOME = "Hello! Thanks for reaching out. Please share the products, quantity, and destination port you are interested in, and our sales specialist will reply shortly.";

	private final TelegramMapper mapper;
	private final TelegramProperties properties;
	private final TelegramBotClient botClient;
	private final TelegramUpdateService updateService;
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

	public TelegramService(
			TelegramMapper mapper,
			TelegramProperties properties,
			TelegramBotClient botClient,
			TelegramUpdateService updateService,
			SecretCipher secretCipher,
			LeadService leadService,
			AiModelService aiModelService,
			AiOrchestrationClient aiOrchestrationClient,
			ModelCallRecorder modelCallRecorder,
			KnowledgeService knowledgeService,
			ObjectMapper objectMapper,
			PlatformTransactionManager transactionManager,
			Clock clock) {
		this(mapper, properties, botClient, updateService, secretCipher, leadService, aiModelService,
				aiOrchestrationClient, modelCallRecorder, knowledgeService, objectMapper, transactionManager, clock, null);
	}

	@Autowired
	public TelegramService(
			TelegramMapper mapper,
			TelegramProperties properties,
			TelegramBotClient botClient,
			TelegramUpdateService updateService,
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
		this.updateService = updateService;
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

	public TelegramAccountResponse getAccount(AuthPrincipal actor) {
		var orgId = BusinessAccess.organizationId(actor);
		var memberId = actor.memberId();
		var row = mapper.selectAccount(orgId, memberId);
		return toAccountResponse(orgId, actor.userId() != null ? actor.userId() : memberId, row);
	}

	public TelegramAccountResponse saveAccount(AuthPrincipal actor, TelegramAccountRequest request) {
		BusinessAccess.requireWriter(actor);
		var orgId = actor.organizationId();
		var memberId = actor.memberId();
		var apiBaseUrl = validateApiBaseUrl(request.apiBaseUrl());
		var welcomeMessage = trimToNull(request.welcomeMessage());
		var now = clock.instant();

		var saved = transactionTemplate.execute(status -> {
			var existing = mapper.selectAccount(orgId, memberId);
			if (existing == null) {
				if (!StringUtils.hasText(request.botToken())) {
					throw new TelegramWorkflowException("首次配置请填写 @BotFather 下发的 Bot Token");
				}
				var row = new TelegramBotAccountRow();
				row.setOrganizationId(orgId);
				row.setMemberId(memberId);
				row.setUserId(actor.userId());
				row.setEncryptedBotToken(secretCipher.encrypt(orgId, request.botToken().strip()));
				row.setApiBaseUrl(apiBaseUrl);
				row.setWebhookSecret(generateWebhookSecret());
				row.setWelcomeMessage(welcomeMessage != null ? welcomeMessage : DEFAULT_WELCOME);
				row.setEnabled(request.enabled());
				row.setPollingEnabled(request.pollingEnabled());
				row.setLastError(null);
				row.setVersion(0L);
				row.setCreatedAt(now);
				row.setUpdatedAt(now);
				mapper.insertAccount(row);
			}
			else {
				if (request.version() != null && request.version() != existing.getVersion()) {
					throw new OptimisticLockingFailureException("Telegram 配置已被修改，请刷新后重试");
				}
				if (StringUtils.hasText(request.botToken())) {
					existing.setEncryptedBotToken(secretCipher.encrypt(existing.getOrganizationId(), request.botToken().strip()));
				}
				existing.setApiBaseUrl(apiBaseUrl);
				if (!StringUtils.hasText(existing.getWebhookSecret())) {
					existing.setWebhookSecret(generateWebhookSecret());
				}
				existing.setWelcomeMessage(welcomeMessage);
				existing.setEnabled(request.enabled());
				existing.setPollingEnabled(request.pollingEnabled());
				if (request.enabled() && request.pollingEnabled() && StringUtils.hasText(existing.getWebhookUrl())) {
					try {
						var decryptedToken = secretCipher.decrypt(existing.getOrganizationId(), existing.getEncryptedBotToken());
						botClient.deleteWebhook(apiBaseUrl, decryptedToken);
						existing.setWebhookUrl(null);
					}
					catch (Exception exception) {
						log.warn("切换为轮询模式时自动解绑旧 Telegram Webhook 失败: {}", exception.getMessage());
					}
				}
				existing.setLastError(null);
				existing.setUpdatedAt(now);
				if (mapper.updateAccount(existing) == 0) {
					throw new OptimisticLockingFailureException("Telegram 配置已被修改，请刷新后重试");
				}
			}
			return mapper.selectAccount(orgId, memberId);
		});
		return toAccountResponse(orgId, actor.userId() != null ? actor.userId() : memberId, saved);
	}

	public TelegramAccountTestResponse testAccount(AuthPrincipal actor) {
		BusinessAccess.requireWriter(actor);
		var orgId = actor.organizationId();
		var memberId = actor.memberId();
		var account = requireConfiguredAccount(orgId, memberId);
		var token = secretCipher.decrypt(account.getOrganizationId(), account.getEncryptedBotToken());
		var now = clock.instant();
		try {
			var profile = botClient.getMe(account.getApiBaseUrl(), token);
			transactionTemplate.executeWithoutResult(status -> mapper.updateAccountProfile(
					account.getOrganizationId(), account.getMemberId(), profile.botId(), profile.username(), profile.displayName(), null, now));
			var botLink = buildBotLink(profile.username());
			return new TelegramAccountTestResponse(
					true,
					profile.botId(),
					profile.username(),
					profile.displayName(),
					botLink,
					"连接成功，已识别机器人 @" + (profile.username() != null ? profile.username() : profile.displayName()));
		}
		catch (TelegramWorkflowException exception) {
			var errorMsg = truncate(exception.getMessage(), 480);
			transactionTemplate.executeWithoutResult(status -> mapper.updateAccountProfile(
					account.getOrganizationId(), account.getMemberId(), null, null, null, errorMsg, now));
			throw exception;
		}
	}

	public TelegramAccountResponse bindWebhook(AuthPrincipal actor, String rawWebhookUrl) {
		BusinessAccess.requireWriter(actor);
		var orgId = actor.organizationId();
		var memberId = actor.memberId();
		var webhookUrl = validateWebhookUrl(rawWebhookUrl);
		var account = requireConfiguredAccount(orgId, memberId);
		var token = secretCipher.decrypt(account.getOrganizationId(), account.getEncryptedBotToken());
		var secret = StringUtils.hasText(account.getWebhookSecret()) ? account.getWebhookSecret() : generateWebhookSecret();
		botClient.setWebhook(account.getApiBaseUrl(), token, webhookUrl, secret);
		var now = clock.instant();
		var updated = transactionTemplate.execute(status -> {
			mapper.updateWebhookState(account.getOrganizationId(), account.getMemberId(), webhookUrl, secret, false, null, now);
			return mapper.selectAccount(orgId, memberId);
		});
		return toAccountResponse(orgId, actor.userId() != null ? actor.userId() : memberId, updated);
	}

	public TelegramAccountResponse unbindWebhook(AuthPrincipal actor) {
		BusinessAccess.requireWriter(actor);
		var orgId = actor.organizationId();
		var memberId = actor.memberId();
		var account = requireConfiguredAccount(orgId, memberId);
		var token = secretCipher.decrypt(account.getOrganizationId(), account.getEncryptedBotToken());
		botClient.deleteWebhook(account.getApiBaseUrl(), token);
		var now = clock.instant();
		var updated = transactionTemplate.execute(status -> {
			mapper.updateWebhookState(account.getOrganizationId(), account.getMemberId(), null, null, true, null, now);
			return mapper.selectAccount(orgId, memberId);
		});
		return toAccountResponse(orgId, actor.userId() != null ? actor.userId() : memberId, updated);
	}

	public TelegramSyncResponse syncUpdates(AuthPrincipal actor) {
		BusinessAccess.requireWriter(actor);
		var result = updateService.syncNow(actor.organizationId(), actor.memberId());
		var message = result.imported() > 0
				? "已同步 " + result.imported() + " 条新的 Telegram 客户消息"
				: "当前暂无新的 Telegram 客户消息";
		return new TelegramSyncResponse(result.imported(), result.lastUpdateId(), message);
	}

	public IPage<TelegramConversationResponse> findConversations(
			AuthPrincipal actor, String filter, String query, int page, int size) {
		var orgId = BusinessAccess.organizationId(actor);
		var normalizedFilter = normalizeFilter(filter);
		var rows = mapper.selectConversations(
				Page.of(page + 1L, size),
				orgId,
				actor.memberId(),
				false,
				normalizedFilter,
				trimToNull(query));
		return rows.convert(TelegramConversationResponse::from);
	}

	public List<TelegramMessageResponse> getMessages(AuthPrincipal actor, UUID conversationId) {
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
				.map(TelegramMessageResponse::from)
				.toList();
	}

	public TelegramConversationResponse linkCustomer(
			AuthPrincipal actor, UUID conversationId, TelegramLinkRequest request) {
		BusinessAccess.requireWriter(actor);
		var orgId = actor.organizationId();
		var conversation = requireConversation(actor, conversationId);
		var crossOrg = !conversation.getOrganizationId().equals(orgId);
		if (crossOrg && conversation.getCustomerId() != null) {
			throw new TelegramWorkflowException("该会话已关联至原团队的客户档案，无法跨团队重复绑定");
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
					throw new TelegramWorkflowException("该会话已在当前团队存在同 chatId 记录或已被关联，请刷新后重试");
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
		return TelegramConversationResponse.from(updated);
	}

	public TelegramConversationResponse createLeadFromConversation(
			AuthPrincipal actor, UUID conversationId, TelegramCreateLeadRequest request) {
		BusinessAccess.requireWriter(actor);
		var orgId = actor.organizationId();
		var conversation = requireConversation(actor, conversationId);
		var crossOrg = !conversation.getOrganizationId().equals(orgId);
		if (crossOrg && conversation.getCustomerId() != null) {
			throw new TelegramWorkflowException("该会话已关联至原团队客户，无法在当前团队重复建线索关联");
		}
		var telegramHandle = StringUtils.hasText(conversation.getUsername())
				? "@" + conversation.getUsername()
				: "chat:" + conversation.getChatId();
		var nextAction = StringUtils.hasText(request.nextAction())
				? request.nextAction().strip()
				: "跟进 Telegram 询盘（" + telegramHandle + "）";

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
					throw new TelegramWorkflowException("线索已创建，但当前团队已存在同 chatId 会话，请刷新列表核对");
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
		return TelegramConversationResponse.from(updated);
	}

	public TelegramAnalysisResponse analyzeConversation(AuthPrincipal actor, UUID conversationId) {
		BusinessAccess.requireWriter(actor);
		var orgId = actor.organizationId();
		var conversation = requireConversation(actor, conversationId);
		var messages = mapper.selectConversationMessages(conversation.getOrganizationId(), conversationId, 40);
		if (messages.isEmpty()) {
			throw new TelegramWorkflowException("当前会话暂无消息可供分析");
		}
		aiModelService.requireAvailableTokenQuota(orgId, actor.memberId());
		var runtime = aiModelService.requireRuntimeConfiguration(orgId, actor.memberId());

		var buyerContext = buildBuyerContext(conversation);
		var transcript = buildTranscript(messages);
		var promptContext = buyerContext + "\n请以 JSON 格式输出分析，包含字段：summary（中文简述客户核心诉求与采购意向）, "
				+ "sentiment（POSITIVE/NEUTRAL/URGENT/NEGATIVE）, intentLevel（HIGH/MEDIUM/LOW）, "
				+ "keySignals（字符串数组，如产品/数量/交期/目的港等）, risks（字符串数组）, "
				+ "nextAction（中文建议下一步动作）, suggestedLanguage（推荐回复语种代码，如 EN/ZH/RU/ES/DE/FR）。";

		var startedAt = clock.instant();
		var result = aiOrchestrationClient.analyzeChat(runtime, promptContext, transcript);
		var completedAt = clock.instant();
		var usedModel = StringUtils.hasText(result.model()) ? result.model() : runtime.model();
		var usage = result.usage() != null ? result.usage() : new ModelUsage(0, 0, 0, 0L, null);

		recordModelCall(
				orgId,
				actor.memberId(),
				conversation.getOrganizationId().equals(orgId) ? conversation.getCustomerId() : null,
				"TELEGRAM_ANALYSIS",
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
				.map(TelegramMessageRow::getBodyText)
				.toList();
		var detectedFallbackLang = ConversationLanguageDetector.resolveTargetLanguage(
				"AUTO", null, inboundTexts, conversation.getLanguageCode(), "EN");
		return parseAnalysis(result.content(), detectedFallbackLang, usedModel);
	}

	public TelegramDraftResponse draftReply(
			AuthPrincipal actor, UUID conversationId, TelegramDraftRequest request) {
		BusinessAccess.requireWriter(actor);
		var orgId = actor.organizationId();
		var conversation = requireConversation(actor, conversationId);
		var messages = mapper.selectConversationMessages(conversation.getOrganizationId(), conversationId, 30);
		if (messages.isEmpty()) {
			throw new TelegramWorkflowException("当前会话暂无客户消息，无法起草回复");
		}
		aiModelService.requireAvailableTokenQuota(orgId, actor.memberId());
		var runtime = aiModelService.requireRuntimeConfiguration(orgId, actor.memberId());

		var useKb = request != null && request.useKnowledgeBase();
		var extraInstruction = request == null ? null : trimToNull(request.extraInstruction());
		var replyToMessageId = request == null ? null : request.replyToTelegramMessageId();
		TelegramMessageRow quotedMessage = replyToMessageId == null ? null : messages.stream()
				.filter(item -> replyToMessageId.equals(item.getTelegramMessageId()))
				.findFirst()
				.orElse(null);

		var inboundTexts = messages.stream()
				.filter(item -> "INBOUND".equals(item.getDirection()))
				.map(TelegramMessageRow::getBodyText)
				.toList();
		var quotedText = quotedMessage != null ? quotedMessage.getBodyText() : null;
		var targetLang = ConversationLanguageDetector.resolveTargetLanguage(
				request != null ? request.targetLanguage() : null,
				quotedText,
				inboundTexts,
				conversation.getLanguageCode(),
				"EN");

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
					log.debug("Telegram 起草回复检索知识库时跳过: {}", exception.getMessage());
				}
			}
		}

		var prompt = buildDraftPrompt(conversation, messages, targetLang, extraInstruction, quotedMessage);
		var buyerContext = buildDraftBuyerContext(conversation);
		var verifiedContext = verifiedKnowledge.isEmpty()
				? buyerContext
				: buyerContext + "\n\n" + verifiedKnowledge;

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
			throw new TelegramWorkflowException("AI 未能生成有效回复草稿，请稍后重试");
		}
		var usage = finalUsage != null ? finalUsage : new ModelUsage(0, 0, 0, 0L, null);
		recordModelCall(
				orgId,
				actor.memberId(),
				conversation.getOrganizationId().equals(orgId) ? conversation.getCustomerId() : null,
				"TELEGRAM_DRAFT",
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

		return new TelegramDraftResponse(draftText, targetLang, kbSources, usedModel);
	}

	public TelegramMessageResponse sendMessage(
			AuthPrincipal actor, UUID conversationId, TelegramSendRequest request) {
		BusinessAccess.requireWriter(actor);
		var orgId = actor.organizationId();
		var conversation = requireConversation(actor, conversationId);
		var convOrgId = conversation.getOrganizationId();
		var convSenderMemberId = convOrgId.equals(orgId)
				? actor.memberId()
				: (conversation.getOwnerMemberId() != null ? conversation.getOwnerMemberId() : actor.memberId());
		var account = requireConfiguredAccount(orgId, actor.memberId());
		if (!account.isEnabled()) {
			throw new TelegramWorkflowException("Telegram Bot 当前处于停用状态，请先在设置中启用");
		}
		var text = request.text().strip();
		var replyToTelegramMessageId = request.replyToTelegramMessageId();
		var token = secretCipher.decrypt(account.getOrganizationId(), account.getEncryptedBotToken());
		var now = clock.instant();

		// 1. 短事务写入 SENDING 状态，不跨网络占用数据库连接
		var messageRow = new TelegramMessageRow();
		messageRow.setId(UUID.randomUUID());
		messageRow.setOrganizationId(convOrgId);
		messageRow.setConversationId(conversationId);
		messageRow.setDirection("OUTBOUND");
		messageRow.setMessageType("TEXT");
		messageRow.setBodyText(text);
		messageRow.setDeliveryStatus("SENDING");
		messageRow.setSenderMemberId(convSenderMemberId);
		messageRow.setSenderMemberName(actor.displayName());
		messageRow.setReplyToTelegramMessageId(replyToTelegramMessageId);
		messageRow.setOccurredAt(now);
		messageRow.setCreatedAt(now);

		transactionTemplate.executeWithoutResult(status -> mapper.insertOutboundMessage(messageRow));

		// 2. 事务外调用 Telegram Bot API 发送消息（支持群聊精准引用回复）
		try {
			var telegramMsgId = botClient.sendMessage(
					account.getApiBaseUrl(), token, conversation.getChatId(), text, replyToTelegramMessageId);
			var sentAt = clock.instant();
			var preview = preview(text);

			// 3. 短事务回写 SENT 状态并同步客户跟进记录
			transactionTemplate.executeWithoutResult(status -> {
				UUID interactionId = null;
				if (conversation.getCustomerId() != null
						&& InteractionSyncFilter.shouldRecordAsInteraction("OUTBOUND", "TEXT", text, convSenderMemberId)) {
					var candidateId = UUID.randomUUID();
					var externalId = telegramMsgId != null
							? "tg:" + conversation.getChatId() + ":" + telegramMsgId
							: "tg:" + conversation.getChatId() + ":" + messageRow.getId();
					if (mapper.insertInteraction(
							candidateId,
							convOrgId,
							conversation.getCustomerId(),
							"OUTBOUND",
							"Telegram 回复 · " + conversation.getDisplayName(),
							text,
							preview,
							externalId,
							sentAt,
							sentAt) > 0) {
						interactionId = candidateId;
						mapper.touchCustomerLastInteraction(convOrgId, conversation.getCustomerId(), sentAt, sentAt);
					}
				}
				mapper.updateOutboundResult(convOrgId, messageRow.getId(), telegramMsgId, "SENT", null, interactionId);
				mapper.updateConversationOutbound(convOrgId, conversationId, "REPLIED", sentAt, preview, sentAt);
				messageRow.setTelegramMessageId(telegramMsgId);
				messageRow.setDeliveryStatus("SENT");
				messageRow.setInteractionId(interactionId);
			});
			if (eventHub != null) {
				var userId = actor.userId() != null ? actor.userId() : actor.memberId();
				eventHub.publish(userId, "TELEGRAM", conversationId, "OUTBOUND_MESSAGE");
			}
			return TelegramMessageResponse.from(messageRow);
		}
		catch (TelegramWorkflowException exception) {
			var errorMsg = truncate(exception.getMessage(), 480);
			transactionTemplate.executeWithoutResult(status ->
					mapper.updateOutboundResult(convOrgId, messageRow.getId(), null, "FAILED", errorMsg, null));
			throw exception;
		}
	}

	private void backfillInteractions(
			UUID orgId, TelegramConversationRow conversation, UUID customerId, Instant now) {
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
			var externalId = message.getTelegramMessageId() != null
					? "tg:" + conversation.getChatId() + ":" + message.getTelegramMessageId()
					: "tg:" + conversation.getChatId() + ":" + message.getId();
			var subject = "INBOUND".equals(message.getDirection())
					? "Telegram 客户消息 · " + conversation.getDisplayName()
					: "Telegram 回复 · " + conversation.getDisplayName();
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

	private TelegramBotAccountRow requireConfiguredAccount(UUID organizationId, UUID memberId) {
		var account = mapper.selectAccount(organizationId, memberId);
		if (account == null || !StringUtils.hasText(account.getEncryptedBotToken())) {
			throw new TelegramWorkflowException("请先在个人设置中保存你的 Telegram Bot Token");
		}
		return account;
	}

	private TelegramConversationRow requireConversation(AuthPrincipal actor, UUID conversationId) {
		var conversation = mapper.selectConversationForUser(actor.organizationId(), actor.memberId(), conversationId);
		if (conversation == null) {
			throw new ResponseStatusException(HttpStatus.NOT_FOUND, "未找到对应的 Telegram 会话");
		}
		return conversation;
	}

	private TelegramAccountResponse toAccountResponse(UUID organizationId, UUID memberId, TelegramBotAccountRow row) {
		var recommendedWebhookPath = "/api/public/telegram/webhook/" + memberId;
		if (row == null) {
			return new TelegramAccountResponse(
					false,
					organizationId,
					false,
					null,
					null,
					null,
					null,
					properties.resolvedDefaultApiBaseUrl(),
					null,
					recommendedWebhookPath,
					DEFAULT_WELCOME,
					false,
					true,
					0L,
					null,
					null,
					0L,
					null);
		}
		return new TelegramAccountResponse(
				StringUtils.hasText(row.getEncryptedBotToken()),
				organizationId,
				StringUtils.hasText(row.getEncryptedBotToken()),
				row.getBotId(),
				row.getBotUsername(),
				row.getBotDisplayName(),
				buildBotLink(row.getBotUsername()),
				StringUtils.hasText(row.getApiBaseUrl()) ? row.getApiBaseUrl() : properties.resolvedDefaultApiBaseUrl(),
				row.getWebhookUrl(),
				recommendedWebhookPath,
				row.getWelcomeMessage(),
				row.isEnabled(),
				row.isPollingEnabled(),
				row.getLastUpdateId(),
				row.getLastSyncAt(),
				row.getLastError(),
				row.getVersion(),
				row.getUpdatedAt());
	}

	private TelegramAnalysisResponse parseAnalysis(String rawContent, String fallbackLang, String model) {
		var parsed = ConversationAnalysisParser.parse(
				objectMapper,
				rawContent,
				fallbackLang,
				"建议结合产品目录与报价条款尽快回复客户",
				"建议确认客户目标产品型号、采购数量与目的港后给出阶梯报价");
		return new TelegramAnalysisResponse(
				parsed.summary(),
				parsed.sentiment(),
				parsed.intentLevel(),
				parsed.keySignals(),
				parsed.risks(),
				parsed.nextAction(),
				parsed.suggestedLanguage(),
				model);
	}

	private static String buildBuyerContext(TelegramConversationRow conversation) {
		return buildBuyerContext(conversation, true);
	}

	private static String buildDraftBuyerContext(TelegramConversationRow conversation) {
		return buildBuyerContext(conversation, false);
	}

	private static String buildBuyerContext(TelegramConversationRow conversation, boolean includeClientLocale) {
		var isGroup = !"PRIVATE".equalsIgnoreCase(conversation.getChatType());
		var builder = new StringBuilder();
		builder.append("渠道：").append(isGroup ? "Telegram 外部客户群聊" : "Telegram 外部客户私聊").append("\n");
		builder.append(isGroup ? "群聊名称：" : "买家称呼：").append(conversation.getDisplayName()).append("\n");
		if (StringUtils.hasText(conversation.getUsername())) {
			builder.append(isGroup ? "群用户名：@" : "Telegram 用户名：@").append(conversation.getUsername()).append("\n");
		}
		if (includeClientLocale && StringUtils.hasText(conversation.getLanguageCode())) {
			builder.append("客户端语言：").append(conversation.getLanguageCode()).append("\n");
		}
		if (StringUtils.hasText(conversation.getCustomerName())) {
			builder.append("已关联 CRM 客户：").append(conversation.getCustomerName()).append("\n");
		}
		else {
			builder.append("CRM 状态：尚未建档的陌生外贸询盘\n");
		}
		return builder.toString();
	}

	private static String buildTranscript(List<TelegramMessageRow> messages) {
		var builder = new StringBuilder();
		for (var msg : messages) {
			String speaker;
			if ("INBOUND".equals(msg.getDirection())) {
				if (StringUtils.hasText(msg.getSenderDisplayName())) {
					speaker = "客户·" + msg.getSenderDisplayName()
							+ (StringUtils.hasText(msg.getSenderUsername()) ? " (@" + msg.getSenderUsername() + ")" : "");
				}
				else {
					speaker = "客户";
				}
			}
			else {
				speaker = StringUtils.hasText(msg.getSenderMemberName()) ? "我方·" + msg.getSenderMemberName() : "我方销售";
			}
			builder.append("[").append(speaker).append("] ").append(msg.getBodyText()).append("\n");
		}
		return builder.toString();
	}

	private static String buildDraftPrompt(
			TelegramConversationRow conversation,
			List<TelegramMessageRow> messages,
			String targetLang,
			String extraInstruction,
			TelegramMessageRow quotedMessage) {
		var languageLabel = switch (targetLang) {
			case "ZH" -> "简体中文";
			case "ES" -> "西班牙语（Spanish）";
			case "FR" -> "法语（French）";
			case "DE" -> "德语（German）";
			case "RU" -> "俄语（Russian）";
			case "AR" -> "阿拉伯语（Arabic）";
			case "JA" -> "日语（Japanese）";
			case "PT" -> "葡萄牙语（Portuguese）";
			default -> "专业地道的外贸商务英语（English）";
		};
		var isGroup = !"PRIVATE".equalsIgnoreCase(conversation.getChatType());
		var builder = new StringBuilder();
		builder.append("你是一名专业的外贸 B2B 业务经理。请根据下面的 Telegram ")
				.append(isGroup ? "客户群聊" : "一对一")
				.append("对话记录，直接起草一条发给海外买家的即时消息回复。\n");
		builder.append("要求：\n");
		builder.append("1. 使用").append(languageLabel).append("撰写，语气礼貌专业、简洁自然，适合 Telegram 聊天阅读（不要写邮件抬头 Subject）。\n");
		builder.append("2. 绝不编造未在知识库或上下文中出现的价格、交期或认证承诺；如需确认参数（型号/数量/目的港/包装），礼貌引导买家补充。\n");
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
		builder.append("\n").append(isGroup ? "群聊名称：" : "买家称呼：").append(conversation.getDisplayName());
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
					"telegram-v1",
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
			log.warn("记录 Telegram AI 模型调用日志失败: {}", exception.getMessage());
		}
	}

	private String validateApiBaseUrl(String rawUrl) {
		var candidate = StringUtils.hasText(rawUrl)
				? TelegramBotClient.normalizeBaseUrl(rawUrl)
				: properties.resolvedDefaultApiBaseUrl();
		try {
			var uri = URI.create(candidate);
			var scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
			var host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
			var isLocalHttp = "http".equals(scheme) && ("localhost".equals(host) || "127.0.0.1".equals(host));
			if (!"https".equals(scheme) && !isLocalHttp) {
				throw new TelegramWorkflowException("Telegram API 地址必须使用 https:// 协议");
			}
			if (!StringUtils.hasText(host)) {
				throw new TelegramWorkflowException("Telegram API 地址缺少有效域名");
			}
			return candidate;
		}
		catch (IllegalArgumentException exception) {
			throw new TelegramWorkflowException("Telegram API 地址格式无效");
		}
	}

	private static String validateWebhookUrl(String rawUrl) {
		var candidate = rawUrl == null ? "" : rawUrl.strip();
		try {
			var uri = URI.create(candidate);
			if (!"https".equalsIgnoreCase(uri.getScheme()) || !StringUtils.hasText(uri.getHost())) {
				throw new TelegramWorkflowException("Telegram Webhook 必须使用公网可访问的 https:// 地址");
			}
			return candidate;
		}
		catch (IllegalArgumentException exception) {
			throw new TelegramWorkflowException("Webhook URL 格式无效，请填写合法的 https:// 地址");
		}
	}

	private static void requireAdmin(AuthPrincipal actor) {
		BusinessAccess.organizationId(actor);
		if (actor.role() == null || !ADMIN_ROLES.contains(actor.role())) {
			throw new AccessDeniedException("仅组织负责人或管理员可管理 Telegram Bot 配置");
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

	private static String buildBotLink(String botUsername) {
		return StringUtils.hasText(botUsername) ? "https://t.me/" + botUsername.strip() : null;
	}

	private static String generateWebhookSecret() {
		var bytes = new byte[24];
		SECURE_RANDOM.nextBytes(bytes);
		return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
	}

	private static String stripCodeFence(String text) {
		if (!StringUtils.hasText(text)) {
			return "";
		}
		var trimmed = text.strip();
		if (trimmed.startsWith("```")) {
			var firstNewline = trimmed.indexOf('\n');
			if (firstNewline > 0) {
				trimmed = trimmed.substring(firstNewline + 1);
			}
			if (trimmed.endsWith("```")) {
				trimmed = trimmed.substring(0, trimmed.length() - 3);
			}
		}
		return trimmed.strip();
	}

	private static String preview(String text) {
		if (!StringUtils.hasText(text)) {
			return "";
		}
		var normalized = text.replaceAll("\\s+", " ").strip();
		return normalized.length() <= 160 ? normalized : normalized.substring(0, 157) + "...";
	}

	private static String trimToNull(String value) {
		return StringUtils.hasText(value) ? value.strip() : null;
	}

	private static String truncate(String value, int maxLength) {
		if (!StringUtils.hasText(value)) {
			return null;
		}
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
