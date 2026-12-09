package com.yourcompany.salesagent.ai.application;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import com.yourcompany.salesagent.ai.api.AiAgentAfpCalibrationRequest;
import com.yourcompany.salesagent.ai.api.AiAgentModelStatusResponse;
import com.yourcompany.salesagent.ai.api.AiAgentModelSyncResponse;
import com.yourcompany.salesagent.ai.api.AiAgentModelUpdateRequest;
import com.yourcompany.salesagent.ai.api.AiModelStatusResponse;
import com.yourcompany.salesagent.ai.api.AiModelTestResponse;
import com.yourcompany.salesagent.ai.api.AiModelUpdateRequest;
import com.yourcompany.salesagent.ai.api.AiModelUsageResponse;
import com.yourcompany.salesagent.ai.domain.AiModelConfiguration;
import com.yourcompany.salesagent.ai.infrastructure.AiModelConfigurationMapper;
import com.yourcompany.salesagent.ai.infrastructure.AiModelDefaultsProperties;
import com.yourcompany.salesagent.ai.infrastructure.AiOrchestrationClient;
import com.yourcompany.salesagent.ai.infrastructure.HttpAgentModelCatalogSyncClient;
import com.yourcompany.salesagent.ai.infrastructure.MemberAiModelConfigurationMapper;
import com.yourcompany.salesagent.ai.infrastructure.ModelCallMapper;
import com.yourcompany.salesagent.ai.infrastructure.ModelUsageSummaryRow;
import com.yourcompany.salesagent.shared.security.SecretCipher;
import com.yourcompany.salesagent.shared.security.SecretEncryptionException;

@Service
public class AiModelService {

	public static final String DEFAULT_AGENT_PROVIDER = "VOLCENGINE_ARK";
	public static final String DEFAULT_AGENT_BASE_URL = "https://ark.cn-beijing.volces.com/api/plan/v3";
	public static final String DEFAULT_AGENT_MODEL = "doubao-seed-2.1-pro";
	public static final String DEFAULT_VOLCENGINE_EMBEDDING_MODEL = "doubao-embedding-vision";
	public static final double DEFAULT_AGENT_5H_AFP_LIMIT = 2000.0;
	public static final double DEFAULT_AGENT_7D_AFP_LIMIT = 7000.0;
	public static final double DEFAULT_AGENT_30D_AFP_LIMIT = 20000.0;
	public static final ZoneId ARK_BILLING_ZONE = ZoneId.of("Asia/Shanghai");
	/**
	 * 方舟 Agent Plan 文本生成模型默认预设（按极速 / 标准 / 进阶分层，已排除即将下线的 kimi-k3）。
	 * 默认主模型为 doubao-seed-2.1-pro（进阶 2.5x，兼顾推理深度与 Small 套餐 AFP 窗口）。
	 */
	public static final List<String> DEFAULT_VOLCENGINE_AGENT_MODELS = List.of(
			// 极速（0.25x AFP）
			"doubao-seed-2.0-mini",
			// 标准（0.5x AFP）
			"doubao-seed-2.1-lite",
			"deepseek-v4-flash",
			"glm-5.3-flash",
			// 进阶（2x ~ 8x AFP）
			"deepseek-v4.1-flash-economy",
			"doubao-seed-2.1-pro",
			"doubao-seed-evolving",
			"deepseek-v4.1-flash",
			"glm-5.3",
			"glm-5.4",
			"deepseek-v4-pro",
			"kimi-k3.1-pro",
			"kimi-k2.8-preview");

	/**
	 * 官方方舟 Agent Plan 文本生成模型 AFP 抵扣系数（单位：AFP / 万 token，输入与输出不含音频时同系数）。
	 */
	private static final Map<String, Double> ARK_TEXT_AFP_COEFFICIENTS = Map.ofEntries(
			Map.entry("doubao-seed-2.0-mini", 0.25),
			Map.entry("doubao-seed-2.0-lite", 0.5),
			Map.entry("deepseek-v4-flash", 0.5),
			Map.entry("glm-5.3-flash", 0.5),
			Map.entry("doubao-seed-2.1-lite", 0.5),
			Map.entry("deepseek-v4.1-flash-economy", 2.0),
			Map.entry("doubao-seed-evolving", 2.5),
			Map.entry("doubao-seed-2.0-pro", 2.5),
			Map.entry("doubao-seed-2.1-pro", 2.5),
			Map.entry("deepseek-v4.1-flash", 2.5),
			Map.entry("glm-5.3", 4.5),
			Map.entry("glm-latest", 4.5),
			Map.entry("glm-5.4", 4.5),
			Map.entry("deepseek-v4-pro", 5.5),
			Map.entry("kimi-k3.1-pro", 7.0),
			Map.entry("kimi-k3", 7.0),
			Map.entry("kimi-k2.8-preview", 8.0),
			Map.entry("doubao-embedding-vision", 0.5));

	public record ResolvedAgentModel(
			AiModelRuntimeConfiguration configuration,
			boolean independentChannel) {
	}

	private record ResolvedStoredConfig(
			AiModelConfiguration configuration,
			boolean personal) {
	}

	private static final Logger log = LoggerFactory.getLogger(AiModelService.class);
	private static final Duration LIVE_AFP_CACHE_TTL = Duration.ofSeconds(60);

	private record CachedAfpSnapshot(
			AgentModelCatalogSyncClient.VolcengineAfpUsageSnapshot snapshot,
			Instant fetchedAt) {
	}

	private final AiOrchestrationClient modelClient;
	private final AiModelConfigurationMapper configurationMapper;
	private final MemberAiModelConfigurationMapper memberConfigurationMapper;
	private final ModelCallMapper modelCallMapper;
	private final SecretCipher secretCipher;
	private final AiModelDefaultsProperties properties;
	private final Clock clock;
	private final AgentModelCatalogSyncClient catalogSyncClient;
	private final ConcurrentHashMap<String, CachedAfpSnapshot> liveAfpCache = new ConcurrentHashMap<>();

	public AiModelService(
			AiOrchestrationClient modelClient,
			AiModelConfigurationMapper configurationMapper,
			ModelCallMapper modelCallMapper,
			SecretCipher secretCipher,
			AiModelDefaultsProperties properties,
			Clock clock) {
		this(modelClient, configurationMapper, null, modelCallMapper, secretCipher, properties, clock,
				new HttpAgentModelCatalogSyncClient(clock));
	}

	public AiModelService(
			AiOrchestrationClient modelClient,
			AiModelConfigurationMapper configurationMapper,
			ModelCallMapper modelCallMapper,
			SecretCipher secretCipher,
			AiModelDefaultsProperties properties,
			Clock clock,
			AgentModelCatalogSyncClient catalogSyncClient) {
		this(modelClient, configurationMapper, null, modelCallMapper, secretCipher, properties, clock, catalogSyncClient);
	}

	@Autowired
	public AiModelService(
			AiOrchestrationClient modelClient,
			AiModelConfigurationMapper configurationMapper,
			MemberAiModelConfigurationMapper memberConfigurationMapper,
			ModelCallMapper modelCallMapper,
			SecretCipher secretCipher,
			AiModelDefaultsProperties properties,
			Clock clock,
			AgentModelCatalogSyncClient catalogSyncClient) {
		this.modelClient = modelClient;
		this.configurationMapper = configurationMapper;
		this.memberConfigurationMapper = memberConfigurationMapper;
		this.modelCallMapper = modelCallMapper;
		this.secretCipher = secretCipher;
		this.properties = properties;
		this.clock = clock;
		this.catalogSyncClient = catalogSyncClient;
	}

