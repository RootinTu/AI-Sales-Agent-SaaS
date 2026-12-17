package com.yourcompany.salesagent.assistant.api;

import java.util.Map;
import java.util.UUID;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record DesktopRunResumeRequest(
		@NotNull(message = "缺少 callId") UUID callId,
		@NotBlank @Pattern(regexp = "SUCCEEDED|FAILED|REJECTED|ABORTED", message = "非法端侧执行状态") String status,
		@Size(max = 2000) String summary,
		Map<String, Object> output,
		@Size(max = 500_000) String screenshotBase64,
		@Size(max = 32) String approvalMode) {
}
