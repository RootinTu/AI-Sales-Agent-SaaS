package com.yourcompany.salesagent.customerservice.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import org.junit.jupiter.api.Test;

class CustomerServiceEventHubTests {

	@Test
	void subscribesPublishesAndCapsConnectionsPerUser() {
		var hub = new CustomerServiceEventHub();
		var userId = UUID.randomUUID();

		var first = hub.subscribe(userId);
		assertThat(first).isNotNull();
		assertThat(hub.activeConnectionCount(userId)).isEqualTo(1);

		for (int i = 0; i < 10; i++) {
			hub.subscribe(userId);
		}
		assertThat(hub.activeConnectionCount(userId)).isLessThanOrEqualTo(8);

		hub.publish(userId, "TELEGRAM", UUID.randomUUID(), "INBOUND_MESSAGE");
		hub.sendHeartbeats();
	}
}
