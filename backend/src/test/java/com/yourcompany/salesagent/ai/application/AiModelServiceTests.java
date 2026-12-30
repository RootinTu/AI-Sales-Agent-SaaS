package com.yourcompany.salesagent.ai.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.yourcompany.salesagent.ai.api.AiAgentModelUpdateRequest;
import com.yourcompany.salesagent.ai.api.AiModelUpdateRequest;
import com.yourcompany.salesagent.ai.domain.AiModelConfiguration;
import com.yourcompany.salesagent.ai.infrastructure.AiModelConfigurationMapper;
import com.yourcompany.salesagent.ai.infrastructure.AiModelDefaultsProperties;
import com.yourcompany.salesagent.ai.infrastructure.AiOrchestrationClient;
import com.yourcompany.salesagent.ai.infrastructure.MemberAiModelConfigurationMapper;
import com.yourcompany.salesagent.ai.infrastructure.MemberTokenUsageRow;
import com.yourcompany.salesagent.ai.infrastructure.ModelCallMapper;
import com.yourcompany.salesagent.ai.infrastructure.ModelUsageBreakdownRow;
import com.yourcompany.salesagent.ai.infrastructure.ModelUsageSummaryRow;
import com.yourcompany.salesagent.shared.security.SecretCipher;

class AiModelServiceTests {

	private final Clock clock = Clock.fixed(Instant.parse("2026-08-25T08:00:00Z"), ZoneOffset.UTC);
	private final UUID organizationId = UUID.fromString("00000000-0000-0000-0000-000000000001");

	@Test
	void emptyPersonalAgentUsageDoesNotBorrowTeamTotalsOrModels() {
		var memberId = UUID.randomUUID();
		var personal = AiModelConfiguration.createAgentOnly(organizationId, clock.instant());
		personal.setMemberId(memberId);
		personal.updateAgentConfiguration("VOLCENGINE_ARK", "doubao-seed-2.1-pro",
				"https://ark.cn-beijing.volces.com/api/plan/v3", "enc-ark", clock.instant());
		var members = mock(MemberAiModelConfigurationMapper.class);
		when(members.selectByOrgAndMember(organizationId, memberId)).thenReturn(personal);
		var calls = mock(ModelCallMapper.class);
		var teamSummary = new ModelUsageSummaryRow();
		teamSummary.setInputTokens(10_000);
		teamSummary.setSuccessfulCalls(2);
		var teamModel = new ModelUsageBreakdownRow();
		teamModel.setProvider("VOLCENGINE_ARK");
		teamModel.setModel("doubao-seed-2.1-pro");
		teamModel.setInputTokens(10_000);
		teamModel.setSuccessfulCalls(2);
		when(calls.selectAgentUsageSummary(organizationId)).thenReturn(teamSummary);
		when(calls.selectAgentUsageByModel(organizationId)).thenReturn(List.of(teamModel));
		var service = new AiModelService(mock(AiOrchestrationClient.class), mock(AiModelConfigurationMapper.class),
				members, calls, mock(SecretCipher.class),
				new AiModelDefaultsProperties("https://example.test", "qwen-plus"), clock, mock(AgentModelCatalogSyncClient.class));

		var usage = service.status(organizationId, memberId).usage().agent();
		assertThat(usage.totalTokens()).isZero();
		assertThat(usage.models()).isEmpty();
		verify(calls).selectUserAgentUsageSummary(organizationId, memberId);
		verify(calls).selectUserAgentUsageByModel(organizationId, memberId);
		verify(calls, never()).selectAgentUsageSummary(organizationId);
		verify(calls, never()).selectAgentUsageByModel(organizationId);

		var teamUsage = service.status(organizationId, UUID.randomUUID()).usage().agent();
		assertThat(teamUsage.totalTokens()).isEqualTo(10_000);
		assertThat(teamUsage.successfulCalls()).isEqualTo(2);
		assertThat(teamUsage.models()).hasSize(1);
		assertThat(teamUsage.totalEstimatedAfp()).isPositive();
	}

	@Test
	void reportsMissingApiKeyWithoutCallingProvider() {
		var client = mock(AiOrchestrationClient.class);
		var mapper = mock(AiModelConfigurationMapper.class);
		var modelCallMapper = mock(ModelCallMapper.class);
		var cipher = mock(SecretCipher.class);
		var service = new AiModelService(
				client,
				mapper,
				modelCallMapper,
				cipher,
				new AiModelDefaultsProperties("https://dashscope.aliyuncs.com/compatible-mode/v1", "qwen-plus"),
				clock);

		var status = service.status(organizationId);

		assertThat(status.provider()).isEqualTo("QWEN");
		assertThat(status.embeddingModel()).isEqualTo("qwen3.7-text-embedding-flash");
		assertThat(status.apiKeyConfigured()).isFalse();
		assertThat(status.ready()).isFalse();
		assertThat(status.agent()).isNotNull();
		assertThat(status.agent().enabled()).isFalse();
		assertThat(status.agent().status()).isEqualTo("INHERIT_DEFAULT");
		assertThatThrownBy(() -> service.testConnection(organizationId)).isInstanceOf(AiModelNotConfiguredException.class);
		assertThatThrownBy(() -> service.testAgentConnection(organizationId)).isInstanceOf(AiModelNotConfiguredException.class);
	}

