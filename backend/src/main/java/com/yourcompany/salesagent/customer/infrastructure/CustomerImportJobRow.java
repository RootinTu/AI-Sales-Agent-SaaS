package com.yourcompany.salesagent.customer.infrastructure;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

public record CustomerImportJobRow(
		UUID id,
		UUID organizationId,
		UUID createdByMemberId,
		String filename,
		String fileSha256,
		String status,
		int totalRows,
		int validRows,
		int exactDuplicateRows,
		int suspectedDuplicateRows,
		int errorRows,
		int importedCount,
		int updatedCount,
		int skippedCount,
		int failedCount,
		Map<String, Object> previewPayload,
		Map<String, Object> resultSummary,
		String confirmIdempotencyKey,
		String confirmRequestHash,
		Instant leaseExpiresAt,
		Instant createdAt,
		Instant confirmedAt,
		Instant completedAt,
		Instant expiresAt,
		long version) {
}
