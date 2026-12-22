package com.yourcompany.salesagent.customer.api;

import java.util.List;
import java.util.UUID;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record CustomerImportConfirmRequest(
		@NotNull(message = "缺少导入预览任务 ID") UUID jobId,
		@Size(max = 128) String idempotencyKey,
		List<Integer> importSuspectedRowNumbers,
		boolean updateExisting,
		List<Integer> updateRowNumbers) {
}
