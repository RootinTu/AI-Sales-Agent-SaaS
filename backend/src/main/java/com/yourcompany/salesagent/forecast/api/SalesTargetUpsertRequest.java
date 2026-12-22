package com.yourcompany.salesagent.forecast.api;

import java.math.BigDecimal;
import java.util.UUID;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

public record SalesTargetUpsertRequest(
		@NotBlank @Pattern(regexp = "TEAM|OWNER", message = "目标范围必须是 TEAM 或 OWNER") String scopeType,
		UUID ownerMemberId,
		@NotBlank @Pattern(regexp = "MONTH|QUARTER|YEAR", message = "目标周期必须是 MONTH、QUARTER 或 YEAR") String periodType,
		@NotBlank String periodKey,
		@NotNull @DecimalMin(value = "0.01", message = "目标金额必须大于 0") BigDecimal targetAmount,
		@Pattern(regexp = "^[A-Z]{3}$", message = "币种必须为 3 位大写字母，例如 CNY") String currency,
		Long version) {
}
