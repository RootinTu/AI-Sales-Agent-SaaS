package com.yourcompany.salesagent.customer.api;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record CustomerImportPreviewResponse(
		UUID jobId,
		String filename,
		String fileSha256,
		String status,
		int totalRows,
		int validRows,
		int exactDuplicateRows,
		int suspectedDuplicateRows,
		int errorRows,
		int previewLimit,
		Instant expiresAt,
		List<PreviewRow> rows) {

	public record PreviewRow(
			int lineNumber,
			String status,
			String duplicateKind,
			String customerName,
			String industry,
			String stage,
			String ownerName,
			String primaryContactName,
			String primaryContactEmail,
			String primaryContactPhone,
			String errorField,
			String errorReason,
			List<MatchedCustomerSummary> matchedCustomers,
			List<FieldDiff> fieldDiffs) {
	}

	public record MatchedCustomerSummary(
			UUID id,
			String name,
			String stage,
			String ownerName,
			String primaryContactEmail,
			String primaryContactPhone,
			String matchReason,
			Long expectedVersion) {
	}

	public record FieldDiff(
			String field,
			String label,
			String beforeValue,
			String afterValue) {
	}
}
