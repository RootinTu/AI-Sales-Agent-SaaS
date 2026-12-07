package com.yourcompany.salesagent.feishu.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record FeishuAccountRequest(
		@NotBlank(message = "请填写飞书 App ID") @Size(max = 128) String appId,
		@Size(max = 256) String appSecret,
		@Size(max = 256) String verificationToken,
		@Size(max = 256) String encryptKey,
		@Size(max = 300) String apiBaseUrl,
		boolean enabled,
		Long version) {
}
