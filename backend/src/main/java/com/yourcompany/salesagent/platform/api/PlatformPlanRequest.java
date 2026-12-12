package com.yourcompany.salesagent.platform.api;

import java.math.BigDecimal;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record PlatformPlanRequest(
		@Pattern(regexp = "^[A-Za-z][A-Za-z0-9_-]{1,31}$", message = "套餐标识需以字母开头，2~32位字母/数字/下划线/连字符")
		String code,
		@NotBlank(message = "套餐名称不能为空")
		@Size(max = 100)
		String name,
		@Size(max = 500)
		String description,
		@NotNull @DecimalMin("0") @Digits(integer = 10, fraction = 2)
		BigDecimal monthlyPrice,
		@NotNull @DecimalMin("0") @Digits(integer = 10, fraction = 2)
		BigDecimal yearlyPrice,
		@NotNull @Min(1) @Max(3650)
		Integer defaultDurationDays,
		@NotNull @Min(1) @Max(10000)
		Integer defaultMaxMembers,
		@NotNull @Min(0)
		Long defaultAiTokenBudget,
		boolean agentModeEnabled,
		boolean customerServiceEnabled,
		@NotNull @Min(0) @Max(9999)
		Integer sortOrder,
		boolean active) {
}