	private static UUID cipherScopeId(UUID fallbackOrganizationId, AiModelConfiguration configuration) {
		return configuration != null && configuration.getOrganizationId() != null
				? configuration.getOrganizationId()
				: fallbackOrganizationId;
	}

	private ResolvedStoredConfig resolveDefaultConfiguration(UUID organizationId, UUID memberId) {
		if (memberId != null && memberConfigurationMapper != null) {
			var personal = memberConfigurationMapper.selectByOrgAndMember(organizationId, memberId);
			if (personal != null && personal.hasDefaultModelConfiguration()) {
				return new ResolvedStoredConfig(personal, true);
			}
		}
		var team = configurationMapper.selectById(organizationId);
		return team != null && team.hasDefaultModelConfiguration()
				? new ResolvedStoredConfig(team, false)
				: null;
	}

	private ResolvedStoredConfig resolveAgentConfiguration(UUID organizationId, UUID memberId) {
		if (memberId != null && memberConfigurationMapper != null) {
			var personal = memberConfigurationMapper.selectByOrgAndMember(organizationId, memberId);
			if (personal != null && personal.hasCustomAgentConfiguration()) {
				return new ResolvedStoredConfig(personal, true);
			}
		}
		var team = configurationMapper.selectById(organizationId);
		return team != null && team.hasCustomAgentConfiguration()
				? new ResolvedStoredConfig(team, false)
				: null;
	}

	@Transactional(readOnly = true)
	public AiModelStatusResponse status(UUID organizationId) {
		return status(organizationId, null);
	}

	@Transactional(readOnly = true)
	public AiModelStatusResponse status(UUID organizationId, UUID memberId) {
		var defaultResolved = resolveDefaultConfiguration(organizationId, memberId);
		var agentResolved = resolveAgentConfiguration(organizationId, memberId);
		var agentStatusResponse = agentResolved == null
				? defaultAgentStatus()
				: agentStatus(cipherScopeId(organizationId, agentResolved.configuration()), agentResolved.configuration());
		var usageConfig = agentResolved != null
				? agentResolved.configuration()
				: (defaultResolved != null ? defaultResolved.configuration() : null);
		if (defaultResolved == null) {
			var agentPersonal = agentResolved != null && agentResolved.personal();
			return new AiModelStatusResponse(
					"QWEN",
					properties.model(),
					properties.embeddingModel(),
					properties.baseUrl(),
					false,
					false,
					"MISSING_API_KEY",
					usageSummary(organizationId, memberId, agentResolved, usageConfig),
					agentStatusResponse,
					agentPersonal ? "PERSONAL" : "UNCONFIGURED",
					agentPersonal);
		}
		var configuration = defaultResolved.configuration();
		var cipherScope = cipherScopeId(organizationId, configuration);
		var ready = canDecrypt(cipherScope, configuration.getEncryptedApiKey());
		var personalConfigured = defaultResolved.personal() || (agentResolved != null && agentResolved.personal());
		return new AiModelStatusResponse(
				configuration.getProvider(),
				configuration.getModelName(),
				effectiveEmbeddingModel(configuration.getEmbeddingModel()),
				configuration.getBaseUrl(),
				true,
				ready,
				ready ? "READY" : "ENCRYPTION_KEY_UNAVAILABLE",
				usageSummary(organizationId, memberId, agentResolved, usageConfig),
				agentStatusResponse,
				defaultResolved.personal() ? "PERSONAL" : "TEAM_FALLBACK",
				personalConfigured);
	}

	/**
	 * 主动通过火山引擎方舟 OpenAPI（GetAFPUsage）拉取最新实时 AFP 用量与真实套餐配额，
	 * 并落库为最新基线，同时刷新 60 秒内存缓存。
	 */
	@Transactional
	public AiModelStatusResponse syncAgentAfpUsage(UUID organizationId, UUID memberId) {
		var resolved = resolveAgentConfiguration(organizationId, memberId);
		if (resolved == null) {
			throw new AiModelNotConfiguredException("尚未启用自主 Agent 专用通道，请先保存火山方舟 Agent Plan 配置。");
		}
		var configuration = resolved.configuration();
		var provider = StringUtils.hasText(configuration.getAgentProvider())
				? configuration.getAgentProvider().strip()
				: DEFAULT_AGENT_PROVIDER;
		if (!DEFAULT_AGENT_PROVIDER.equalsIgnoreCase(provider)) {
			throw new AiModelConfigurationException("仅火山引擎方舟（VOLCENGINE_ARK）通道支持通过 GetAFPUsage 实时同步 AFP 用量。");
		}
		if (!configuration.hasAgentControlPlaneCredentials()) {
			throw new AiModelConfigurationException("请先在「设置 → 自主 Agent 专用模型」中填写并保存火山引擎 AccessKey ID（AK）和 SecretAccessKey（SK）。");
		}
		var cipherScope = cipherScopeId(organizationId, configuration);
		String accessKey;
		String secretKey;
		try {
			accessKey = secretCipher.decrypt(cipherScope, configuration.getEncryptedAgentAccessKey());
			secretKey = secretCipher.decrypt(cipherScope, configuration.getEncryptedAgentSecretKey());
		}
		catch (SecretEncryptionException exception) {
			throw new AiModelConfigurationException("服务器加密主密钥不可用，无法解密已保存的火山引擎 AK/SK。", exception);
		}
		var snapshot = catalogSyncClient.fetchVolcengineAfpUsage(configuration.getAgentBaseUrl(), accessKey, secretKey);
		if (snapshot == null) {
			throw new AiModelConnectionException("火山引擎 GetAFPUsage 未返回有效用量数据，请稍后重试。");
		}
		var now = clock.instant();
		var b5h = snapshot.fiveHourUsed() != null ? normalizeAfp(BigDecimal.valueOf(snapshot.fiveHourUsed())) : BigDecimal.ZERO;
		var b7d = snapshot.weeklyUsed() != null ? normalizeAfp(BigDecimal.valueOf(snapshot.weeklyUsed())) : b5h;
		var b30d = snapshot.monthlyUsed() != null ? normalizeAfp(BigDecimal.valueOf(snapshot.monthlyUsed())) : b7d;
		configuration.updateAgentAfpCalibration(b5h, b7d, b30d, now, now);
		if (resolved.personal()) {
			memberConfigurationMapper.update(configuration);
		}
		else {
			configurationMapper.updateById(configuration);
		}
		liveAfpCache.put(liveAfpCacheKey(organizationId, configuration), new CachedAfpSnapshot(snapshot, now));
		return status(organizationId, memberId);
	}

