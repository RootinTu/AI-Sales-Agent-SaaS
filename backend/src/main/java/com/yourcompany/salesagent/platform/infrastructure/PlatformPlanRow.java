package com.yourcompany.salesagent.platform.infrastructure;

import java.math.BigDecimal;
import java.time.Instant;

public class PlatformPlanRow {
	private String code;
	private String name;
	private String description;
	private BigDecimal monthlyPrice;
	private BigDecimal yearlyPrice;
	private int defaultDurationDays;
	private int defaultMaxMembers;
	private long defaultAiTokenBudget;
	private boolean agentModeEnabled;
	private boolean customerServiceEnabled;
	private int sortOrder;
	private boolean builtIn;
	private boolean active;
	private long tenantCount;
	private Instant createdAt;
	private Instant updatedAt;

	public String getCode() { return code; }
	public void setCode(String code) { this.code = code; }
	public String getName() { return name; }
	public void setName(String name) { this.name = name; }
	public String getDescription() { return description; }
	public void setDescription(String description) { this.description = description; }
	public BigDecimal getMonthlyPrice() { return monthlyPrice; }
	public void setMonthlyPrice(BigDecimal monthlyPrice) { this.monthlyPrice = monthlyPrice; }
	public BigDecimal getYearlyPrice() { return yearlyPrice; }
	public void setYearlyPrice(BigDecimal yearlyPrice) { this.yearlyPrice = yearlyPrice; }
	public int getDefaultDurationDays() { return defaultDurationDays; }
	public void setDefaultDurationDays(int defaultDurationDays) { this.defaultDurationDays = defaultDurationDays; }
	public int getDefaultMaxMembers() { return defaultMaxMembers; }
	public void setDefaultMaxMembers(int defaultMaxMembers) { this.defaultMaxMembers = defaultMaxMembers; }
	public long getDefaultAiTokenBudget() { return defaultAiTokenBudget; }
	public void setDefaultAiTokenBudget(long defaultAiTokenBudget) { this.defaultAiTokenBudget = defaultAiTokenBudget; }
	public boolean isAgentModeEnabled() { return agentModeEnabled; }
	public void setAgentModeEnabled(boolean agentModeEnabled) { this.agentModeEnabled = agentModeEnabled; }
	public boolean isCustomerServiceEnabled() { return customerServiceEnabled; }
	public void setCustomerServiceEnabled(boolean customerServiceEnabled) { this.customerServiceEnabled = customerServiceEnabled; }
	public int getSortOrder() { return sortOrder; }
	public void setSortOrder(int sortOrder) { this.sortOrder = sortOrder; }
	public boolean isBuiltIn() { return builtIn; }
	public void setBuiltIn(boolean builtIn) { this.builtIn = builtIn; }
	public boolean isActive() { return active; }
	public void setActive(boolean active) { this.active = active; }
	public long getTenantCount() { return tenantCount; }
	public void setTenantCount(long tenantCount) { this.tenantCount = tenantCount; }
	public Instant getCreatedAt() { return createdAt; }
	public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
	public Instant getUpdatedAt() { return updatedAt; }
	public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
}
