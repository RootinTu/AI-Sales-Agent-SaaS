package com.yourcompany.salesagent.telegram.infrastructure;

import java.util.UUID;

public record TelegramCustomerMatchRow(UUID id, String name, UUID ownerMemberId) {
}
