package com.yourcompany.salesagent.wecom.infrastructure;

import java.time.Instant;
import java.util.UUID;

public record WeComImportLogRow(
		UUID id,
		UUID organizationId,
		UUID memberId,
		String memberName,
		String wecomUserId,
		String wecomMsgId,
		String importType,
		String filename,
		String status,
		String summary,
		Instant createdAt) {
}
