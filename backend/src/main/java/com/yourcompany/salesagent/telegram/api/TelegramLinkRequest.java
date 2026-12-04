package com.yourcompany.salesagent.telegram.api;

import java.util.UUID;

import jakarta.validation.constraints.NotNull;

public record TelegramLinkRequest(
		@NotNull(message = "请选择要关联的客户") UUID customerId) {
}
