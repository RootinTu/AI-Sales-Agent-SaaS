package com.yourcompany.salesagent.ai.infrastructure;

import java.util.List;

/**
 * 外部模型目录同步客户端：
 * - 火山引擎方舟 Agent Plan：通过控制面 OpenAPI（ListArkAgentPlanModel + Signature V4）拉取套餐可用模型；
 * - OpenAI 兼容 / 百炼等渠道：通过数据面 GET /models 拉取可用模型。
 */
public interface AgentModelCatalogSyncClient {

	List<String> fetchVolcengineAgentPlanModels(String baseUrl, String accessKey, String secretKey);

	List<String> fetchOpenAiCompatibleModels(String baseUrl, String apiKey);
}