	@Test
	void returnsSuccessfulConnectionResult() {
		var client = mock(AiOrchestrationClient.class);
		var mapper = mock(AiModelConfigurationMapper.class);
		var modelCallMapper = mock(ModelCallMapper.class);
		var cipher = mock(SecretCipher.class);
		var configuration = AiModelConfiguration.create(
				organizationId,
				"qwen-plus",
				"https://dashscope.aliyuncs.com/compatible-mode/v1",
				"encrypted-key",
				clock.instant());
		when(mapper.selectById(organizationId)).thenReturn(configuration);
		when(cipher.decrypt(organizationId, "encrypted-key")).thenReturn("sk-test");
		when(client.testConnection(any())).thenReturn("连接成功");
		var service = new AiModelService(
				client,
				mapper,
				modelCallMapper,
				cipher,
				new AiModelDefaultsProperties("https://dashscope.aliyuncs.com/compatible-mode/v1", "qwen-plus"),
				clock);

		var response = service.testConnection(organizationId);

		assertThat(response.status()).isEqualTo("CONNECTED");
		assertThat(response.responsePreview()).isEqualTo("连接成功");
		assertThat(response.latencyMs()).isZero();
	}

	@Test
	void encryptsApiKeyBeforeSavingConfiguration() {
		var client = mock(AiOrchestrationClient.class);
		var mapper = mock(AiModelConfigurationMapper.class);
		var modelCallMapper = mock(ModelCallMapper.class);
		var cipher = mock(SecretCipher.class);
		when(cipher.encrypt(organizationId, "sk-manual")).thenReturn("v1.encrypted");
		var service = new AiModelService(
				client,
				mapper,
				modelCallMapper,
				cipher,
				new AiModelDefaultsProperties("https://dashscope.aliyuncs.com/compatible-mode/v1", "qwen-plus"),
				clock);

		service.update(organizationId, new AiModelUpdateRequest(
				"QWEN",
				"qwen3.7-plus",
				"qwen3.7-text-embedding-flash",
				"https://dashscope.aliyuncs.com/compatible-mode/v1",
				"sk-manual"));

		verify(cipher).encrypt(organizationId, "sk-manual");
		verify(mapper).insert(org.mockito.ArgumentMatchers.argThat((AiModelConfiguration saved) ->
				"qwen3.7-text-embedding-flash".equals(saved.getEmbeddingModel())));
	}

	@Test
	void routesAutonomousAgentToVolcengineAgentPlanWhileKeepingDefaultForMcp() {
		var client = mock(AiOrchestrationClient.class);
		var mapper = mock(AiModelConfigurationMapper.class);
		var modelCallMapper = mock(ModelCallMapper.class);
		var cipher = mock(SecretCipher.class);
		var existing = AiModelConfiguration.create(
				organizationId,
				"QWEN",
				"qwen4-max",
				"qwen3.7-text-embedding-flash",
				"https://dashscope.aliyuncs.com/compatible-mode/v1",
				"enc-qwen",
				clock.instant());
		when(mapper.selectById(organizationId)).thenReturn(existing);
		when(cipher.encrypt(organizationId, "ark-agent-secret")).thenReturn("enc-ark");
		when(cipher.decrypt(organizationId, "enc-qwen")).thenReturn("sk-qwen");
		when(cipher.decrypt(organizationId, "enc-ark")).thenReturn("ark-agent-secret");
		when(client.testConnection(any())).thenReturn("Agent 连接正常");

		var service = new AiModelService(
				client,
				mapper,
				modelCallMapper,
				cipher,
				new AiModelDefaultsProperties("https://dashscope.aliyuncs.com/compatible-mode/v1", "qwen-plus"),
				clock);

		var updated = service.update(organizationId, new AiModelUpdateRequest(
				"QWEN",
				"qwen4-max",
				"qwen3.7-text-embedding-flash",
				"https://dashscope.aliyuncs.com/compatible-mode/v1",
				null,
				true,
				"VOLCENGINE_ARK",
				"doubao-seed-2.1-pro",
				"https://ark.cn-beijing.volces.com/api/plan/v3",
				"ark-agent-secret"));

		assertThat(updated.provider()).isEqualTo("QWEN");
		assertThat(updated.agent()).isNotNull();
		assertThat(updated.agent().enabled()).isTrue();
		assertThat(updated.agent().provider()).isEqualTo("VOLCENGINE_ARK");
		assertThat(updated.agent().model()).isEqualTo("doubao-seed-2.1-pro");
		assertThat(updated.agent().ready()).isTrue();

		var mcpConfig = service.requireRuntimeConfiguration(organizationId);
		var agentConfig = service.requireAgentRuntimeConfiguration(organizationId);
		assertThat(mcpConfig.provider()).isEqualTo("QWEN");
		assertThat(mcpConfig.model()).isEqualTo("qwen4-max");
		assertThat(agentConfig.provider()).isEqualTo("VOLCENGINE_ARK");
		assertThat(agentConfig.model()).isEqualTo("doubao-seed-2.1-pro");
		assertThat(agentConfig.baseUrl()).isEqualTo("https://ark.cn-beijing.volces.com/api/plan/v3");
		assertThat(agentConfig.apiKey()).isEqualTo("ark-agent-secret");

		var agentTest = service.testAgentConnection(organizationId);
		assertThat(agentTest.provider()).isEqualTo("VOLCENGINE_ARK");
		assertThat(agentTest.model()).isEqualTo("doubao-seed-2.1-pro");
		assertThat(agentTest.status()).isEqualTo("CONNECTED");
	}

