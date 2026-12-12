package com.yourcompany.salesagent.platform.api;

import java.math.BigDecimal;
import java.time.Instant;

import com.yourcompany.salesagent.platform.infrastructure.PlatformPlanRow;

public record PlatformPlanResponse(
		String code,
		String name,
		String description,
		BigDecimal monthlyPrice,
		BigDecimal yearlyPrice,
		int defaultDurationDays,
		int defaultMaxMembers,
		long defaultAiTokenBudget,
		boolean agentModeEnabled,
		boolean customerServiceEnabled,
		int sortOrder,
		boolean builtIn,
		boolean active,
		long tenantCount,
		Instant createdAt,
		Instant updatedAt) {

	public static PlatformPlanResponse from(PlatformPlanRow row) {
		return new PlatformPlanResponse(
				row.getCode(),
				row.getName(),
				row.getDescription() == null ? "" : row.getDescription(),
				row.getMonthlyPrice() == null ? BigDecimal.ZERO : row.getMonthlyPrice(),
				row.getYearlyPrice() == null ? BigDecimal.ZERO : row.getYearlyPrice(),
				row.getDefaultDurationDays(),
				row.getDefaultMaxMembers(),
				row.getDefaultAiTokenBudget(),
				row.isAgentModeEnabled(),
				row.isCustomerServiceEnabled(),
				row.getSortOrder(),
				row.isBuiltIn(),
				row.isActive(),
				row.getTenantCount(),
				row.getCreatedAt(),
				row.getUpdatedAt());
	}
}
