package com.yourcompany.salesagent.wecom.infrastructure;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.time.Clock;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import jakarta.annotation.PreDestroy;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import com.yourcompany.salesagent.shared.security.SecretCipher;
import com.yourcompany.salesagent.shared.security.SecretEncryptionException;
import com.yourcompany.salesagent.wecom.application.WeComMessageHandler;
import com.yourcompany.salesagent.wecom.application.WeComReplySender;
import com.yourcompany.salesagent.wecom.config.WeComProperties;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 企业微信智能机器人 WebSocket 长连接管理器。
 * 按组织维护单条有效连接，支持 aibot_subscribe 鉴权、30s 心跳、指数退避重连及配置热更新。
 */
@Component
public class WeComBotConnectionManager {

	private static final Logger log = LoggerFactory.getLogger(WeComBotConnectionManager.class);

	private final WeComProperties properties;
	private final WeComBotMapper mapper;
	private final SecretCipher secretCipher;
	private final ObjectMapper objectMapper;
	private final WeComMessageHandler messageHandler;
	private final Clock clock;
	private final HttpClient httpClient;
	private final ScheduledExecutorService scheduler;
	private final ExecutorService messageExecutor;
	private final ConcurrentHashMap<UUID, BotSession> sessions = new ConcurrentHashMap<>();
	private final AtomicBoolean shuttingDown = new AtomicBoolean(false);

	public WeComBotConnectionManager(
			WeComProperties properties,
			WeComBotMapper mapper,
			SecretCipher secretCipher,
			ObjectMapper objectMapper,
			WeComMessageHandler messageHandler,
			Clock clock) {
		this.properties = properties;
		this.mapper = mapper;
		this.secretCipher = secretCipher;
		this.objectMapper = objectMapper;
		this.messageHandler = messageHandler;
		this.clock = clock;
		this.httpClient = HttpClient.newBuilder()
				.connectTimeout(Duration.ofSeconds(15))
				.build();
		this.scheduler = Executors.newScheduledThreadPool(2, runnable -> {
			var thread = new Thread(runnable, "wecom-bot-scheduler");
			thread.setDaemon(true);
			return thread;
		});
		this.messageExecutor = Executors.newFixedThreadPool(4, runnable -> {
			var thread = new Thread(runnable, "wecom-bot-worker");
			thread.setDaemon(true);
			return thread;
		});
	}

	@EventListener(ApplicationReadyEvent.class)
	public void startEnabledBots() {
		if (!properties.enabled() || shuttingDown.get()) {
			return;
		}
		try {
			var configs = mapper.selectEnabledConfigs();
			for (var config : configs) {
				sync(config);
			}
		}
		catch (RuntimeException exception) {
			log.warn("启动加载企业微信智能机器人配置失败: {}", exception.getMessage());
		}
	}

	public void sync(WeComBotConfigRow config) {
		if (config == null) {
			return;
		}
		if (!properties.enabled() || !config.isEnabled()) {
			disconnect(config.getOrganizationId());
			return;
		}
		final String secret;
		try {
			secret = secretCipher.decrypt(config.getOrganizationId(), config.getEncryptedSecret());
		}
		catch (SecretEncryptionException exception) {
			disconnect(config.getOrganizationId());
			persistConnectionState(config.getOrganizationId(), null, "无法解密机器人 Secret，请检查 APP_ENCRYPTION_KEY");
			return;
		}
		var wsUrl = StringUtils.hasText(config.getWsUrl()) ? config.getWsUrl().strip() : properties.resolvedDefaultWsUrl();
		var newSession = new BotSession(config.getOrganizationId(), config.getBotId().strip(), secret, wsUrl);
		var previous = sessions.put(config.getOrganizationId(), newSession);
		if (previous != null) {
			previous.stop();
		}
		newSession.start();
	}

	public void disconnect(UUID organizationId) {
		var existing = sessions.remove(organizationId);
		if (existing != null) {
			existing.stop();
		}
	}

	public String connectionStatus(UUID organizationId, boolean enabled) {
		if (!enabled || !properties.enabled()) {
			return "DISABLED";
		}
		var session = sessions.get(organizationId);
		if (session == null) {
			return "DISCONNECTED";
		}
		return session.status();
	}

	@PreDestroy
	public void shutdown() {
		shuttingDown.set(true);
		sessions.values().forEach(BotSession::stop);
		sessions.clear();
		scheduler.shutdownNow();
		messageExecutor.shutdownNow();
	}

	private void persistConnectionState(UUID organizationId, java.time.Instant connectedAt, String error) {
		try {
			var truncated = error != null && error.length() > 480 ? error.substring(0, 480) : error;
			mapper.updateConnectionState(organizationId, connectedAt, truncated, clock.instant());
		}
		catch (RuntimeException ignored) {
			// 避免连接状态写库异常影响长连接线程本身
		}
	}