	/**
	 * 校准自主 Agent 通道的方舟控制台已用 AFP 基线（用于同步历史或站外调用消耗）。
	 * 保存校准时间点后，系统自动以「校准基线 + 校准后本系统新增 AFP」计算周期用量，不重复计入。
	 */
	@Transactional
	public AiModelStatusResponse calibrateAgentAfp(UUID organizationId, UUID memberId, AiAgentAfpCalibrationRequest request) {
		var resolved = resolveAgentConfiguration(organizationId, memberId);
		if (resolved == null) {
			resolved = resolveDefaultConfiguration(organizationId, memberId);
		}
		if (resolved == null) {
			throw new AiModelNotConfiguredException("请先在设置中配置并保存 AI 模型后再校准 AFP 用量。");
		}
		var configuration = resolved.configuration();
		var now = clock.instant();
		var fiveHour = normalizeAfp(request.fiveHourUsedAfp());
		var weekly = normalizeAfp(request.weeklyUsedAfp());
		var monthly = normalizeAfp(request.monthlyUsedAfp());
		if (fiveHour == null && weekly == null && monthly == null) {
			configuration.updateAgentAfpCalibration(null, null, null, null, now);
		}
		else {
			var resolved5h = fiveHour != null ? fiveHour : BigDecimal.ZERO;
			var resolved7d = weekly != null ? weekly.max(resolved5h) : resolved5h;
			var resolved30d = monthly != null ? monthly.max(resolved7d) : resolved7d;
			configuration.updateAgentAfpCalibration(resolved5h, resolved7d, resolved30d, now, now);
		}
		if (resolved.personal()) {
			memberConfigurationMapper.update(configuration);
		}
		else {
			configurationMapper.updateById(configuration);
		}
		return status(organizationId, memberId);
	}

	private static BigDecimal normalizeAfp(BigDecimal value) {
		return value == null ? null : value.setScale(3, RoundingMode.HALF_UP);
	}

	@Transactional
	public AiModelStatusResponse update(UUID organizationId, AiModelUpdateRequest request) {
		return update(organizationId, null, request);
	}

	@Transactional
	public AiModelStatusResponse update(UUID organizationId, UUID memberId, AiModelUpdateRequest request) {
		validateBaseUrl(request.baseUrl(), "API 地址必须是有效的 HTTPS 地址");
		boolean usePersonalStore = memberId != null && memberConfigurationMapper != null;
		var configuration = usePersonalStore
				? memberConfigurationMapper.selectByOrgAndMember(organizationId, memberId)
				: configurationMapper.selectById(organizationId);
		var cipherScope = cipherScopeId(organizationId, configuration);
		var encryptedApiKey = configuration == null ? null : configuration.getEncryptedApiKey();
		if (StringUtils.hasText(request.apiKey())) {
			encryptedApiKey = secretCipher.encrypt(cipherScope, request.apiKey().strip());
		}
		if (!StringUtils.hasText(encryptedApiKey)) {
			throw new AiModelConfigurationException("首次保存个人 AI 模型时必须输入 API Key");
		}

		var now = clock.instant();
		var provider = StringUtils.hasText(request.provider()) ? request.provider().strip() : "QWEN";
		var embeddingModel = StringUtils.hasText(request.embeddingModel()) ? request.embeddingModel().strip() : null;
		boolean inserting = configuration == null;
		if (inserting) {
			configuration = AiModelConfiguration.create(
					organizationId,
					provider,
					request.model().strip(),
					embeddingModel,
					request.baseUrl().strip(),
					encryptedApiKey,
					now);
			if (usePersonalStore) {
				configuration.setMemberId(memberId);
			}
		}
		else {
			configuration.update(
					provider,
					request.model().strip(),
					embeddingModel,
					request.baseUrl().strip(),
					encryptedApiKey,
					now);
		}

		if (Boolean.TRUE.equals(request.agentEnabled())) {
			applyAgentConfiguration(
					cipherScope,
					configuration,
					request.agentProvider(),
					request.agentModel(),
					request.agentBaseUrl(),
					request.agentApiKey(),
					request.agentAvailableModels(),
					request.agentAccessKey(),
					request.agentSecretKey(),
					now);
		}
		else if (Boolean.FALSE.equals(request.agentEnabled())) {
			configuration.clearAgentConfiguration(now);
		}

		persistConfiguration(configuration, usePersonalStore, inserting);
		return status(organizationId, memberId);
	}

	@Transactional
	public AiModelStatusResponse updateAgent(UUID organizationId, AiAgentModelUpdateRequest request) {
		return updateAgent(organizationId, null, request);
	}

	@Transactional
	public AiModelStatusResponse updateAgent(UUID organizationId, UUID memberId, AiAgentModelUpdateRequest request) {
		boolean usePersonalStore = memberId != null && memberConfigurationMapper != null;
		var configuration = usePersonalStore
				? memberConfigurationMapper.selectByOrgAndMember(organizationId, memberId)
				: configurationMapper.selectById(organizationId);
		var now = clock.instant();
		if (!request.enabled()) {
			if (configuration != null) {
				configuration.clearAgentConfiguration(now);
				persistConfiguration(configuration, usePersonalStore, false);
			}
			return status(organizationId, memberId);
		}

		var cipherScope = cipherScopeId(organizationId, configuration);
		boolean inserting = configuration == null;
		if (inserting) {
			configuration = AiModelConfiguration.createAgentOnly(organizationId, now);
			if (usePersonalStore) {
				configuration.setMemberId(memberId);
			}
		}
		applyAgentConfiguration(
				cipherScope,
				configuration,
				request.provider(),
				request.model(),
				request.baseUrl(),
				request.apiKey(),
				request.availableModels(),
				request.accessKey(),
				request.secretKey(),
				now);
		persistConfiguration(configuration, usePersonalStore, inserting);
		return status(organizationId, memberId);
	}

	private void applyAgentConfiguration(
			UUID cipherScope,
			AiModelConfiguration configuration,
			String rawAgentProvider,
			String rawAgentModel,
			String rawAgentBaseUrl,
			String rawAgentApiKey,
			List<String> rawAvailableModels,
			String rawAgentAccessKey,
			String rawAgentSecretKey,
			Instant now) {
		if (!StringUtils.hasText(rawAgentModel)) {
			throw new AiModelConfigurationException("启用自主 Agent 专用模型时必须填写模型名称");
		}
		if (!StringUtils.hasText(rawAgentBaseUrl)) {
			throw new AiModelConfigurationException("启用自主 Agent 专用模型时必须填写 API 地址");
		}
		validateBaseUrl(rawAgentBaseUrl, "自主 Agent API 地址必须是有效的 HTTPS 地址");
		var encryptedAgentKey = configuration.getEncryptedAgentApiKey();
		if (StringUtils.hasText(rawAgentApiKey)) {
			encryptedAgentKey = secretCipher.encrypt(cipherScope, rawAgentApiKey.strip());
		}
		if (!StringUtils.hasText(encryptedAgentKey)) {
			throw new AiModelConfigurationException("首次启用自主 Agent 专用模型时必须输入 API Key");
		}
		var agentProvider = StringUtils.hasText(rawAgentProvider)
				? rawAgentProvider.strip()
				: DEFAULT_AGENT_PROVIDER;
		var normalizedAgentModel = rawAgentModel.strip();
		var serializedAvailableModels = rawAvailableModels != null
				? serializeAvailableModels(normalizedAgentModel, rawAvailableModels)
				: configuration.getAgentAvailableModels();
		configuration.updateAgentConfiguration(
				agentProvider,
				normalizedAgentModel,
				rawAgentBaseUrl.strip(),
				encryptedAgentKey,
				serializedAvailableModels,
				now);
		var hasNewAk = StringUtils.hasText(rawAgentAccessKey);
		var hasNewSk = StringUtils.hasText(rawAgentSecretKey);
		if (hasNewAk || hasNewSk) {
			var encryptedAk = hasNewAk
					? secretCipher.encrypt(cipherScope, rawAgentAccessKey.strip())
					: configuration.getEncryptedAgentAccessKey();
			var encryptedSk = hasNewSk
					? secretCipher.encrypt(cipherScope, rawAgentSecretKey.strip())
					: configuration.getEncryptedAgentSecretKey();
			if (!StringUtils.hasText(encryptedAk) || !StringUtils.hasText(encryptedSk)) {
				throw new AiModelConfigurationException("配置火山引擎控制面凭证时，请同时填写 AccessKey ID 和 SecretAccessKey");
			}
			configuration.updateAgentControlPlaneCredentials(encryptedAk, encryptedSk, now);
		}
	}

