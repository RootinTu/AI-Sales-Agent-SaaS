package com.yourcompany.salesagent.feishu.infrastructure;

import java.util.UUID;

public record FeishuCustomerMatchRow(UUID id, String name, UUID ownerMemberId) {
}
