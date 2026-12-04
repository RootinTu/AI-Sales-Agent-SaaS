package com.yourcompany.salesagent.wecom.application;

import java.util.UUID;

import tools.jackson.databind.JsonNode;

public interface WeComMessageHandler {

	void handleCallback(UUID organizationId, String reqId, JsonNode body, WeComReplySender replySender);
}