	private void persistConfiguration(AiModelConfiguration configuration, boolean usePersonalStore, boolean inserting) {
		if (usePersonalStore) {
			if (inserting) {
				memberConfigurationMapper.insert(configuration);
			}
			else {
				memberConfigurationMapper.update(configuration);
			}
		}
		else if (inserting) {
			configurationMapper.insert(configuration);
		}
		else {
			configurationMapper.updateById(configuration);
		}
	}

	@Transactional(readOnly = true)
	public AiModelTestResponse testConnection(UUID organizationId) {
		return testConnection(organizationId, null);
	}

	@Transactional(readOnly = true)
	public AiModelTestResponse testConnection(UUID organizationId, UUID memberId) {
		var configuration = decryptStoredRuntimeConfiguration(organizationId, memberId);
		return executeConnectionTest(configuration);
	}

	@Transactional(readOnly = true)
	public AiModelTestResponse testAgentConnection(UUID organizationId) {
		return testAgentConnection(organizationId, null);
	}

	@Transactional(readOnly = true)
	public AiModelTestResponse testAgentConnection(UUID organizationId, UUID memberId) {
		var resolved = resolveAgentConfiguration(organizationId, memberId);
		var stored = resolved == null ? null : resolved.configuration();
		if (stored == null || !stored.hasCustomAgentConfiguration()) {
			throw new AiModelNotConfiguredException("尚未配置自主 Agent 专用模型，请先开启并保存配置。");
		}
		return executeConnectionTest(decryptAgentConfiguration(cipherScopeId(organizationId, stored), stored));
	}

	/**
	 * 从上游自动同步自主 Agent 可用模型列表：
	 * - 火山引擎方舟 Agent Plan：通过控制面 OpenAPI（ListArkAgentPlanModel + Signature V4）拉取套餐最新可用模型；
	 * - 其他 OpenAI 兼容 / 百炼渠道：通过数据面 GET /models 拉取可用模型。
	 */
	@Transactional
	public AiAgentModelSyncResponse syncAgentModels(UUID organizationId, UUID memberId) {
		var resolved = resolveAgentConfiguration(organizationId, memberId);
		var configuration = resolved == null ? null : resolved.configuration();
		if (configuration == null || !configuration.hasCustomAgentConfiguration()) {
			throw new AiModelNotConfiguredException("尚未启用自主 Agent 专用通道，请先在「设置 → AI 模型」开启并保存配置。");
		}
		var provider = StringUtils.hasText(configuration.getAgentProvider())
				? configuration.getAgentProvider().strip()
				: DEFAULT_AGENT_PROVIDER;
		List<String> fetchedModels;
		String source;
		if (DEFAULT_AGENT_PROVIDER.equals(provider)) {
			if (!configuration.hasAgentControlPlaneCredentials()) {
				throw new AiModelConfigurationException(
						"请先在「设置 → AI 模型」中填写并保存火山引擎 AccessKey ID（AK）和 SecretAccessKey（SK），再自动同步方舟模型列表。");
			}
			String accessKey;
			String secretKey;
			var cipherScope = cipherScopeId(organizationId, configuration);
			try {
				accessKey = secretCipher.decrypt(cipherScope, configuration.getEncryptedAgentAccessKey());
				secretKey = secretCipher.decrypt(cipherScope, configuration.getEncryptedAgentSecretKey());
			}
			catch (SecretEncryptionException exception) {
				throw new AiModelConfigurationException("服务器加密主密钥不可用，无法解密已保存的火山引擎 AK/SK。", exception);
			}
			fetchedModels = catalogSyncClient.fetchVolcengineAgentPlanModels(
					configuration.getAgentBaseUrl(),
					accessKey,
					secretKey);
			source = "VOLCENGINE_OPENAPI";
		}
		else {
			var runtime = decryptAgentConfiguration(cipherScopeId(organizationId, configuration), configuration);
			fetchedModels = catalogSyncClient.fetchOpenAiCompatibleModels(runtime.baseUrl(), runtime.apiKey());
			source = "OPENAI_MODELS_API";
		}
		if (fetchedModels == null || fetchedModels.isEmpty()) {
			throw new AiModelConnectionException("上游未返回可用模型，请确认当前账号已开通对应套餐或拥有模型查看权限。");
		}
		var now = clock.instant();
		var serialized = serializeAvailableModels(configuration.getAgentModelName(), fetchedModels);
		configuration.updateAgentSyncedModels(serialized, now, now);
		if (resolved.personal()) {
			memberConfigurationMapper.update(configuration);
		}
		else {
			configurationMapper.updateById(configuration);
		}
		var resolvedModels = resolveAvailableAgentModels(configuration);
		return new AiAgentModelSyncResponse(
				provider,
				source,
				resolvedModels.size(),
				resolvedModels,
				now,
				status(organizationId, memberId));
	}

	private AiModelTestResponse executeConnectionTest(AiModelRuntimeConfiguration configuration) {
		var startedAt = clock.millis();
		try {
			var content = modelClient.testConnection(configuration);
			return new AiModelTestResponse(
					configuration.provider(),
					configuration.model(),
					"CONNECTED",
					content == null ? "" : content.strip(),
					Math.max(0, clock.millis() - startedAt));
		}
		catch (RuntimeException exception) {
			throw new AiModelConnectionException(
					"连接模型服务失败，请检查模型名称、API Key、API 地址或当前套餐窗口限流状态。", exception);
		}
	}

	@Transactional(readOnly = true)
	public AiModelRuntimeConfiguration requireRuntimeConfiguration(UUID organizationId) {
		return decryptStoredRuntimeConfiguration(organizationId, null);
	}

	private AiModelRuntimeConfiguration decryptStoredRuntimeConfiguration(UUID organizationId, UUID memberId) {
		var resolved = resolveDefaultConfiguration(organizationId, memberId);
		if (resolved == null) {
			throw new AiModelNotConfiguredException("请先在设置中配置默认 AI 模型 API Key。");
		}
		var configuration = resolved.configuration();
		try {
			var apiKey = secretCipher.decrypt(cipherScopeId(organizationId, configuration), configuration.getEncryptedApiKey());
			return new AiModelRuntimeConfiguration(
					configuration.getProvider(),
					configuration.getModelName(),
					effectiveEmbeddingModel(configuration.getEmbeddingModel()),
					configuration.getBaseUrl(),
					apiKey);
		}
		catch (SecretEncryptionException exception) {
			throw new AiModelConfigurationException("服务器加密主密钥不可用，无法解密已保存的模型配置。", exception);
		}
	}

	/**
	 * 获取自主 Agent 模式的运行时模型配置。
	 * 若成员或组织已配置独立的自主 Agent 专用模型（例如火山引擎方舟 Agent Plan），优先返回个人配置，未配置时平滑回退团队默认配置；
	 * 否则回退主模型。
	 */
	@Transactional(readOnly = true)
	public AiModelRuntimeConfiguration requireAgentRuntimeConfiguration(UUID organizationId) {
		var configuration = configurationMapper.selectById(organizationId);
		if (configuration == null) {
			throw new AiModelNotConfiguredException("请先在设置中配置 AI 模型 API Key。");
		}
		if (configuration.hasCustomAgentConfiguration()) {
			return decryptAgentConfiguration(organizationId, configuration, configuration.getAgentModelName());
		}
		return requireRuntimeConfiguration(organizationId);
	}

