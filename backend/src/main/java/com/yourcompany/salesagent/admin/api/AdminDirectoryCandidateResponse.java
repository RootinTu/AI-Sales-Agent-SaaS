package com.yourcompany.salesagent.admin.api;

import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import org.springframework.util.StringUtils;

import com.yourcompany.salesagent.admin.infrastructure.AdminDirectoryUserRow;

public record AdminDirectoryCandidateResponse(
		UUID userId,
		String displayName,
		String email,
		List<String> organizationNames) {

	public static AdminDirectoryCandidateResponse from(AdminDirectoryUserRow row) {
		var orgs = StringUtils.hasText(row.organizationNamesCsv())
				? Arrays.stream(row.organizationNamesCsv().split("、"))
						.map(String::strip)
						.filter(StringUtils::hasText)
						.toList()
				: List.<String>of();
		return new AdminDirectoryCandidateResponse(row.userId(), row.displayName(), row.email(), orgs);
	}
}