	@Test
	void fallsBackToDefaultModelWhenAgentChannelDisabledAndReturnsPerModelUsage() {
		var client = mock(AiOrchestrationClient.class);
		var mapper = mock(AiModelConfigurationMapper.class);
		var modelCallMapper = mock(ModelCallMapper.class);
		var cipher = mock(SecretCipher.class);
		var existing = AiModelConfiguration.create(
				organizationId,
				"QWEN",
				"qwen4-max",
				"qwen3.7-text-embedding-flash",
				"https://dashscope.aliyuncs.com/compatible-mode/v1",
				"enc-qwen",
				clock.instant());
		existing.updateAgentConfiguration("VOLCENGINE_ARK", "doubao-seed-2.1-pro", "https://ark.cn-beijing.volces.com/api/plan/v3", "enc-ark", clock.instant());
		when(mapper.selectById(organizationId)).thenReturn(existing);
		when(cipher.decrypt(organizationId, "enc-qwen")).thenReturn("sk-qwen");

		var row = new ModelUsageBreakdownRow();
		row.setProvider("VOLCENGINE_ARK");
		row.setModel("doubao-seed-2.1-pro");
		row.setInputTokens(1200);
		row.setOutputTokens(300);
		row.setSuccessfulCalls(2);
		row.setLastCalledAt(clock.instant());
		when(modelCallMapper.selectUsageByModel(organizationId)).thenReturn(List.of(row));

		var service = new AiModelService(
				client,
				mapper,
				modelCallMapper,
				cipher,
				new AiModelDefaultsProperties("https://dashscope.aliyuncs.com/compatible-mode/v1", "qwen-plus"),
				clock);

		var updated = service.update(organizationId, new AiModelUpdateRequest(
				"QWEN",
				"qwen4-max",
				"qwen3.7-text-embedding-flash",
				"https://dashscope.aliyuncs.com/compatible-mode/v1",
				null,
				false,
				null,
				null,
				null,
				null));

		assertThat(updated.agent().enabled()).isFalse();
		assertThat(updated.usage().models()).hasSize(1);
		assertThat(updated.usage().models().get(0).totalTokens()).isEqualTo(1500);

		var fallback = service.requireAgentRuntimeConfiguration(organizationId);
		assertThat(fallback.provider()).isEqualTo("QWEN");
		assertThat(fallback.model()).isEqualTo("qwen4-max");
	}

	@Test
	void rejectsMcpUsageWhenMemberHasNoAssignedTokens() {
		var memberId = UUID.randomUUID();
		var modelCallMapper = mock(ModelCallMapper.class);
		when(modelCallMapper.selectMemberTokenUsage(organizationId, memberId))
				.thenReturn(new MemberTokenUsageRow(null, 0));
		var service = new AiModelService(
				mock(AiOrchestrationClient.class),
				mock(AiModelConfigurationMapper.class),
				modelCallMapper,
				mock(SecretCipher.class),
				new AiModelDefaultsProperties("https://dashscope.aliyuncs.com/compatible-mode/v1", "qwen-plus"),
				clock);

		assertThatThrownBy(() -> service.requireAvailableTokenQuota(organizationId, memberId))
				.isInstanceOf(TokenQuotaExceededException.class)
				.hasMessageContaining("尚未");
	}

	@Test
	void supportsAgentModelSwitchingWithoutConsumingMcpQuotaAndEnforcesSeparateEmbeddingQuota() {
		var memberId = UUID.randomUUID();
		var client = mock(AiOrchestrationClient.class);
		var mapper = mock(AiModelConfigurationMapper.class);
		var modelCallMapper = mock(ModelCallMapper.class);
		var cipher = mock(SecretCipher.class);
		var existing = AiModelConfiguration.create(
				organizationId,
				"QWEN",
				"qwen4-max",
				"qwen3.7-text-embedding-flash",
				"https://dashscope.aliyuncs.com/compatible-mode/v1",
				"enc-qwen",
				clock.instant());
		existing.updateAgentConfiguration(
				"VOLCENGINE_ARK",
				"doubao-seed-2.1-pro",
				"https://ark.cn-beijing.volces.com/api/plan/v3",
				"enc-ark",
				"doubao-seed-2.1-pro,deepseek-v4-pro,kimi-k3",
				clock.instant());
		when(mapper.selectById(organizationId)).thenReturn(existing);
		when(cipher.decrypt(organizationId, "enc-ark")).thenReturn("ark-secret");
		when(cipher.decrypt(organizationId, "enc-qwen")).thenReturn("qwen-secret");
		// MCP 免费普通额度已耗尽，但向量模型配额独立校验
		when(modelCallMapper.selectMemberTokenUsage(organizationId, memberId))
				.thenReturn(new MemberTokenUsageRow(10_000L, 10_000L, 50_000L, 50_000L, 200_000L));

		var service = new AiModelService(
				client,
				mapper,
				modelCallMapper,
				cipher,
				new AiModelDefaultsProperties("https://dashscope.aliyuncs.com/compatible-mode/v1", "qwen-plus"),
				clock);

		var status = service.status(organizationId, memberId);
		assertThat(status.agent().availableModels()).containsExactly("doubao-seed-2.1-pro", "deepseek-v4-pro", "kimi-k3");
		assertThat(status.usage().memberEmbeddingAllocatedTokens()).isEqualTo(50_000L);
		assertThat(status.usage().memberEmbeddingRemainingTokens()).isEqualTo(0L);

		// 切到独立 Agent 通道内的 deepseek-v4-pro，不受 MCP 免费额度耗尽限制
		var resolvedAgent = service.resolveAgentRuntimeConfiguration(organizationId, memberId, "deepseek-v4-pro");
		assertThat(resolvedAgent.independentChannel()).isTrue();
		assertThat(resolvedAgent.configuration().model()).isEqualTo("deepseek-v4-pro");
		assertThat(resolvedAgent.configuration().provider()).isEqualTo("VOLCENGINE_ARK");

		// 切回默认 MCP 模型 qwen4-max 时会校验 MCP 普通对话额度
		assertThatThrownBy(() -> service.resolveAgentRuntimeConfiguration(organizationId, memberId, "qwen4-max"))
				.isInstanceOf(TokenQuotaExceededException.class);

		// 向量模型独立额度耗尽时会触发向量配额异常
		assertThatThrownBy(() -> service.requireAvailableEmbeddingQuota(organizationId, memberId))
				.isInstanceOf(TokenQuotaExceededException.class)
				.hasMessageContaining("向量模型");
	}