	@Transactional(readOnly = true)
	public AiModelRuntimeConfiguration requireAgentRuntimeConfiguration(UUID organizationId, UUID memberId) {
		return resolveAgentRuntimeConfiguration(organizationId, memberId, null).configuration();
	}

	/**
	 * 解析自主 Agent 运行时模型配置（支持对话内一键切换模型）。
	 * 默认模型与自主 Agent 专用模型独立解析：各自优先读取个人专属配置，未配置时回退团队兜底。
	 */
	@Transactional(readOnly = true)
	public ResolvedAgentModel resolveAgentRuntimeConfiguration(UUID organizationId, UUID memberId, String requestedModel) {
		var agentResolved = resolveAgentConfiguration(organizationId, memberId);
		var defaultResolved = resolveDefaultConfiguration(organizationId, memberId);
		if (agentResolved == null && defaultResolved == null) {
			throw new AiModelNotConfiguredException("请先在设置中配置默认 AI 模型或自主 Agent 专用模型。");
		}
		var targetModel = StringUtils.hasText(requestedModel) ? requestedModel.strip() : null;
		if (agentResolved != null) {
			var agentConfiguration = agentResolved.configuration();
			var cipherScope = cipherScopeId(organizationId, agentConfiguration);
			var availableModels = resolveAvailableAgentModels(agentConfiguration);
			if (targetModel == null) {
				return new ResolvedAgentModel(
						decryptAgentConfiguration(cipherScope, agentConfiguration, agentConfiguration.getAgentModelName()),
						true);
			}
			if (availableModels.contains(targetModel)) {
				return new ResolvedAgentModel(
						decryptAgentConfiguration(cipherScope, agentConfiguration, targetModel),
						true);
			}
			if (defaultResolved != null && targetModel.equals(defaultResolved.configuration().getModelName())) {
				requireAvailableTokenQuota(organizationId, memberId);
				return new ResolvedAgentModel(decryptStoredRuntimeConfiguration(organizationId, memberId), false);
			}
			throw new AiModelConfigurationException("不支持切换到未配置的 Agent 模型：" + targetModel);
		}
		var defaultConfiguration = defaultResolved.configuration();
		if (targetModel != null && !targetModel.equals(defaultConfiguration.getModelName())) {
			throw new AiModelConfigurationException("当前未启用自主 Agent 独立通道，不支持切换到模型：" + targetModel);
		}
		requireAvailableTokenQuota(organizationId, memberId);
		return new ResolvedAgentModel(decryptStoredRuntimeConfiguration(organizationId, memberId), false);
	}

	@Transactional(readOnly = true)
	public Optional<AiModelRuntimeConfiguration> findRuntimeConfiguration(UUID organizationId) {
		return findRuntimeConfiguration(organizationId, null);
	}

	@Transactional(readOnly = true)
	public Optional<AiModelRuntimeConfiguration> findRuntimeConfiguration(UUID organizationId, UUID memberId) {
		var resolved = resolveDefaultConfiguration(organizationId, memberId);
		if (resolved == null) {
			return Optional.empty();
		}
		var configuration = resolved.configuration();
		try {
			var apiKey = secretCipher.decrypt(cipherScopeId(organizationId, configuration), configuration.getEncryptedApiKey());
			return Optional.of(new AiModelRuntimeConfiguration(
					configuration.getProvider(),
					configuration.getModelName(),
					effectiveEmbeddingModel(configuration.getEmbeddingModel()),
					configuration.getBaseUrl(),
					apiKey));
		}
		catch (SecretEncryptionException exception) {
			return Optional.empty();
		}
	}

	/**
	 * 获取知识库入库、补齐与检索实际生效的向量模型运行时配置。
	 * 优先读取成员个人专属（或团队兜底）的火山引擎方舟（VOLCENGINE_ARK）自主 Agent 独立通道的豆包向量模型（doubao-embedding-vision，0.5x AFP）；
	 * 否则平滑回退到个人默认主通道或团队兜底主通道的向量模型配置（如百炼 qwen3.7-text-embedding-flash）。
	 */
	@Transactional(readOnly = true)
	public Optional<AiModelRuntimeConfiguration> findEmbeddingRuntimeConfiguration(UUID organizationId) {
		return findEmbeddingRuntimeConfiguration(organizationId, null);
	}

	@Transactional(readOnly = true)
	public Optional<AiModelRuntimeConfiguration> findEmbeddingRuntimeConfiguration(UUID organizationId, UUID memberId) {
		var agentResolved = resolveAgentConfiguration(organizationId, memberId);
		if (agentResolved != null) {
			var configuration = agentResolved.configuration();
			var agentEmbeddingModel = resolveAgentEmbeddingModel(configuration);
			if (agentEmbeddingModel != null) {
				try {
					var agentApiKey = secretCipher.decrypt(
							cipherScopeId(organizationId, configuration), configuration.getEncryptedAgentApiKey());
					var provider = StringUtils.hasText(configuration.getAgentProvider())
							? configuration.getAgentProvider().strip()
							: DEFAULT_AGENT_PROVIDER;
					return Optional.of(new AiModelRuntimeConfiguration(
							provider,
							configuration.getAgentModelName(),
							agentEmbeddingModel,
							configuration.getAgentBaseUrl(),
							agentApiKey));
				}
				catch (SecretEncryptionException ignored) {
					// 独立通道密钥暂不可用时平滑回退默认通道
				}
			}
		}
		return findRuntimeConfiguration(organizationId, memberId);
	}

	@Transactional(readOnly = true)
	public boolean usesIndependentAgentEmbedding(UUID organizationId) {
		return usesIndependentAgentEmbedding(organizationId, null);
	}

	@Transactional(readOnly = true)
	public boolean usesIndependentAgentEmbedding(UUID organizationId, UUID memberId) {
		var agentResolved = resolveAgentConfiguration(organizationId, memberId);
		if (agentResolved == null) {
			return false;
		}
		var configuration = agentResolved.configuration();
		return resolveAgentEmbeddingModel(configuration) != null
				&& canDecrypt(cipherScopeId(organizationId, configuration), configuration.getEncryptedAgentApiKey());
	}

	public int defaultEmbeddingDimensions() {
		return properties.embeddingDimensions();
	}

	private String effectiveEmbeddingModel(String configuredEmbeddingModel) {
		return StringUtils.hasText(configuredEmbeddingModel)
				? configuredEmbeddingModel.strip()
				: properties.embeddingModel();
	}

	private boolean usesPersonalDefaultKey(UUID organizationId, UUID memberId) {
		if (memberId == null || memberConfigurationMapper == null) {
			return false;
		}
		var personal = memberConfigurationMapper.selectByOrgAndMember(organizationId, memberId);
		return personal != null && personal.hasDefaultModelConfiguration();
	}

	@Transactional(readOnly = true)
	public AiModelRuntimeConfiguration requireRuntimeConfiguration(UUID organizationId, UUID memberId) {
		requireAvailableTokenQuota(organizationId, memberId);
		return decryptStoredRuntimeConfiguration(organizationId, memberId);
	}

