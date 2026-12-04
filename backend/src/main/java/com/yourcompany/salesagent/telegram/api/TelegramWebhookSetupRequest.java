package com.yourcompany.salesagent.telegram.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record TelegramWebhookSetupRequest(
		@NotBlank(message = "请填写 HTTPS Webhook 地址")
		@Size(max = 500) String webhookUrl) {
}
