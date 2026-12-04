package com.yourcompany.salesagent.wecom.api;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record WeComBotConfigRequest(
		@NotBlank(message = "请输入企微智能机器人 Bot ID")
		@Size(max = 128, message = "Bot ID 不能超过 128 个字符")
		String botId,
		@Size(max = 500, message = "Secret 不能超过 500 个字符")
		String secret,
		@Size(max = 500, message = "长连接地址不能超过 500 个字符")
		String wsUrl,
		@NotNull
		Boolean enabled,
		Boolean autoImportLeads,
		Boolean autoImportKnowledge,
		@Pattern(regexp = "PRODUCT|PRICING|PLAYBOOK|CASE_STUDY|POLICY|OTHER", message = "不支持的默认知识库分类")
		String defaultKnowledgeCategory,
		@Pattern(regexp = "TEAM|PRIVATE", message = "不支持的默认知识库可见性")
		String defaultKnowledgeVisibility,
		@Min(0)
		Long version) {
}