	@Transactional(readOnly = true)
	public void requireAvailableTokenQuota(UUID organizationId, UUID memberId) {
		// 使用成员个人专属 API Key 时消费个人账号额度，不受团队公共 Token 配额拦截
		if (usesPersonalDefaultKey(organizationId, memberId)) {
			return;
		}
		var usage = modelCallMapper.selectMemberTokenUsage(organizationId, memberId);
		if (usage == null || usage.allocatedTokens() == null || usage.allocatedTokens() <= 0) {
			throw new TokenQuotaExceededException("管理员尚未为你分配 Token 额度，暂时不能使用 MCP 助手");
		}
		if (usage.usedTokens() >= usage.allocatedTokens()) {
			throw new TokenQuotaExceededException("你的 Token 额度已用完，请联系团队管理员调整分配额度");
		}
	}

	/**
	 * 校验成员向量模型（Embedding）配额。
	 * 若成员使用个人专属 API Key 或独立方舟 Agent 向量通道，不受团队公共向量配额限制；
	 * 否则在团队启用了独立向量预算时严格按成员配额校验。
	 */
	@Transactional(readOnly = true)
	public void requireAvailableEmbeddingQuota(UUID organizationId, UUID memberId) {
		if (usesPersonalDefaultKey(organizationId, memberId)) {
			return;
		}
		var usage = modelCallMapper.selectMemberTokenUsage(organizationId, memberId);
		if (usage == null) {
			return;
		}
		if (usage.embeddingAllocatedTokens() != null) {
			if (usage.embeddingAllocatedTokens() <= 0 || usage.embeddingUsedTokens() >= usage.embeddingAllocatedTokens()) {
				throw new TokenQuotaExceededException("你的向量模型 Token 额度已用完，请联系团队管理员调整向量模型配额");
			}
			return;
		}
		if (usage.teamEmbeddingBudgetTokens() != null) {
			throw new TokenQuotaExceededException("管理员尚未为你分配向量模型 Token 额度，暂时不能执行知识库向量化或语义检索");
		}
	}

	private AiModelRuntimeConfiguration decryptAgentConfiguration(UUID organizationId, AiModelConfiguration configuration) {
		return decryptAgentConfiguration(organizationId, configuration, configuration.getAgentModelName());
	}

	private AiModelRuntimeConfiguration decryptAgentConfiguration(
			UUID organizationId,
			AiModelConfiguration configuration,
			String modelOverride) {
		try {
			var agentApiKey = secretCipher.decrypt(organizationId, configuration.getEncryptedAgentApiKey());
			var provider = StringUtils.hasText(configuration.getAgentProvider())
					? configuration.getAgentProvider().strip()
					: DEFAULT_AGENT_PROVIDER;
			var resolvedModel = StringUtils.hasText(modelOverride)
					? modelOverride.strip()
					: configuration.getAgentModelName();
			var agentEmbeddingModel = resolveAgentEmbeddingModel(configuration);
			return new AiModelRuntimeConfiguration(
					provider,
					resolvedModel,
					agentEmbeddingModel != null ? agentEmbeddingModel : effectiveEmbeddingModel(configuration.getEmbeddingModel()),
					configuration.getAgentBaseUrl(),
					agentApiKey);
		}
		catch (SecretEncryptionException exception) {
			throw new AiModelConfigurationException("服务器加密主密钥不可用，无法解密自主 Agent 专用模型配置。", exception);
		}
	}

	private AiAgentModelStatusResponse defaultAgentStatus() {
		return new AiAgentModelStatusResponse(
				false,
				DEFAULT_AGENT_PROVIDER,
				"",
				DEFAULT_AGENT_BASE_URL,
				false,
				false,
				"INHERIT_DEFAULT",
				List.of(),
				false,
				null,
				null);
	}

	private AiAgentModelStatusResponse agentStatus(UUID organizationId, AiModelConfiguration configuration) {
		if (!configuration.hasCustomAgentConfiguration()) {
			return defaultAgentStatus();
		}
		var ready = canDecrypt(organizationId, configuration.getEncryptedAgentApiKey());
		var controlPlaneConfigured = configuration.hasAgentControlPlaneCredentials()
				&& canDecrypt(organizationId, configuration.getEncryptedAgentAccessKey())
				&& canDecrypt(organizationId, configuration.getEncryptedAgentSecretKey());
		return new AiAgentModelStatusResponse(
				true,
				StringUtils.hasText(configuration.getAgentProvider()) ? configuration.getAgentProvider() : DEFAULT_AGENT_PROVIDER,
				configuration.getAgentModelName(),
				configuration.getAgentBaseUrl(),
				true,
				ready,
				ready ? "READY" : "ENCRYPTION_KEY_UNAVAILABLE",
				resolveAvailableAgentModels(configuration),
				controlPlaneConfigured,
				configuration.getAgentModelsSyncedAt(),
				ready ? resolveAgentEmbeddingModel(configuration) : null);
	}

	private String resolveAgentEmbeddingModel(AiModelConfiguration configuration) {
		if (configuration == null || !configuration.hasCustomAgentConfiguration()) {
			return null;
		}
		var provider = StringUtils.hasText(configuration.getAgentProvider())
				? configuration.getAgentProvider().strip()
				: DEFAULT_AGENT_PROVIDER;
		if (!DEFAULT_AGENT_PROVIDER.equalsIgnoreCase(provider)) {
			return null;
		}
		var available = resolveAvailableAgentModels(configuration);
		for (var modelId : available) {
			var lower = modelId.toLowerCase(Locale.ROOT);
			if (lower.contains("embedding-vision")) {
				return modelId;
			}
		}
		for (var modelId : available) {
			var lower = modelId.toLowerCase(Locale.ROOT);
			if (lower.contains("doubao-embedding")) {
				return modelId;
			}
		}
		return DEFAULT_VOLCENGINE_EMBEDDING_MODEL;
	}

	private List<String> resolveAvailableAgentModels(AiModelConfiguration configuration) {
		if (!configuration.hasCustomAgentConfiguration()) {
			return List.of();
		}
		var models = new LinkedHashSet<String>();
		if (StringUtils.hasText(configuration.getAgentModelName())) {
			models.add(configuration.getAgentModelName().strip());
		}
		if (StringUtils.hasText(configuration.getAgentAvailableModels())) {
			for (var token : configuration.getAgentAvailableModels().split("[,;\\r\\n]+")) {
				if (StringUtils.hasText(token)) {
					models.add(token.strip());
				}
			}
		}
		else if (DEFAULT_AGENT_PROVIDER.equals(configuration.getAgentProvider())) {
			models.addAll(DEFAULT_VOLCENGINE_AGENT_MODELS);
		}
		return List.copyOf(models);
	}

	private String serializeAvailableModels(String primaryModel, List<String> availableModels) {
		var models = new LinkedHashSet<String>();
		if (StringUtils.hasText(primaryModel)) {
			models.add(primaryModel.strip());
		}
		if (availableModels != null) {
			for (var item : availableModels) {
				if (StringUtils.hasText(item)) {
					models.add(item.strip());
				}
			}
		}
		return String.join(",", models);
	}

	private boolean canDecrypt(UUID organizationId, String encryptedKey) {
		if (!StringUtils.hasText(encryptedKey)) {
			return false;
		}
		try {
			return StringUtils.hasText(secretCipher.decrypt(organizationId, encryptedKey));
		}
		catch (SecretEncryptionException exception) {
			return false;
		}
	}

