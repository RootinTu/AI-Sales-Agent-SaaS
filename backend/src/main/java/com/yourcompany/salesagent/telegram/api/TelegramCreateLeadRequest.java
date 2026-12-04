package com.yourcompany.salesagent.telegram.api;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record TelegramCreateLeadRequest(
		@NotBlank(message = "公司或买家名称不能为空") @Size(max = 255) String company,
		@Size(max = 120) String industry,
		@NotBlank(message = "联系人姓名不能为空") @Size(max = 220) String contactName,
		@Email(message = "邮箱格式无效") @Size(max = 320) String contactEmail,
		@Size(max = 50) String contactPhone,
		@Size(max = 120) String contactTitle,
		@Size(max = 500) String nextAction) {
}
