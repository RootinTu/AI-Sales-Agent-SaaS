package com.yourcompany.salesagent.auth.api;

import java.util.UUID;

import jakarta.validation.constraints.NotNull;

public record SwitchWorkspaceRequest(
		@NotNull(message = "请选择要切换的工作区")
		UUID organizationId) {
}
