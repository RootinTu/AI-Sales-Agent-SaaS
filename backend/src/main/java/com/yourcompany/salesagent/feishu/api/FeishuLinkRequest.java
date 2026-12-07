package com.yourcompany.salesagent.feishu.api;

import java.util.UUID;

import jakarta.validation.constraints.NotNull;

public record FeishuLinkRequest(@NotNull(message = "请选择要关联的客户") UUID customerId) {
}
