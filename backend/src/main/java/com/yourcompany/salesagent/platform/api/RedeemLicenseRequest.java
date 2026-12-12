package com.yourcompany.salesagent.platform.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record RedeemLicenseRequest(
		@NotBlank(message = "请输入套餐激活码")
		@Size(max = 64, message = "激活码长度不能超过 64 位")
		String code) {
}
