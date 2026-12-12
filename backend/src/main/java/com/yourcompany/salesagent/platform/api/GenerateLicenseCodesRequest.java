package com.yourcompany.salesagent.platform.api;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record GenerateLicenseCodesRequest(
		@NotBlank String planCode,
		@Min(1) @Max(3650) int durationDays,
		@Min(1) @Max(10000) Integer maxMembers,
		@Min(1) @Max(50) Integer count,
		@Min(1) @Max(3650) Integer codeValidDays,
		@Size(max = 255) String note) {
}
