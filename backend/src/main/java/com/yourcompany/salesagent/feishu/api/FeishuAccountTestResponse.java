package com.yourcompany.salesagent.feishu.api;

public record FeishuAccountTestResponse(
		boolean ok,
		String botOpenId,
		String botName,
		String message) {
}