	@Test
	void computesOfficialAfpDeductionFormulaAndExposesTieredVolcenginePresets() {
		// 官方示例验证：doubao-seed-evolving，输入 50,000 + 输出 500，系数 2.5 -> 12.625 AFP
		assertThat(AiModelService.estimateAfp("VOLCENGINE_ARK", "doubao-seed-evolving", 50_000L, 500L))
				.isEqualTo(12.625);
		// 极速档 doubao-seed-2.0-mini，系数 0.25 -> (40,000 * 0.25) / 10,000 = 1.0 AFP
		assertThat(AiModelService.estimateAfp("VOLCENGINE_ARK", "doubao-seed-2.0-mini", 40_000L, 0L))
				.isEqualTo(1.0);
		// 旗舰档 kimi-k3.1-pro，系数 7.0 -> (10,000 * 7.0) / 10,000 = 7.0 AFP
		assertThat(AiModelService.estimateAfp("VOLCENGINE_ARK", "kimi-k3.1-pro", 10_000L, 0L))
				.isEqualTo(7.0);
		// 默认列表不含即将下线的 kimi-k3，包含全部 13 个在售文本模型
		assertThat(AiModelService.DEFAULT_VOLCENGINE_AGENT_MODELS)
				.hasSize(13)
				.doesNotContain("kimi-k3")
				.contains("doubao-seed-2.0-mini", "doubao-seed-2.1-lite", "doubao-seed-2.1-pro", "kimi-k3.1-pro", "glm-5.4");
	}

	@Test
	void calibratesExternalAfpBaselineAndAddsSubsequentUsageWithoutDoubleCounting() {
		var mapper = mock(AiModelConfigurationMapper.class);
		var modelCallMapper = mock(ModelCallMapper.class);
		var cipher = mock(SecretCipher.class);
		var existing = AiModelConfiguration.create(
				organizationId,
				"QWEN",
				"qwen4-max",
				"qwen3.7-text-embedding-flash",
				"https://dashscope.aliyuncs.com/compatible-mode/v1",
				"enc-qwen",
				clock.instant());
		when(mapper.selectById(organizationId)).thenReturn(existing);
		when(cipher.decrypt(organizationId, "enc-qwen")).thenReturn("sk-qwen");

		var newCallRow = new ModelUsageBreakdownRow();
		newCallRow.setProvider("VOLCENGINE_ARK");
		newCallRow.setModel("doubao-seed-2.1-pro");
		newCallRow.setInputTokens(10_000);
		newCallRow.setOutputTokens(0);
		newCallRow.setSuccessfulCalls(1);
		when(modelCallMapper.selectAgentUsageByModelSince(organizationId, clock.instant()))
				.thenReturn(List.of(newCallRow));

		var service = new AiModelService(
				mock(AiOrchestrationClient.class),
				mapper,
				modelCallMapper,
				cipher,
				new AiModelDefaultsProperties("https://dashscope.aliyuncs.com/compatible-mode/v1", "qwen-plus"),
				clock);

		var calibrated = service.calibrateAgentAfp(
				organizationId,
				null,
				new com.yourcompany.salesagent.ai.api.AiAgentAfpCalibrationRequest(
						new java.math.BigDecimal("95"), null, null));

		assertThat(calibrated.usage().agent().calibratedAt()).isEqualTo(clock.instant());
		// 95 基线 + 10,000 * 2.5 / 10,000 (2.5 AFP) = 97.5 AFP
		assertThat(calibrated.usage().agent().last5HoursAfp()).isEqualTo(97.5);
		assertThat(calibrated.usage().agent().last7DaysAfp()).isEqualTo(97.5);
		assertThat(calibrated.usage().agent().last30DaysAfp()).isEqualTo(97.5);
		assertThat(calibrated.usage().agent().totalEstimatedAfp()).isEqualTo(97.5);
	}

