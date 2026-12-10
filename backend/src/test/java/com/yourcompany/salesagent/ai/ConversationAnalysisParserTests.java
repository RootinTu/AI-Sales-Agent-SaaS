package com.yourcompany.salesagent.ai;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.yourcompany.salesagent.ai.application.ConversationAnalysisParser;

import tools.jackson.databind.json.JsonMapper;

class ConversationAnalysisParserTests {

	private final JsonMapper objectMapper = JsonMapper.builder().build();

	@Test
	void mapsStandardAnalysisSystemPromptSchemaIntoCustomerServiceFields() {
		var raw = """
				```json
				{
				  "summary": "德国客户询价 500 台 10kW 混合逆变器，要求完整 VDE-AR-N 4105 与 CE 证书。",
				  "intentScore": 91,
				  "intentLevel": "HIGH",
				  "sentiment": "POSITIVE",
				  "needs": ["500台 10kW 三相混合逆变器", "FOB 宁波报价与托盘包装尺寸"],
				  "painPoints": ["不接受参数模糊或证书主体不一致"],
				  "objections": ["缺全套认证文件将直接淘汰"],
				  "risks": ["证书型号必须逐字匹配报价单"],
				  "recommendedActions": ["核对 VDE-AR-N 4105 证书并发送完整报价包"],
				  "suggestedNextAction": "24小时内整理完整 CE/VDE PDF 证书包与 FOB 宁波阶梯报价单发给客户",
				  "budgetSignal": "500台单项目订单",
				  "timelineSignal": "目标 ETD 宁波",
				  "decisionMakerSignal": "短名单技术与商务评估方",
				  "evidence": ["500 units is a single project order"]
				}
				```
				""";

		var parsed = ConversationAnalysisParser.parse(
				objectMapper, raw, "EN", "默认下一步", "降级下一步");

		assertThat(parsed.summary()).contains("500 台 10kW");
		assertThat(parsed.intentLevel()).isEqualTo("HIGH");
		assertThat(parsed.sentiment()).isEqualTo("POSITIVE");
		assertThat(parsed.nextAction()).contains("VDE PDF 证书包");
		assertThat(parsed.suggestedLanguage()).isEqualTo("EN");
		assertThat(parsed.keySignals())
				.contains(
						"预算：500台单项目订单",
						"交期/时间：目标 ETD 宁波",
						"决策人：短名单技术与商务评估方",
						"500台 10kW 三相混合逆变器");
		assertThat(parsed.risks()).containsExactly("证书型号必须逐字匹配报价单");
	}

	@Test
	void fallsBackGracefullyWhenOutputIsPlainText() {
		var parsed = ConversationAnalysisParser.parse(
				objectMapper, "客户询问交期与报价", "ZH", "默认下一步", "降级下一步");

		assertThat(parsed.summary()).isEqualTo("客户询问交期与报价");
		assertThat(parsed.nextAction()).isEqualTo("降级下一步");
		assertThat(parsed.suggestedLanguage()).isEqualTo("ZH");
		assertThat(parsed.keySignals()).isEmpty();
	}
}
