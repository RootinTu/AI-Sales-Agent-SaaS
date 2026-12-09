package com.yourcompany.salesagent.ai.application;

import java.time.Instant;
import java.util.List;

/**
 * 外部模型目录与用量同步端口：
 * - 火山引擎方舟 Agent Plan：通过控制面 OpenAPI（ListArkAgentPlanModel / GetAFPUsage + Signature V4）拉取套餐可用模型与实时 AFP 用量；
 * - OpenAI 兼容 / 百炼等渠道：通过数据面 GET /models 拉取可用模型。
 */
public interface AgentModelCatalogSyncClient {

	record VolcengineAfpUsageSnapshot(
			String planType,
			Double fiveHourUsed,
			Double fiveHourQuota,
			Double weeklyUsed,
			Double weeklyQuota,
			Double monthlyUsed,
			Double monthlyQuota,
			Instant syncedAt) {
	}

	List<String> fetchVolcengineAgentPlanModels(String baseUrl, String accessKey, String secretKey);

	List<String> fetchOpenAiCompatibleModels(String baseUrl, String apiKey);

	default VolcengineAfpUsageSnapshot fetchVolcengineAfpUsage(String baseUrl, String accessKey, String secretKey) {
		return null;
	}
}
