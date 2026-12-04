package com.yourcompany.salesagent.admin.api;

import jakarta.validation.constraints.Size;

public record AdminMemberWeComBindingRequest(
		@Size(max = 128, message = "企微 UserID 不能超过 128 个字符")
		String wecomUserId) {
}
