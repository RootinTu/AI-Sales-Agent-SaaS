package com.yourcompany.salesagent.customer.infrastructure;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.apache.ibatis.annotations.Param;

public interface CustomerImportMapper {

	List<ImportMemberCandidateRow> selectActiveMembers(@Param("organizationId") UUID organizationId);

	List<ExistingCustomerDuplicateRow> selectExistingCustomersForDuplicateCheck(@Param("organizationId") UUID organizationId);

	Integer lockOrganizationForImport(@Param("organizationId") UUID organizationId);

	int insertJob(
			@Param("id") UUID id,
			@Param("organizationId") UUID organizationId,
			@Param("createdByMemberId") UUID createdByMemberId,
			@Param("filename") String filename,
			@Param("fileSha256") String fileSha256,
			@Param("totalRows") int totalRows,
			@Param("validRows") int validRows,
			@Param("exactDuplicateRows") int exactDuplicateRows,
			@Param("suspectedDuplicateRows") int suspectedDuplicateRows,
			@Param("errorRows") int errorRows,
			@Param("previewPayload") Map<String, Object> previewPayload,
			@Param("createdAt") Instant createdAt,
			@Param("expiresAt") Instant expiresAt);

	CustomerImportJobRow selectJob(
			@Param("organizationId") UUID organizationId,
			@Param("id") UUID id);

	CustomerImportJobRow selectJobByConfirmKey(
			@Param("organizationId") UUID organizationId,
			@Param("confirmIdempotencyKey") String confirmIdempotencyKey);

	int claimJobForConfirm(
			@Param("organizationId") UUID organizationId,
			@Param("id") UUID id,
			@Param("confirmIdempotencyKey") String confirmIdempotencyKey,
			@Param("confirmRequestHash") String confirmRequestHash,
			@Param("now") Instant now,
			@Param("leaseExpiresAt") Instant leaseExpiresAt);

	int refreshJobLease(
			@Param("organizationId") UUID organizationId,
			@Param("id") UUID id,
			@Param("leaseExpiresAt") Instant leaseExpiresAt);

	int finishJob(
			@Param("organizationId") UUID organizationId,
			@Param("id") UUID id,
			@Param("status") String status,
			@Param("importedCount") int importedCount,
			@Param("updatedCount") int updatedCount,
			@Param("skippedCount") int skippedCount,
			@Param("failedCount") int failedCount,
			@Param("resultSummary") Map<String, Object> resultSummary,
			@Param("completedAt") Instant completedAt);

	int reclaimExpiredProcessingJobs(@Param("now") Instant now);

	int deleteExpiredJobs(@Param("now") Instant now);
}