	@Test
	void syncsVolcengineAgentPlanModelsUsingEncryptedAkSk() {
		var mapper = mock(AiModelConfigurationMapper.class);
		var modelCallMapper = mock(ModelCallMapper.class);
		var cipher = mock(SecretCipher.class);
		var syncClient = mock(AgentModelCatalogSyncClient.class);
		var existing = AiModelConfiguration.create(
				organizationId,
				"QWEN",
				"qwen4-max",
				"qwen3.7-text-embedding-flash",
				"https://dashscope.aliyuncs.com/compatible-mode/v1",
				"enc-qwen",
				clock.instant());
		when(mapper.selectById(organizationId)).thenReturn(existing);
		when(cipher.encrypt(organizationId, "ark-plan-key")).thenReturn("enc-ark-key");
		when(cipher.encrypt(organizationId, "AKLT-demo")).thenReturn("enc-ak");
		when(cipher.encrypt(organizationId, "SK-demo")).thenReturn("enc-sk");
		when(cipher.decrypt(organizationId, "enc-qwen")).thenReturn("sk-qwen");
		when(cipher.decrypt(organizationId, "enc-ark-key")).thenReturn("ark-plan-key");
		when(cipher.decrypt(organizationId, "enc-ak")).thenReturn("AKLT-demo");
		when(cipher.decrypt(organizationId, "enc-sk")).thenReturn("SK-demo");
		when(syncClient.fetchVolcengineAgentPlanModels(
				"https://ark.cn-beijing.volces.com/api/plan/v3", "AKLT-demo", "SK-demo"))
				.thenReturn(List.of("doubao-seed-2.1-pro", "deepseek-v4.1-flash-economy", "glm-5.4"));

		var service = new AiModelService(
				mock(AiOrchestrationClient.class),
				mapper,
				modelCallMapper,
				cipher,
				new AiModelDefaultsProperties("https://dashscope.aliyuncs.com/compatible-mode/v1", "qwen-plus"),
				clock,
				syncClient);

		var saved = service.update(organizationId, new AiModelUpdateRequest(
				"QWEN",
				"qwen4-max",
				"qwen3.7-text-embedding-flash",
				"https://dashscope.aliyuncs.com/compatible-mode/v1",
				null,
				true,
				"VOLCENGINE_ARK",
				"doubao-seed-2.1-pro",
				"https://ark.cn-beijing.volces.com/api/plan/v3",
				"ark-plan-key",
				null,
				"AKLT-demo",
				"SK-demo"));

		assertThat(saved.agent().controlPlaneCredentialsConfigured()).isTrue();

		var synced = service.syncAgentModels(organizationId, null);
		assertThat(synced.source()).isEqualTo("VOLCENGINE_OPENAPI");
		assertThat(synced.syncedCount()).isEqualTo(3);
		assertThat(synced.models()).containsExactly("doubao-seed-2.1-pro", "deepseek-v4.1-flash-economy", "glm-5.4");
		assertThat(synced.syncedAt()).isEqualTo(clock.instant());
		assertThat(synced.status().agent().modelsSyncedAt()).isEqualTo(clock.instant());
	}

	@Test
	void rejectsVolcengineSyncWhenControlPlaneCredentialsMissing() {
		var mapper = mock(AiModelConfigurationMapper.class);
		var modelCallMapper = mock(ModelCallMapper.class);
		var cipher = mock(SecretCipher.class);
		var syncClient = mock(AgentModelCatalogSyncClient.class);
		var existing = AiModelConfiguration.create(
				organizationId,
				"QWEN",
				"qwen4-max",
				"qwen3.7-text-embedding-flash",
				"https://dashscope.aliyuncs.com/compatible-mode/v1",
				"enc-qwen",
				clock.instant());
		existing.updateAgentConfiguration(
				"VOLCENGINE_ARK",
				"doubao-seed-2.1-pro",
				"https://ark.cn-beijing.volces.com/api/plan/v3",
				"enc-ark-key",
				null,
				clock.instant());
		when(mapper.selectById(organizationId)).thenReturn(existing);

		var service = new AiModelService(
				mock(AiOrchestrationClient.class),
				mapper,
				modelCallMapper,
				cipher,
				new AiModelDefaultsProperties("https://dashscope.aliyuncs.com/compatible-mode/v1", "qwen-plus"),
				clock,
				syncClient);

		assertThatThrownBy(() -> service.syncAgentModels(organizationId, null))
				.isInstanceOf(AiModelConfigurationException.class)
				.hasMessageContaining("AccessKey ID");
	}

	@Test
	void defaultsKnowledgeEmbeddingToDoubaoVisionWhenVolcengineAgentChannelIsActive() {
		var mapper = mock(AiModelConfigurationMapper.class);
		var modelCallMapper = mock(ModelCallMapper.class);
		var cipher = mock(SecretCipher.class);
		var existing = AiModelConfiguration.create(
				organizationId,
				"QWEN",
				"qwen4-max",
				"qwen3.7-text-embedding-flash",
				"https://dashscope.aliyuncs.com/compatible-mode/v1",
				"enc-qwen",
				clock.instant());
		existing.updateAgentConfiguration(
				"VOLCENGINE_ARK",
				"doubao-seed-2.1-pro",
				"https://ark.cn-beijing.volces.com/api/plan/v3",
				"enc-ark-key",
				"doubao-seed-2.1-pro,doubao-embedding-vision-251215",
				clock.instant());
		when(mapper.selectById(organizationId)).thenReturn(existing);
		when(cipher.decrypt(organizationId, "enc-qwen")).thenReturn("sk-qwen");
		when(cipher.decrypt(organizationId, "enc-ark-key")).thenReturn("ark-plan-key");

		var service = new AiModelService(
				mock(AiOrchestrationClient.class),
				mapper,
				modelCallMapper,
				cipher,
				new AiModelDefaultsProperties("https://dashscope.aliyuncs.com/compatible-mode/v1", "qwen-plus"),
				clock);

		var embeddingConfig = service.findEmbeddingRuntimeConfiguration(organizationId).orElseThrow();
		assertThat(embeddingConfig.provider()).isEqualTo("VOLCENGINE_ARK");
		assertThat(embeddingConfig.embeddingModel()).isEqualTo("doubao-embedding-vision-251215");
		assertThat(embeddingConfig.baseUrl()).isEqualTo("https://ark.cn-beijing.volces.com/api/plan/v3");
		assertThat(embeddingConfig.apiKey()).isEqualTo("ark-plan-key");
		assertThat(service.usesIndependentAgentEmbedding(organizationId)).isTrue();
		assertThat(service.status(organizationId).agent().embeddingModel()).isEqualTo("doubao-embedding-vision-251215");
	}

