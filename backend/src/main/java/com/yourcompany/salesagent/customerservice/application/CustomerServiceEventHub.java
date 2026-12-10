package com.yourcompany.salesagent.customerservice.application;

import java.io.IOException;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * 单机智能客服 SSE 实时事件中心（按 userId 维度跨团队广播 Telegram / 飞书新消息事件），
 * 替代前端高频 15 秒全量轮询，单用户连接数上限保护并定时发送心跳防止反向代理断开。
 */
@Component
public class CustomerServiceEventHub {

	private static final Logger LOGGER = LoggerFactory.getLogger(CustomerServiceEventHub.class);
	private static final long EMITTER_TIMEOUT_MS = 30L * 60L * 1000L;
	private static final int MAX_EMITTERS_PER_USER = 8;

	private final ConcurrentHashMap<UUID, CopyOnWriteArrayList<SseEmitter>> emittersByUser = new ConcurrentHashMap<>();

	public SseEmitter subscribe(UUID userId) {
		var emitter = new SseEmitter(EMITTER_TIMEOUT_MS);
		var list = emittersByUser.computeIfAbsent(userId, key -> new CopyOnWriteArrayList<>());
		list.add(emitter);
		while (list.size() > MAX_EMITTERS_PER_USER) {
			var oldest = list.remove(0);
			safeComplete(oldest);
		}
		Runnable cleanup = () -> removeEmitter(userId, emitter);
		emitter.onCompletion(cleanup);
		emitter.onTimeout(cleanup);
		emitter.onError(error -> cleanup.run());

		try {
			emitter.send(SseEmitter.event()
					.name("connected")
					.data(Map.of("status", "ok", "timestamp", Instant.now().toString())));
		}
		catch (IOException | IllegalStateException exception) {
			cleanup.run();
		}
		return emitter;
	}

	public void publish(UUID userId, String channel, UUID conversationId, String eventType) {
		if (userId == null) {
			return;
		}
		var list = emittersByUser.get(userId);
		if (list == null || list.isEmpty()) {
			return;
		}
		var payload = Map.of(
				"channel", channel,
				"conversationId", conversationId != null ? conversationId.toString() : "",
				"eventType", eventType,
				"timestamp", Instant.now().toString());
		for (var emitter : list) {
			try {
				emitter.send(SseEmitter.event().name("message").data(payload));
			}
			catch (IOException | IllegalStateException exception) {
				removeEmitter(userId, emitter);
			}
		}
	}

	@Scheduled(fixedDelayString = "${app.customer-service.sse-heartbeat-ms:25000}", initialDelay = 25000)
	public void sendHeartbeats() {
		if (emittersByUser.isEmpty()) {
			return;
		}
		var payload = Map.of("timestamp", Instant.now().toString());
		for (var entry : emittersByUser.entrySet()) {
			var userId = entry.getKey();
			for (var emitter : entry.getValue()) {
				try {
					emitter.send(SseEmitter.event().name("ping").data(payload));
				}
				catch (IOException | IllegalStateException exception) {
					removeEmitter(userId, emitter);
				}
			}
		}
	}

	public int activeConnectionCount(UUID userId) {
		var list = emittersByUser.get(userId);
		return list == null ? 0 : list.size();
	}

	private void removeEmitter(UUID userId, SseEmitter emitter) {
		emittersByUser.computeIfPresent(userId, (key, list) -> {
			list.remove(emitter);
			return list.isEmpty() ? null : list;
		});
	}

	private static void safeComplete(SseEmitter emitter) {
		try {
			emitter.complete();
		}
		catch (RuntimeException exception) {
			LOGGER.debug("Ignoring SSE emitter completion error: {}", exception.getMessage());
		}
	}
}
