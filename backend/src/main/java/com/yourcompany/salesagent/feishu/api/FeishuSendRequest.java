package com.yourcompany.salesagent.feishu.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record FeishuSendRequest(
		@NotBlank(message = "回复内容不能为空") @Size(max = 4000, message = "单条飞书消息不能超过 4000 字符") String text,
		@Size(max = 128) String replyToFeishuMessageId) {
}
