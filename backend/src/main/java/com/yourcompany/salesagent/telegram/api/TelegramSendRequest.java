package com.yourcompany.salesagent.telegram.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record TelegramSendRequest(
		@NotBlank(message = "回复内容不能为空") @Size(max = 4000, message = "单条 Telegram 消息不能超过 4000 字符") String text,
		Long replyToTelegramMessageId) {
}
