package com.yourcompany.salesagent.tool.email;

import java.time.Duration;
import java.util.Map;

import com.yourcompany.salesagent.tool.domain.ToolExecutionContext;
import com.yourcompany.salesagent.tool.domain.ToolResult;
import com.yourcompany.salesagent.tool.domain.ToolRisk;
import com.yourcompany.salesagent.tool.spi.AgentTool;
import com.yourcompany.salesagent.tool.spi.ToolDescriptor;

import org.springframework.stereotype.Component;

/**
 * 审批后校验草稿，执行服务将内容保存为客户时间线备注。发送邮件使用独立的 SendEmailTool。
 */
@Component
public class GenerateEmailDraftTool implements AgentTool {

	@Override
	public ToolDescriptor descriptor() {
		return new ToolDescriptor("email.draft.generate", "v1", ToolRisk.LOW, true, Duration.ofSeconds(10), 0);
	}

	@Override
	public ToolResult execute(ToolExecutionContext context, Map<String, Object> payload) {
		var subject = asString(payload.get("subject"));
		var body = asString(payload.get("body"));
		if (subject == null || subject.isBlank() || body == null || body.isBlank()) {
			return ToolResult.failure("草稿缺少主题或正文，请重新生成跟进建议");
		}
		return ToolResult.success("邮件草稿已生成，未发送", Map.of("subject", subject, "body", body));
	}

	private static String asString(Object value) {
		return value == null ? null : String.valueOf(value);
	}
}
