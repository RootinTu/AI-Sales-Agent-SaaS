package com.yourcompany.salesagent.assistant.api;

import java.util.List;

public record AssistantCapabilitiesResponse(
		String planCode,
		boolean svip,
		boolean desktopClient,
		boolean agentModeAvailable,
		String defaultMode,
		List<String> availableModes,
		String unavailableReason,
		List<String> agentCapabilities,
		boolean customerServiceAvailable,
		String customerServiceUnavailableReason) {

	public AssistantCapabilitiesResponse(
			String planCode,
			boolean svip,
			boolean desktopClient,
			boolean agentModeAvailable,
			String defaultMode,
			List<String> availableModes,
			String unavailableReason,
			List<String> agentCapabilities) {
		this(
				planCode,
				svip,
				desktopClient,
				agentModeAvailable,
				defaultMode,
				availableModes,
				unavailableReason,
				agentCapabilities,
				agentModeAvailable,
				agentModeAvailable ? null : "智能客服通道（Telegram / 飞书）仅开放给桌面客户端和企业 SVIP 用户");
	}
}
