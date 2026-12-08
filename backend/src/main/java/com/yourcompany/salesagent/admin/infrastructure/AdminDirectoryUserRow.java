package com.yourcompany.salesagent.admin.infrastructure;

import java.util.UUID;

public record AdminDirectoryUserRow(
		UUID userId,
		String displayName,
		String email,
		String organizationNamesCsv) {
}