	@Test
	void resetsWeeklyAfpAtMondayMidnightBeijingTimeAndExpiresPreviousWeekCalibration() {
		// 2026-12-03 14:30+08:00 (周四) -> 本周一 00:00+08:00 为 2026-11-30 00:00+08:00 (2026-11-29T16:00:00Z)
		var thursdayBeijing = Instant.parse("2026-12-03T06:30:00Z");
		var mondayMidnightUtc = Instant.parse("2026-11-29T16:00:00Z");
		assertThat(AiModelService.startOfCurrentWeekMonday(thursdayBeijing)).isEqualTo(mondayMidnightUtc);
		assertThat(AiModelService.startOfCurrentWeekMonday(mondayMidnightUtc)).isEqualTo(mondayMidnightUtc);
		// 周日 23:59:59+08:00 仍属于同一周
		assertThat(AiModelService.startOfCurrentWeekMonday(Instant.parse("2026-12-06T15:59:59Z")))
				.isEqualTo(mondayMidnightUtc);

		var mapper = mock(AiModelConfigurationMapper.class);
		var modelCallMapper = mock(ModelCallMapper.class);
		var cipher = mock(SecretCipher.class);
		var existing = AiModelConfiguration.create(
				organizationId,
				"QWEN",
				"qwen4-max",
				"qwen3.7-text-embedding-flash",
				"https://dashscope.aliyuncs.com/compatible-mode/v1",
				"enc-qwen",
				thursdayBeijing);
		// 上周日 23:50+08:00 校准过 500 AFP 基线（已过本周一 00:00 刷新线，应自动失效）
		existing.updateAgentAfpCalibration(
				new java.math.BigDecimal("100"),
				new java.math.BigDecimal("500"),
				new java.math.BigDecimal("800"),
				Instant.parse("2026-11-29T15:50:00Z"),
				thursdayBeijing);
		when(mapper.selectById(organizationId)).thenReturn(existing);
		when(cipher.decrypt(organizationId, "enc-qwen")).thenReturn("sk-qwen");

		var thisWeekRow = new ModelUsageBreakdownRow();
		thisWeekRow.setProvider("VOLCENGINE_ARK");
		thisWeekRow.setModel("doubao-seed-2.1-pro");
		thisWeekRow.setInputTokens(20_000);
		thisWeekRow.setOutputTokens(0);
		thisWeekRow.setSuccessfulCalls(2);
		when(modelCallMapper.selectAgentUsageByModelSince(organizationId, mondayMidnightUtc))
				.thenReturn(List.of(thisWeekRow));

		var service = new AiModelService(
				mock(AiOrchestrationClient.class),
				mapper,
				modelCallMapper,
				cipher,
				new AiModelDefaultsProperties("https://dashscope.aliyuncs.com/compatible-mode/v1", "qwen-plus"),
				Clock.fixed(thursdayBeijing, ZoneOffset.UTC));

		var status = service.status(organizationId);
		// 上周校准的 500 基线已过期，仅统计本周一 00:00 后的 20,000 * 2.5 / 10,000 = 5.0 AFP
		assertThat(status.usage().agent().last7DaysAfp()).isEqualTo(5.0);
		// 30 天内校准基线仍有效（800 AFP）
		assertThat(status.usage().agent().last30DaysAfp()).isEqualTo(800.0);
	}

	@Test
	void personalConfigurationFollowsUserAcrossTeamsUsingStoredOrganizationAad() {
		var orgA = organizationId;
		var orgB = UUID.fromString("00000000-0000-0000-0000-000000000002");
		var memberA = UUID.randomUUID();
		var memberB = UUID.randomUUID();
		var userId = UUID.randomUUID();

		var personalRow = AiModelConfiguration.create(
				orgA,
				"QWEN",
				"qwen-max",
				"qwen3.7-text-embedding-flash",
				"https://dashscope.aliyuncs.com/compatible-mode/v1",
				"v1.enc-from-orgA",
				clock.instant());
		personalRow.setMemberId(memberA);
		personalRow.setUserId(userId);

		var teamMapper = mock(AiModelConfigurationMapper.class);
		var memberMapper = mock(MemberAiModelConfigurationMapper.class);
		var modelCallMapper = mock(ModelCallMapper.class);
		var cipher = mock(SecretCipher.class);
		var client = mock(AiOrchestrationClient.class);

		when(memberMapper.selectByOrgAndMember(orgB, memberB)).thenReturn(personalRow);
		when(cipher.decrypt(orgA, "v1.enc-from-orgA")).thenReturn("sk-personal-key");
		when(client.testConnection(any())).thenReturn("OK");

		var service = new AiModelService(
				client,
				teamMapper,
				memberMapper,
				modelCallMapper,
				cipher,
				new AiModelDefaultsProperties("https://dashscope.aliyuncs.com/compatible-mode/v1", "qwen-plus"),
				clock,
				mock(AgentModelCatalogSyncClient.class));

		// 切到团队 B 后，能直接读取并解密在团队 A 配置的个人模型（使用存储行原始 orgA AAD）
		var statusInTeamB = service.status(orgB, memberB);
		assertThat(statusInTeamB.ready()).isTrue();
		assertThat(statusInTeamB.personalConfigured()).isTrue();
		assertThat(statusInTeamB.configScope()).isEqualTo("PERSONAL");
		assertThat(statusInTeamB.model()).isEqualTo("qwen-max");

		var testRes = service.testConnection(orgB, memberB);
		assertThat(testRes.status()).isEqualTo("CONNECTED");
		verify(cipher, org.mockito.Mockito.atLeastOnce()).decrypt(orgA, "v1.enc-from-orgA");
	}

