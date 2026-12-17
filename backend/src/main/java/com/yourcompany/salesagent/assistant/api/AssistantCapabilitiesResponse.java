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
		String customerServiceUnavailableReason,
		boolean desktopControlAvailable,
		String desktopControlUnavailableReason) {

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
				agentModeAvailable ? null : "智能客服通道（Telegram / 飞书）仅开放给桌面客户端和企业 SVIP 用户",
				desktopClient && agentModeAvailable,
				desktopClient
						? (agentModeAvailable ? null : "本机电脑操作仅开放给企业 SVIP 团队的桌面客户端")
						: "请下载并使用 Windows 桌面客户端以启用本机电脑操作");
	}

	public AssistantCapabilitiesResponse(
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
		this(
				planCode,
				svip,
				desktopClient,
				agentModeAvailable,
				defaultMode,
				availableModes,
				unavailableReason,
				agentCapabilities,
				customerServiceAvailable,
				customerServiceUnavailableReason,
				desktopClient && agentModeAvailable,
				desktopClient
						? (agentModeAvailable ? null : "本机电脑操作仅开放给企业 SVIP 团队的桌面客户端")
						: "请下载并使用 Windows 桌面客户端以启用本机电脑操作");
	}
}