	private void validateBaseUrl(String value, String errorMessage) {
		try {
			var uri = URI.create(value.strip());
			if (!"https".equalsIgnoreCase(uri.getScheme()) || !StringUtils.hasText(uri.getHost())
					|| uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null) {
				throw new IllegalArgumentException();
			}
		}
		catch (IllegalArgumentException exception) {
			throw new AiModelConfigurationException(errorMessage);
		}
	}

	private AiModelUsageResponse usageSummary(
			UUID organizationId,
			UUID memberId,
			ResolvedStoredConfig agentResolved,
			AiModelConfiguration configuration) {
		ModelUsageSummaryRow summary = modelCallMapper.selectAllUsageSummary(organizationId);
		ModelUsageSummaryRow embeddingSummary = modelCallMapper.selectEmbeddingUsageSummary(organizationId);
		boolean useUserAgentScope = memberId != null && agentResolved != null && agentResolved.personal();
		ModelUsageSummaryRow agentSummary = useUserAgentScope
				? modelCallMapper.selectUserAgentUsageSummary(organizationId, memberId)
				: modelCallMapper.selectAgentUsageSummary(organizationId);
		if (useUserAgentScope && agentSummary == null) {
			agentSummary = modelCallMapper.selectAgentUsageSummary(organizationId);
		}
		var memberUsage = memberId == null ? null : modelCallMapper.selectMemberTokenUsage(organizationId, memberId);
		var modelItems = toModelUsageItems(modelCallMapper.selectUsageByModel(organizationId));
		var rawAgentModelRows = useUserAgentScope
				? modelCallMapper.selectUserAgentUsageByModel(organizationId, memberId)
				: modelCallMapper.selectAgentUsageByModel(organizationId);
		if (useUserAgentScope && (rawAgentModelRows == null || rawAgentModelRows.isEmpty())) {
			rawAgentModelRows = modelCallMapper.selectAgentUsageByModel(organizationId);
		}
		var agentModelItems = toModelUsageItems(rawAgentModelRows);
		var inputTokens = summary == null ? 0 : summary.getInputTokens();
		var outputTokens = summary == null ? 0 : summary.getOutputTokens();
		var cachedInputTokens = summary == null ? 0 : summary.getCachedInputTokens();
		var embeddingTotalTokens = embeddingSummary == null
				? 0L
				: embeddingSummary.getInputTokens() + embeddingSummary.getOutputTokens();
		var embeddingSuccessfulCalls = embeddingSummary == null ? 0L : embeddingSummary.getSuccessfulCalls();
		var agentInputTokens = agentSummary == null ? 0L : agentSummary.getInputTokens();
		var agentOutputTokens = agentSummary == null ? 0L : agentSummary.getOutputTokens();
		var agentCachedInputTokens = agentSummary == null ? 0L : agentSummary.getCachedInputTokens();
		var now = clock.instant();
		var allTimeDbAfp = sumEstimatedAfp(agentModelItems);
		var calibratedAt = configuration == null ? null : configuration.getAgentAfpCalibratedAt();
		var sinceCalibratedRows = calibratedAt == null
				? List.<com.yourcompany.salesagent.ai.infrastructure.ModelUsageBreakdownRow>of()
				: (useUserAgentScope
						? modelCallMapper.selectUserAgentUsageByModelSince(organizationId, memberId, calibratedAt)
						: modelCallMapper.selectAgentUsageByModelSince(organizationId, calibratedAt));
		var sinceCalibratedAfp = sumRowsAfp(sinceCalibratedRows);
		var last5HoursAfp = resolveWindowAfp(
				organizationId,
				memberId,
				useUserAgentScope,
				now.minus(Duration.ofHours(5)),
				calibratedAt,
				configuration == null ? null : configuration.getAgentAfpBaseline5h(),
				sinceCalibratedAfp);
		var last7DaysAfp = resolveWindowAfp(
				organizationId,
				memberId,
				useUserAgentScope,
				startOfCurrentWeekMonday(now),
				calibratedAt,
				configuration == null ? null : configuration.getAgentAfpBaseline7d(),
				sinceCalibratedAfp);
		var last30DaysAfp = resolveWindowAfp(
				organizationId,
				memberId,
				useUserAgentScope,
				now.minus(Duration.ofDays(30)),
				calibratedAt,
				configuration == null ? null : configuration.getAgentAfpBaseline30d(),
				sinceCalibratedAfp);
		var fiveHourLimit = DEFAULT_AGENT_5H_AFP_LIMIT;
		var weeklyLimit = DEFAULT_AGENT_7D_AFP_LIMIT;
		var monthlyLimit = DEFAULT_AGENT_30D_AFP_LIMIT;
		var afpSource = calibratedAt != null ? "CALIBRATED" : "LOCAL_ESTIMATE";
		String afpPlanType = null;

		var liveAfp = fetchLiveVolcengineAfpIfAvailable(organizationId, agentResolved != null ? agentResolved.configuration() : configuration);
		if (liveAfp != null) {
			if (liveAfp.fiveHourUsed() != null) last5HoursAfp = roundAfp(liveAfp.fiveHourUsed());
			if (liveAfp.weeklyUsed() != null) last7DaysAfp = roundAfp(liveAfp.weeklyUsed());
			if (liveAfp.monthlyUsed() != null) last30DaysAfp = roundAfp(liveAfp.monthlyUsed());
			if (liveAfp.fiveHourQuota() != null && liveAfp.fiveHourQuota() > 0) fiveHourLimit = roundAfp(liveAfp.fiveHourQuota());
			if (liveAfp.weeklyQuota() != null && liveAfp.weeklyQuota() > 0) weeklyLimit = roundAfp(liveAfp.weeklyQuota());
			if (liveAfp.monthlyQuota() != null && liveAfp.monthlyQuota() > 0) monthlyLimit = roundAfp(liveAfp.monthlyQuota());
			calibratedAt = liveAfp.syncedAt();
			afpSource = "VOLCENGINE_API";
			afpPlanType = liveAfp.planType();
		}

		var totalEstimatedAfp = "VOLCENGINE_API".equals(afpSource)
				? roundAfp(Math.max(allTimeDbAfp, last30DaysAfp))
				: (calibratedAt != null && configuration != null && configuration.getAgentAfpBaseline30d() != null
						? roundAfp(Math.max(allTimeDbAfp, configuration.getAgentAfpBaseline30d().doubleValue() + sinceCalibratedAfp))
						: allTimeDbAfp);
		var agentUsage = new AiModelUsageResponse.AgentUsageSummary(
				agentInputTokens,
				agentOutputTokens,
				agentCachedInputTokens,
				agentInputTokens + agentOutputTokens,
				agentSummary == null ? 0L : agentSummary.getSuccessfulCalls(),
				agentSummary == null ? null : agentSummary.getLastCalledAt(),
				agentModelItems,
				totalEstimatedAfp,
				last5HoursAfp,
				last7DaysAfp,
				last30DaysAfp,
				fiveHourLimit,
				weeklyLimit,
				monthlyLimit,
				calibratedAt,
				afpSource,
				afpPlanType);
		return new AiModelUsageResponse(
				inputTokens,
				outputTokens,
				cachedInputTokens,
				inputTokens + outputTokens,
				summary == null ? 0 : summary.getSuccessfulCalls(),
				summary == null ? null : summary.getLastCalledAt(),
				null,
				"CHAT_API_DOES_NOT_RETURN_ACCOUNT_REMAINING",
				memberUsage == null ? null : memberUsage.allocatedTokens(),
				memberUsage == null ? 0 : memberUsage.usedTokens(),
				memberUsage == null || memberUsage.allocatedTokens() == null
						? null
						: Math.max(0, memberUsage.allocatedTokens() - memberUsage.usedTokens()),
				modelItems,
				memberUsage == null ? null : memberUsage.embeddingAllocatedTokens(),
				memberUsage == null ? 0L : memberUsage.embeddingUsedTokens(),
				memberUsage == null || memberUsage.embeddingAllocatedTokens() == null
						? null
						: Math.max(0, memberUsage.embeddingAllocatedTokens() - memberUsage.embeddingUsedTokens()),
				embeddingTotalTokens,
				embeddingSuccessfulCalls,
				agentUsage);
	}

