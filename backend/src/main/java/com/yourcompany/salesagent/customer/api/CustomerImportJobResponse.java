package com.yourcompany.salesagent.customer.api;

import java.time.Instant;
import java.util.UUID;

public record CustomerImportJobResponse(
		UUID jobId,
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
		String message,
		Instant createdAt,
		Instant confirmedAt,
		Instant completedAt,
		Instant expiresAt) {
}
