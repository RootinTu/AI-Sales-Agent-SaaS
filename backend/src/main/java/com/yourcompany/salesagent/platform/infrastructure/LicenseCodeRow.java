package com.yourcompany.salesagent.platform.infrastructure;

import java.time.Instant;
import java.util.UUID;

public class LicenseCodeRow {
	private UUID id;
	private String code;
	private String planCode;
	private int durationDays;
	private int maxMembers;
	private String status;
	private String note;
	private UUID createdByUserId;
	private UUID redeemedOrganizationId;
	private String redeemedOrganizationName;
	private UUID redeemedByUserId;
	private String redeemedByEmail;
	private Instant redeemedAt;
	private Instant expiresAt;
	private Instant createdAt;

	public UUID getId() { return id; }
	public void setId(UUID id) { this.id = id; }
	public String getCode() { return code; }
	public void setCode(String code) { this.code = code; }
	public String getPlanCode() { return planCode; }
	public void setPlanCode(String planCode) { this.planCode = planCode; }
	public int getDurationDays() { return durationDays; }
	public void setDurationDays(int durationDays) { this.durationDays = durationDays; }
	public int getMaxMembers() { return maxMembers; }
	public void setMaxMembers(int maxMembers) { this.maxMembers = maxMembers; }
	public String getStatus() { return status; }
	public void setStatus(String status) { this.status = status; }
	public String getNote() { return note; }
	public void setNote(String note) { this.note = note; }
	public UUID getCreatedByUserId() { return createdByUserId; }
	public void setCreatedByUserId(UUID createdByUserId) { this.createdByUserId = createdByUserId; }
	public UUID getRedeemedOrganizationId() { return redeemedOrganizationId; }
	public void setRedeemedOrganizationId(UUID redeemedOrganizationId) { this.redeemedOrganizationId = redeemedOrganizationId; }
	public String getRedeemedOrganizationName() { return redeemedOrganizationName; }
	public void setRedeemedOrganizationName(String redeemedOrganizationName) { this.redeemedOrganizationName = redeemedOrganizationName; }
	public UUID getRedeemedByUserId() { return redeemedByUserId; }
	public void setRedeemedByUserId(UUID redeemedByUserId) { this.redeemedByUserId = redeemedByUserId; }
	public String getRedeemedByEmail() { return redeemedByEmail; }
	public void setRedeemedByEmail(String redeemedByEmail) { this.redeemedByEmail = redeemedByEmail; }
	public Instant getRedeemedAt() { return redeemedAt; }
	public void setRedeemedAt(Instant redeemedAt) { this.redeemedAt = redeemedAt; }
	public Instant getExpiresAt() { return expiresAt; }
	public void setExpiresAt(Instant expiresAt) { this.expiresAt = expiresAt; }
	public Instant getCreatedAt() { return createdAt; }
	public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
}