	private static List<AiModelUsageResponse.ModelUsageItem> toModelUsageItems(
			List<com.yourcompany.salesagent.ai.infrastructure.ModelUsageBreakdownRow> rows) {
		if (rows == null || rows.isEmpty()) {
			return List.of();
		}
		return rows.stream()
				.map(row -> new AiModelUsageResponse.ModelUsageItem(
						row.getProvider(),
						row.getModel(),
						row.getInputTokens(),
						row.getOutputTokens(),
						row.getCachedInputTokens(),
						row.getInputTokens() + row.getOutputTokens(),
						row.getSuccessfulCalls(),
						row.getLastCalledAt(),
						estimateAfp(row.getProvider(), row.getModel(), row.getInputTokens(), row.getOutputTokens())))
				.toList();
	}

	/**
	 * 按方舟 Agent Plan 官方 AFP 规则折算文本模型燃料值：
	 * AFP = (输入 token × 输入抵扣系数 + 输出 token × 输出抵扣系数) / 10,000。
	 */
	static Double estimateAfp(String provider, String model, long inputTokens, long outputTokens) {
		if (model == null || (inputTokens <= 0 && outputTokens <= 0)) {
			return 0.0;
		}
		var coeff = resolveAfpCoefficient(provider, model);
		if (coeff == null) {
			return null;
		}
		var raw = ((inputTokens * coeff) + (outputTokens * coeff)) / 10_000.0;
		return roundAfp(raw);
	}

	private static Double resolveAfpCoefficient(String provider, String model) {
		if (model == null) {
			return null;
		}
		var normalized = model.strip().toLowerCase(Locale.ROOT);
		var withoutDate = normalized.replaceAll("-(?:20\\d{6}|\\d{6})$", "");
		var dotted = withoutDate.replaceAll("(\\d)-(\\d)", "$1.$2");
		for (var candidate : List.of(normalized, withoutDate, dotted)) {
			var exact = ARK_TEXT_AFP_COEFFICIENTS.get(candidate);
			if (exact != null) {
				return exact;
			}
		}
		for (var entry : ARK_TEXT_AFP_COEFFICIENTS.entrySet()) {
			if (dotted.startsWith(entry.getKey())) {
				return entry.getValue();
			}
		}
		return DEFAULT_AGENT_PROVIDER.equalsIgnoreCase(provider) ? 2.5 : null;
	}

	private static double sumEstimatedAfp(List<AiModelUsageResponse.ModelUsageItem> items) {
		if (items == null || items.isEmpty()) {
			return 0.0;
		}
		double total = 0.0;
		for (var item : items) {
			if (item.estimatedAfp() != null) {
				total += item.estimatedAfp();
			}
		}
		return roundAfp(total);
	}

	private static double sumRowsAfp(List<com.yourcompany.salesagent.ai.infrastructure.ModelUsageBreakdownRow> rows) {
		if (rows == null || rows.isEmpty()) {
			return 0.0;
		}
		double total = 0.0;
		for (var row : rows) {
			var afp = estimateAfp(row.getProvider(), row.getModel(), row.getInputTokens(), row.getOutputTokens());
			if (afp != null) {
				total += afp;
			}
		}
		return roundAfp(total);
	}

	/**
	 * 火山引擎方舟 Agent Plan 周额度按自然周（北京时间每周一 00:00）刷新重置。
	 */
	static Instant startOfCurrentWeekMonday(Instant now) {
		return now.atZone(ARK_BILLING_ZONE)
				.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
				.toLocalDate()
				.atStartOfDay(ARK_BILLING_ZONE)
				.toInstant();
	}

	private AgentModelCatalogSyncClient.VolcengineAfpUsageSnapshot fetchLiveVolcengineAfpIfAvailable(
			UUID organizationId,
			AiModelConfiguration configuration) {
		if (configuration == null || !configuration.hasCustomAgentConfiguration()
				|| !configuration.hasAgentControlPlaneCredentials()) {
			return null;
		}
		var provider = StringUtils.hasText(configuration.getAgentProvider())
				? configuration.getAgentProvider().strip()
				: DEFAULT_AGENT_PROVIDER;
		if (!DEFAULT_AGENT_PROVIDER.equalsIgnoreCase(provider)) {
			return null;
		}
		var cacheKey = liveAfpCacheKey(organizationId, configuration);
		var now = clock.instant();
		var cached = liveAfpCache.get(cacheKey);
		if (cached != null && Duration.between(cached.fetchedAt(), now).compareTo(LIVE_AFP_CACHE_TTL) < 0) {
			return cached.snapshot();
		}
		try {
			var cipherScope = cipherScopeId(organizationId, configuration);
			var accessKey = secretCipher.decrypt(cipherScope, configuration.getEncryptedAgentAccessKey());
			var secretKey = secretCipher.decrypt(cipherScope, configuration.getEncryptedAgentSecretKey());
			var snapshot = catalogSyncClient.fetchVolcengineAfpUsage(configuration.getAgentBaseUrl(), accessKey, secretKey);
			if (snapshot != null) {
				liveAfpCache.put(cacheKey, new CachedAfpSnapshot(snapshot, now));
			}
			return snapshot;
		}
		catch (RuntimeException exception) {
			log.debug("自动拉取火山方舟实时 AFP 失败，平滑回退本地统计: {}", exception.getMessage());
			return cached != null ? cached.snapshot() : null;
		}
	}

	private static String liveAfpCacheKey(UUID organizationId, AiModelConfiguration configuration) {
		if (configuration != null && configuration.getUserId() != null) {
			return "user:" + configuration.getUserId();
		}
		if (configuration != null && configuration.getMemberId() != null) {
			return "member:" + configuration.getMemberId();
		}
		return "org:" + organizationId;
	}

	private double resolveWindowAfp(
			UUID organizationId,
			UUID memberId,
			boolean useUserAgentScope,
			Instant windowStart,
			Instant calibratedAt,
			BigDecimal baseline,
			double sinceCalibratedAfp) {
		if (calibratedAt != null && baseline != null && !calibratedAt.isBefore(windowStart)) {
			return roundAfp(baseline.doubleValue() + sinceCalibratedAfp);
		}
		var rows = useUserAgentScope
				? modelCallMapper.selectUserAgentUsageByModelSince(organizationId, memberId, windowStart)
				: modelCallMapper.selectAgentUsageByModelSince(organizationId, windowStart);
		return sumRowsAfp(rows);
	}

	private static double roundAfp(double value) {
		return BigDecimal.valueOf(value).setScale(3, RoundingMode.HALF_UP).doubleValue();
	}
}