	@Test
	void defaultAndAgentModelsCanBeSavedAndDisabledIndependently() {
		var orgId = UUID.fromString("00000000-0000-0000-0000-000000000021");
		var memberId = UUID.fromString("00000000-0000-0000-0000-000000000022");
		var storedRef = new java.util.concurrent.atomic.AtomicReference<AiModelConfiguration>();

		var teamMapper = mock(AiModelConfigurationMapper.class);
		var memberMapper = mock(MemberAiModelConfigurationMapper.class);
		var modelCallMapper = mock(ModelCallMapper.class);
		var cipher = mock(SecretCipher.class);
		var client = mock(AiOrchestrationClient.class);

		when(memberMapper.selectByOrgAndMember(orgId, memberId)).thenAnswer(inv -> storedRef.get());
		org.mockito.Mockito.doAnswer(inv -> {
			storedRef.set(inv.getArgument(0));
			return 1;
		}).when(memberMapper).insert(any());
		org.mockito.Mockito.doAnswer(inv -> {
			storedRef.set(inv.getArgument(0));
			return 1;
		}).when(memberMapper).update(any());

		when(cipher.encrypt(orgId, "ark-only-key")).thenReturn("v1.enc-ark");
		when(cipher.decrypt(orgId, "v1.enc-ark")).thenReturn("ark-only-key");
		when(cipher.encrypt(orgId, "qwen-default-key")).thenReturn("v1.enc-qwen");
		when(cipher.decrypt(orgId, "v1.enc-qwen")).thenReturn("qwen-default-key");

		var service = new AiModelService(
				client,
				teamMapper,
				memberMapper,
				modelCallMapper,
				cipher,
				new AiModelDefaultsProperties("https://dashscope.aliyuncs.com/compatible-mode/v1", "qwen-plus"),
				clock,
				mock(AgentModelCatalogSyncClient.class));

		// 1. 在未配置默认 AI 模型的情况下，单独保存自主 Agent 专用模型
		var afterAgentOnly = service.updateAgent(orgId, memberId, new AiAgentModelUpdateRequest(
				true,
				"VOLCENGINE_ARK",
				"doubao-seed-2.1-pro",
				"https://ark.cn-beijing.volces.com/api/plan/v3",
				"ark-only-key"));
		assertThat(afterAgentOnly.apiKeyConfigured()).isFalse();
		assertThat(afterAgentOnly.ready()).isFalse();
		assertThat(afterAgentOnly.agent().enabled()).isTrue();
		assertThat(afterAgentOnly.agent().ready()).isTrue();
		assertThat(afterAgentOnly.agent().model()).isEqualTo("doubao-seed-2.1-pro");

		var resolvedAgent = service.resolveAgentRuntimeConfiguration(orgId, memberId, null);
		assertThat(resolvedAgent.independentChannel()).isTrue();
		assertThat(resolvedAgent.configuration().apiKey()).isEqualTo("ark-only-key");

		// 2. 随后单独保存默认 AI 模型，不覆盖已保存的自主 Agent 配置
		var afterDefaultSave = service.update(orgId, memberId, new AiModelUpdateRequest(
				"QWEN",
				"qwen4-max",
				"qwen3.7-text-embedding-flash",
				"https://dashscope.aliyuncs.com/compatible-mode/v1",
				"qwen-default-key"));
		assertThat(afterDefaultSave.ready()).isTrue();
		assertThat(afterDefaultSave.model()).isEqualTo("qwen4-max");
		assertThat(afterDefaultSave.agent().enabled()).isTrue();
		assertThat(afterDefaultSave.agent().ready()).isTrue();
		assertThat(afterDefaultSave.agent().model()).isEqualTo("doubao-seed-2.1-pro");

		// 3. 单独关闭自主 Agent 通道，不影响已保存的默认 AI 模型
		var afterDisableAgent = service.updateAgent(orgId, memberId, new AiAgentModelUpdateRequest(
				false, null, null, null, null));
		assertThat(afterDisableAgent.ready()).isTrue();
		assertThat(afterDisableAgent.model()).isEqualTo("qwen4-max");
		assertThat(afterDisableAgent.agent().enabled()).isFalse();
	}