	private final class BotSession implements WebSocket.Listener, WeComReplySender {
		private final UUID organizationId;
		private final String botId;
		private final String secret;
		private final String wsUrl;
		private final AtomicBoolean stopped = new AtomicBoolean(false);
		private final AtomicReference<String> state = new AtomicReference<>("CONNECTING");
		private final Object sendLock = new Object();
		private final StringBuilder textBuffer = new StringBuilder();
		private volatile WebSocket webSocket;
		private volatile String subscribeReqId;
		private volatile ScheduledFuture<?> heartbeatTask;
		private volatile ScheduledFuture<?> reconnectTask;
		private volatile long reconnectDelayMs;

		private BotSession(UUID organizationId, String botId, String secret, String wsUrl) {
			this.organizationId = organizationId;
			this.botId = botId;
			this.secret = secret;
			this.wsUrl = wsUrl;
			this.reconnectDelayMs = properties.resolvedReconnectBaseDelayMs();
		}

		void start() {
			connectNow();
		}

		void stop() {
			stopped.set(true);
			state.set("DISCONNECTED");
			cancelTasks();
			closeSocketSilently();
		}

		String status() {
			return state.get();
		}

		private void connectNow() {
			if (stopped.get() || shuttingDown.get()) {
				return;
			}
			state.set("CONNECTING");
			cancelHeartbeat();
			closeSocketSilently();
			try {
				var uri = URI.create(wsUrl);
				httpClient.newWebSocketBuilder()
						.connectTimeout(Duration.ofSeconds(15))
						.buildAsync(uri, this)
						.whenComplete((ws, error) -> {
							if (stopped.get() || shuttingDown.get()) {
								if (ws != null) {
									ws.sendClose(WebSocket.NORMAL_CLOSURE, "shutdown");
								}
								return;
							}
							if (error != null) {
								var reason = rootMessage(error);
								log.warn("企业微信长连接建立失败 org={} botId={}: {}", organizationId, botId, reason);
								state.set("ERROR");
								persistConnectionState(organizationId, null, "长连接建立失败：" + reason);
								scheduleReconnect();
								return;
							}
							this.webSocket = ws;
							sendSubscribeFrame();
						});
			}
			catch (RuntimeException exception) {
				state.set("ERROR");
				persistConnectionState(organizationId, null, "长连接地址无效：" + exception.getMessage());
			}
		}

		private void sendSubscribeFrame() {
			var reqId = "sub_" + UUID.randomUUID();
			this.subscribeReqId = reqId;
			var frame = new LinkedHashMap<String, Object>();
			frame.put("cmd", "aibot_subscribe");
			frame.put("headers", Map.of("req_id", reqId));
			frame.put("body", Map.of("bot_id", botId, "secret", secret));
			sendJson(frame);
		}

		private void sendPingFrame() {
			if (stopped.get() || !"CONNECTED".equals(state.get())) {
				return;
			}
			var frame = new LinkedHashMap<String, Object>();
			frame.put("cmd", "ping");
			frame.put("headers", Map.of("req_id", "ping_" + UUID.randomUUID()));
			sendJson(frame);
		}

		@Override
		public void replyStream(String reqId, String chatId, String streamId, String content, boolean finish) {
			if (stopped.get()) {
				return;
			}
			var body = new LinkedHashMap<String, Object>();
			if (StringUtils.hasText(chatId)) {
				body.put("chatid", chatId);
			}
			body.put("msgtype", "stream");
			var stream = new LinkedHashMap<String, Object>();
			stream.put("id", streamId);
			stream.put("content", content == null ? "" : content);
			stream.put("finish", finish);
			body.put("stream", stream);

			var frame = new LinkedHashMap<String, Object>();
			frame.put("cmd", "aibot_respond_msg");
			frame.put("headers", Map.of("req_id", reqId));
			frame.put("body", body);
			sendJson(frame);
		}

		private void sendJson(Map<String, Object> frame) {
			var ws = this.webSocket;
			if (ws == null || ws.isOutputClosed()) {
				return;
			}
			final String json;
			try {
				json = objectMapper.writeValueAsString(frame);
			}
			catch (RuntimeException exception) {
				log.warn("序列化企微长连接消息失败: {}", exception.getMessage());
				return;
			}
			synchronized (sendLock) {
				if (ws.isOutputClosed()) {
					return;
				}
				try {
					ws.sendText(json, true).join();
				}
				catch (RuntimeException exception) {
					log.warn("发送企微长连接帧失败 org={}: {}", organizationId, rootMessage(exception));
				}
			}
		}

		@Override
		public void onOpen(WebSocket webSocket) {
			webSocket.request(1);
		}

