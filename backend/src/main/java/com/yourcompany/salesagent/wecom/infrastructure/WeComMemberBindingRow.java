package com.yourcompany.salesagent.wecom.infrastructure;

import java.util.UUID;

public record WeComMemberBindingRow(
		UUID organizationId,
		String organizationName,
		UUID memberId,
		UUID userId,
		String email,
		String displayName,
		String role,
		String status,
		String wecomUserId) {
}