	@Test
	void volcengineGetAfpUsageApiPopulatesRealTimeQuotaAndUsed() {
		var orgId = UUID.fromString("00000000-0000-0000-0000-000000000031");
		var memberId = UUID.fromString("00000000-0000-0000-0000-000000000032");
		var userId = UUID.fromString("00000000-0000-0000-0000-000000000033");

		var row = AiModelConfiguration.createAgentOnly(orgId, clock.instant());
		row.setMemberId(memberId);
		row.setUserId(userId);
		row.updateAgentConfiguration(
				"VOLCENGINE_ARK",
				"doubao-seed-2.1-pro",
				"https://ark.cn-beijing.volces.com/api/plan/v3",
				"v1.enc-ark-key",
				"doubao-seed-2.1-pro",
				clock.instant());
		row.updateAgentControlPlaneCredentials("v1.enc-ak", "v1.enc-sk", clock.instant());

		var teamMapper = mock(AiModelConfigurationMapper.class);
		var memberMapper = mock(MemberAiModelConfigurationMapper.class);
		var modelCallMapper = mock(ModelCallMapper.class);
		var cipher = mock(SecretCipher.class);
		var syncClient = mock(AgentModelCatalogSyncClient.class);

		when(memberMapper.selectByOrgAndMember(orgId, memberId)).thenReturn(row);
		when(cipher.decrypt(orgId, "v1.enc-ark-key")).thenReturn("ark-key");
		when(cipher.decrypt(orgId, "v1.enc-ak")).thenReturn("AK-real");
		when(cipher.decrypt(orgId, "v1.enc-sk")).thenReturn("SK-real");
		when(syncClient.fetchVolcengineAfpUsage("https://ark.cn-beijing.volces.com/api/plan/v3", "AK-real", "SK-real"))
				.thenReturn(new AgentModelCatalogSyncClient.VolcengineAfpUsageSnapshot(
						"Large", 123.5, 4000.0, 888.25, 14000.0, 2100.0, 40000.0, clock.instant()));

		var service = new AiModelService(
				mock(AiOrchestrationClient.class),
				teamMapper,
				memberMapper,
				modelCallMapper,
				cipher,
				new AiModelDefaultsProperties("https://dashscope.aliyuncs.com/compatible-mode/v1", "qwen-plus"),
				clock,
				syncClient);

		var synced = service.syncAgentAfpUsage(orgId, memberId);
		assertThat(synced.usage().agent().afpSource()).isEqualTo("VOLCENGINE_API");
		assertThat(synced.usage().agent().afpPlanType()).isEqualTo("Large");
		assertThat(synced.usage().agent().last5HoursAfp()).isEqualTo(123.5);
		assertThat(synced.usage().agent().fiveHourAfpLimit()).isEqualTo(4000.0);
		assertThat(synced.usage().agent().last7DaysAfp()).isEqualTo(888.25);
		assertThat(synced.usage().agent().weeklyAfpLimit()).isEqualTo(14000.0);
		assertThat(synced.usage().agent().last30DaysAfp()).isEqualTo(2100.0);
		assertThat(synced.usage().agent().monthlyAfpLimit()).isEqualTo(40000.0);
		verify(memberMapper).update(any(AiModelConfiguration.class));
	}

	@Test
	void personalDefaultKeyBypassesTeamTokenQuotaAndResolvesPersonalDoubaoEmbeddingAcrossTeams() {
		var orgA = UUID.fromString("00000000-0000-0000-0000-000000000041");
		var memberA = UUID.fromString("00000000-0000-0000-0000-000000000042");
		var orgB = UUID.fromString("00000000-0000-0000-0000-000000000043");
		var memberB = UUID.fromString("00000000-0000-0000-0000-000000000044");
		var userId = UUID.fromString("00000000-0000-0000-0000-000000000045");

		var personalRow = AiModelConfiguration.create(
				orgA,
				"QWEN",
				"qwen4-max",
				"qwen3.7-text-embedding-flash",
				"https://dashscope.aliyuncs.com/compatible-mode/v1",
				"v1.enc-qwen-orgA",
				clock.instant());
		personalRow.setMemberId(memberA);
		personalRow.setUserId(userId);
		personalRow.updateAgentConfiguration(
				"VOLCENGINE_ARK",
				"doubao-seed-2.1-pro",
				"https://ark.cn-beijing.volces.com/api/plan/v3",
				"v1.enc-ark-orgA",
				"doubao-seed-2.1-pro,doubao-embedding-vision",
				clock.instant());

		var teamMapper = mock(AiModelConfigurationMapper.class);
		var memberMapper = mock(MemberAiModelConfigurationMapper.class);
		var modelCallMapper = mock(ModelCallMapper.class);
		var cipher = mock(SecretCipher.class);

		// 团队 B 没有任何团队配置，也没有给成员分配团队 Token 额度（selectMemberTokenUsage 返回 null）
		when(teamMapper.selectById(orgB)).thenReturn(null);
		when(memberMapper.selectByOrgAndMember(orgB, memberB)).thenReturn(personalRow);
		when(modelCallMapper.selectMemberTokenUsage(orgB, memberB)).thenReturn(null);
		when(cipher.decrypt(orgA, "v1.enc-qwen-orgA")).thenReturn("sk-personal-qwen");
		when(cipher.decrypt(orgA, "v1.enc-ark-orgA")).thenReturn("sk-personal-ark");

		var service = new AiModelService(
				mock(AiOrchestrationClient.class),
				teamMapper,
				memberMapper,
				modelCallMapper,
				cipher,
				new AiModelDefaultsProperties("https://dashscope.aliyuncs.com/compatible-mode/v1", "qwen-plus"),
				clock,
				mock(AgentModelCatalogSyncClient.class));

		// 1. 个人默认 Key 不受团队 B 的 Token / Embedding 配额阻断
		var runtime = service.requireRuntimeConfiguration(orgB, memberB);
		assertThat(runtime.model()).isEqualTo("qwen4-max");
		assertThat(runtime.apiKey()).isEqualTo("sk-personal-qwen");
		service.requireAvailableEmbeddingQuota(orgB, memberB);

		// 2. 知识库向量化能正确命中个人跨团队方舟豆包向量模型（使用原始 orgA AAD 解密）
		assertThat(service.usesIndependentAgentEmbedding(orgB, memberB)).isTrue();
		var embedding = service.findEmbeddingRuntimeConfiguration(orgB, memberB).orElseThrow();
		assertThat(embedding.provider()).isEqualTo("VOLCENGINE_ARK");
		assertThat(embedding.embeddingModel()).isEqualTo("doubao-embedding-vision");
		assertThat(embedding.apiKey()).isEqualTo("sk-personal-ark");
	}
}
