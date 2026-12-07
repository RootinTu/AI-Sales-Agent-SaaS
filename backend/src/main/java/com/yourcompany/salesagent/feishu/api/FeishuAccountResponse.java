package com.yourcompany.salesagent.feishu.api;

import java.time.Instant;
import java.util.UUID;

public record FeishuAccountResponse(
		boolean configured,
		UUID organizationId,
		String appId,
		boolean hasAppSecret,
		boolean hasVerificationToken,
		boolean hasEncryptKey,
		String apiBaseUrl,
		String botOpenId,
		String botName,
		String recommendedWebhookPath,
		boolean enabled,
		Instant lastEventAt,
		String lastError,
		long version,
		Instant updatedAt) {
}
