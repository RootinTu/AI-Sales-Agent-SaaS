package com.yourcompany.salesagent.customer.infrastructure;

import java.util.UUID;

public record ImportMemberCandidateRow(
		UUID id,
		String displayName,
		String email,
		String role) {
}
