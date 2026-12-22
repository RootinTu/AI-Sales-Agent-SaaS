package com.yourcompany.salesagent.assistant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.yourcompany.salesagent.assistant.application.AssistantChatService;
import com.yourcompany.salesagent.assistant.application.AssistantConversationCleanupScheduler;
import com.yourcompany.salesagent.assistant.application.LocalDesktopRunStore;
import com.yourcompany.salesagent.assistant.infrastructure.AgentDesktopRunRow;
import com.yourcompany.salesagent.assistant.infrastructure.AssistantConversationMapper;

class AssistantConversationCleanupSchedulerTests {

	@Test
	void reclaimsStaleRunningRunsWithLeaseCutoffInDatabaseAndLocalStore() {
		var now = Instant.parse("2026-12-22T04:00:00Z");
		var runningStaleBefore = now.minus(AssistantChatService.DESKTOP_RUN_LEASE);
		var mapper = mock(AssistantConversationMapper.class);
		when(mapper.deleteExpiredConversations(now)).thenReturn(0);
		when(mapper.deleteExpiredDesktopRuns(now, runningStaleBefore)).thenReturn(2);

		var localStore = new LocalDesktopRunStore();
		var orgId = UUID.randomUUID();
		var memberId = UUID.randomUUID();
		var userId = UUID.randomUUID();
		var convId = UUID.randomUUID();

		// 1. 仍在租约有效期内的 RUNNING 任务：不应被回收
		var activeRunningId = UUID.randomUUID();
		var activeCallId = UUID.randomUUID();
		localStore.putWaiting(
				new AgentDesktopRunRow(
						activeRunningId, orgId, memberId, userId, convId,
						"LOCAL", null, "active", Map.of(), activeCallId, "desktop.list_apps",
						"WAITING_CLIENT", now.minusSeconds(60), now.minusSeconds(60), now.plusSeconds(600)),
				now.minusSeconds(60),
				now.minusSeconds(60).minus(AssistantChatService.DESKTOP_RUN_LEASE));
		assertThat(localStore.claim(orgId, memberId, activeRunningId, activeCallId, now.minusSeconds(30), now.plusSeconds(600)))
				.isTrue();

		// 2. 进程异常残留、租约已过期的 RUNNING 任务：应被回收
		var orphanedRunningId = UUID.randomUUID();
		var orphanedCallId = UUID.randomUUID();
		var oldClaimTime = now.minus(AssistantChatService.DESKTOP_RUN_LEASE).minusSeconds(10);
		localStore.putWaiting(
				new AgentDesktopRunRow(
						orphanedRunningId, orgId, memberId, userId, convId,
						"LOCAL", null, "orphaned", Map.of(), orphanedCallId, "desktop.docx_read",
						"WAITING_CLIENT", oldClaimTime.minusSeconds(60), oldClaimTime.minusSeconds(60), oldClaimTime.plusSeconds(600)),
				oldClaimTime.minusSeconds(60),
				oldClaimTime.minus(Duration.ofMinutes(30)));
		assertThat(localStore.claim(orgId, memberId, orphanedRunningId, orphanedCallId, oldClaimTime, now.minusSeconds(10)))
				.isTrue();

		var scheduler = new AssistantConversationCleanupScheduler(mapper, Clock.fixed(now, ZoneOffset.UTC));
		scheduler.setLocalDesktopRunStore(localStore);
		scheduler.purgeExpiredMcpConversations();

		verify(mapper).deleteExpiredDesktopRuns(now, runningStaleBefore);
		assertThat(localStore.findOwned(orgId, memberId, activeRunningId)).isNotNull();
		assertThat(localStore.findOwned(orgId, memberId, orphanedRunningId)).isNull();
	}
}