		@Override
		public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
			synchronized (textBuffer) {
				textBuffer.append(data);
				if (last) {
					var message = textBuffer.toString();
					textBuffer.setLength(0);
					handleIncomingText(message);
				}
			}
			webSocket.request(1);
			return CompletableFuture.completedFuture(null);
		}

		@Override
		public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
			if (!stopped.get() && !shuttingDown.get()) {
				log.info("企业微信长连接已断开 org={} code={} reason={}", organizationId, statusCode, reason);
				state.set("DISCONNECTED");
				cancelHeartbeat();
				persistConnectionState(organizationId, null,
						StringUtils.hasText(reason) ? "长连接断开：" + reason : "长连接已断开（" + statusCode + "）");
				scheduleReconnect();
			}
			return CompletableFuture.completedFuture(null);
		}

		@Override
		public void onError(WebSocket webSocket, Throwable error) {
			if (!stopped.get() && !shuttingDown.get()) {
				var message = rootMessage(error);
				log.warn("企业微信长连接异常 org={}: {}", organizationId, message);
				state.set("ERROR");
				cancelHeartbeat();
				persistConnectionState(organizationId, null, "长连接异常：" + message);
				scheduleReconnect();
			}
		}

		private void handleIncomingText(String payload) {
			if (stopped.get() || !StringUtils.hasText(payload)) {
				return;
			}
			final JsonNode root;
			try {
				root = objectMapper.readTree(payload);
			}
			catch (RuntimeException exception) {
				log.warn("解析企微长连接 JSON 失败: {}", exception.getMessage());
				return;
			}
			var cmd = root.path("cmd").asText("");
			var reqId = root.path("headers").path("req_id").asText("");

			if (StringUtils.hasText(subscribeReqId) && subscribeReqId.equals(reqId) && !root.path("errcode").isMissingNode()) {
				int errcode = root.path("errcode").asInt(-1);
				if (errcode == 0) {
					state.set("CONNECTED");
					reconnectDelayMs = properties.resolvedReconnectBaseDelayMs();
					persistConnectionState(organizationId, clock.instant(), null);
					startHeartbeat();
					log.info("企业微信智能机器人长连接认证成功 org={} botId={}", organizationId, botId);
				}
				else {
					var errmsg = root.path("errmsg").asText("鉴权失败");
					state.set("ERROR");
					persistConnectionState(organizationId, null, "机器人认证失败（" + errcode + "）：" + errmsg);
					log.warn("企业微信机器人认证失败 org={} errcode={} errmsg={}", organizationId, errcode, errmsg);
					closeSocketSilently();
					scheduleReconnect();
				}
				return;
			}

			if ("aibot_msg_callback".equals(cmd)) {
				var body = root.path("body");
				messageExecutor.submit(() -> {
					try {
						messageHandler.handleCallback(organizationId, reqId, body, this);
					}
					catch (RuntimeException exception) {
						log.error("处理企微消息回调失败 org={} reqId={}", organizationId, reqId, exception);
					}
				});
			}
		}

		private void startHeartbeat() {
			cancelHeartbeat();
			var interval = properties.resolvedHeartbeatIntervalMs();
			heartbeatTask = scheduler.scheduleAtFixedRate(this::sendPingFrame, interval, interval, TimeUnit.MILLISECONDS);
		}

		private void scheduleReconnect() {
			if (stopped.get() || shuttingDown.get()) {
				return;
			}
			cancelReconnect();
			var delay = reconnectDelayMs;
			reconnectDelayMs = Math.min(properties.resolvedMaxReconnectDelayMs(), Math.max(delay * 2, properties.resolvedReconnectBaseDelayMs()));
			reconnectTask = scheduler.schedule(this::connectNow, delay, TimeUnit.MILLISECONDS);
		}

		private void cancelHeartbeat() {
			var task = heartbeatTask;
			if (task != null) {
				task.cancel(false);
				heartbeatTask = null;
			}
		}

		private void cancelReconnect() {
			var task = reconnectTask;
			if (task != null) {
				task.cancel(false);
				reconnectTask = null;
			}
		}

		private void cancelTasks() {
			cancelHeartbeat();
			cancelReconnect();
		}

		private void closeSocketSilently() {
			var ws = this.webSocket;
			this.webSocket = null;
			if (ws != null) {
				try {
					ws.abort();
				}
				catch (RuntimeException ignored) {
				}
			}
		}

		private static String rootMessage(Throwable error) {
			Throwable current = error;
			while (current.getCause() != null && current.getCause() != current) {
				current = current.getCause();
			}
			return StringUtils.hasText(current.getMessage()) ? current.getMessage() : current.getClass().getSimpleName();
		}
	}
}
