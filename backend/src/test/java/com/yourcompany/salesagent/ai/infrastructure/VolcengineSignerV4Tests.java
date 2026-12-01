package com.yourcompany.salesagent.ai.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.yourcompany.salesagent.ai.application.AiModelConnectionException;

class VolcengineSignerV4Tests {

	@Test
	void generatesDeterministicVolcengineV4Signature() {
		var signed = VolcengineSignerV4.sign(
				"POST",
				"open.volcengineapi.com",
				"/",
				Map.of(
						"Version", "2024-01-01",
						"Action", "ListArkAgentPlanModel",
						"Region", "cn-beijing"),
				"application/json; charset=utf-8",
				"{\"Edition\":\"personal\"}".getBytes(StandardCharsets.UTF_8),
				"AKLT-test-access-key",
				"test-secret-key",
				"cn-beijing",
				"ark",
				Instant.parse("2026-12-01T06:00:00Z"));

		assertThat(signed.xDate()).isEqualTo("20261201T060000Z");
		assertThat(signed.canonicalQueryString())
				.isEqualTo("Action=ListArkAgentPlanModel&Region=cn-beijing&Version=2024-01-01");
		assertThat(signed.authorization())
				.startsWith("HMAC-SHA256 Credential=AKLT-test-access-key/20261201/cn-beijing/ark/request, "
						+ "SignedHeaders=content-type;host;x-content-sha256;x-date, Signature=");
		assertThat(signed.xContentSha256()).hasSize(64);
	}

	@Test
	void resolvesRegionAndParsesVolcengineAndOpenAiResponses() {
		var client = new HttpAgentModelCatalogSyncClient(
				Clock.fixed(Instant.parse("2026-12-01T06:00:00Z"), ZoneOffset.UTC));

		assertThat(HttpAgentModelCatalogSyncClient.resolveVolcengineRegion("https://ark.cn-beijing.volces.com/api/plan/v3"))
				.isEqualTo("cn-beijing");
		assertThat(HttpAgentModelCatalogSyncClient.resolveVolcengineRegion("https://ark.ap-southeast-1.volces.com/api/plan/v3"))
				.isEqualTo("ap-southeast-1");
		assertThat(HttpAgentModelCatalogSyncClient.resolveVolcengineRegion("https://custom.example.com/v1"))
				.isEqualTo("cn-beijing");

		var volcModels = client.parseVolcengineModelsResponse(200, """
				{
				  "ResponseMetadata": { "Action": "ListArkAgentPlanModel" },
				  "Result": {
				    "Datas": [
				      { "ModelID": "doubao-seed-2.1-pro", "Status": "active" },
				      { "ModelID": "deepseek-v4.1-flash-economy" },
				      { "ModelID": "legacy-offline-model", "Status": "offline" },
				      { "ModelID": "glm-5.4" }
				    ]
				  }
				}
				""");
		assertThat(volcModels).containsExactly("doubao-seed-2.1-pro", "deepseek-v4.1-flash-economy", "glm-5.4");

		assertThatThrownBy(() -> client.parseVolcengineModelsResponse(403, """
				{
				  "ResponseMetadata": {
				    "Error": { "Code": "InvalidAccessKey", "Message": "AK invalid" }
				  }
				}
				"""))
				.isInstanceOf(AiModelConnectionException.class)
				.hasMessageContaining("火山引擎 AK/SK 鉴权失败");

		var openAiModels = client.parseOpenAiModelsResponse("""
				{
				  "data": [
				    { "id": "qwen4-max" },
				    { "id": "qwen3.7-plus" }
				  ]
				}
				""");
		assertThat(openAiModels).containsExactly("qwen4-max", "qwen3.7-plus");
	}
}
