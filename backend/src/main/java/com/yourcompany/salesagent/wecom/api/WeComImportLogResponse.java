package com.yourcompany.salesagent.wecom.api;

import java.time.Instant;
import java.util.UUID;

import com.yourcompany.salesagent.wecom.infrastructure.WeComImportLogRow;

public record WeComImportLogResponse(
		UUID id,
		String memberName,
		String wecomUserId,
		String importType,
		String filename,
		String status,
		String summary,
		Instant createdAt) {

	public static WeComImportLogResponse from(WeComImportLogRow row) {
		return new WeComImportLogResponse(
				row.id(),
				row.memberName(),
				row.wecomUserId(),
				row.importType(),
				row.filename(),
				row.status(),
				row.summary(),
				row.createdAt());
	}
}
