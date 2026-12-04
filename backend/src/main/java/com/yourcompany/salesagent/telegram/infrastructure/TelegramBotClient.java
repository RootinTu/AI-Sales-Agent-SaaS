package com.yourcompany.salesagent.telegram.infrastructure;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import com.yourcompany.salesagent.telegram.application.TelegramWorkflowException;
import com.yourcompany.salesagent.telegram.config.TelegramProperties;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Telegram Bot API HTTP 客户端。
 * 所有错误信息均避免输出 Bot Token，防止凭据泄露到日志或前端提示中。
 */
@Component
public class TelegramBotClient {

	private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);
	private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(15);

	private final ObjectMapper objectMapper;
	private final HttpClient httpClient;

	public TelegramBotClient(ObjectMapper objectMapper) {
		this.objectMapper = objectMapper;
		this.httpClient = HttpClient.newBuilder()
				.version(HttpClient.Version.HTTP_1_1)
				.connectTimeout(CONNECT_TIMEOUT)
				.build();
	}

	public BotProfile getMe(String apiBaseUrl, String botToken) {
		var result = post(apiBaseUrl, botToken, "getMe", Map.of());
		var id = result.path("id").asString("");
		var username = result.path("username").asString("");
		var firstName = result.path("first_name").asString("");
		var lastName = result.path("last_name").asString("");
		var displayName = (firstName + (StringUtils.hasText(lastName) ? " " + lastName : "")).strip();
		if (!StringUtils.hasText(displayName)) {
			displayName = StringUtils.hasText(username) ? "@" + username : "Telegram Bot";
		}
		return new BotProfile(id, StringUtils.hasText(username) ? username : null, displayName);
	}

	public void setWebhook(String apiBaseUrl, String botToken, String webhookUrl, String secretToken) {
		var payload = new LinkedHashMap<String, Object>();
		payload.put("url", webhookUrl);
		payload.put("secret_token", secretToken);
		payload.put("allowed_updates", List.of("message"));
		post(apiBaseUrl, botToken, "setWebhook", payload);
	}

	public void deleteWebhook(String apiBaseUrl, String botToken) {
		post(apiBaseUrl, botToken, "deleteWebhook", Map.of("drop_pending_updates", false));
	}

	public List<JsonNode> getUpdates(String apiBaseUrl, String botToken, long offset) {
		var payload = new LinkedHashMap<String, Object>();
		if (offset > 0) {
			payload.put("offset", offset);
		}
		payload.put("limit", 50);
		payload.put("timeout", 0);
		payload.put("allowed_updates", List.of("message"));
		var result = post(apiBaseUrl, botToken, "getUpdates", payload);
		var updates = new ArrayList<JsonNode>();
		if (result != null && result.isArray()) {
			result.forEach(updates::add);
		}
		return updates;
	}

	public Long sendMessage(String apiBaseUrl, String botToken, String chatId, String text) {
		return sendMessage(apiBaseUrl, botToken, chatId, text, null);
	}

	public Long sendMessage(
			String apiBaseUrl, String botToken, String chatId, String text, Long replyToTelegramMessageId) {
		var payload = new LinkedHashMap<String, Object>();
		payload.put("chat_id", chatId);
		payload.put("text", text);
		if (replyToTelegramMessageId != null) {
			var replyParams = new LinkedHashMap<String, Object>();
			replyParams.put("message_id", replyToTelegramMessageId);
			replyParams.put("allow_sending_without_reply", true);
			payload.put("reply_parameters", replyParams);
		}
		var result = post(apiBaseUrl, botToken, "sendMessage", payload);
		var messageId = result.path("message_id");
		return messageId.isNumber() ? messageId.longValue() : null;
	}

	private JsonNode post(String apiBaseUrl, String botToken, String method, Map<String, Object> body) {
		if (!StringUtils.hasText(botToken)) {
			throw new TelegramWorkflowException("尚未配置 Telegram Bot Token");
		}
		var base = normalizeBaseUrl(apiBaseUrl);
		var uri = URI.create(base + "/bot" + botToken.strip() + "/" + method);
		try {
			var json = objectMapper.writeValueAsString(body);
			var request = HttpRequest.newBuilder(uri)
					.timeout(REQUEST_TIMEOUT)
					.header("Content-Type", "application/json; charset=UTF-8")
					.header("Accept", "application/json")
					.POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8))
					.build();
			var response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
			return parseTelegramResponse(method, response.statusCode(), response.body());
		}
		catch (TelegramWorkflowException exception) {
			throw exception;
		}
		catch (InterruptedException exception) {
			Thread.currentThread().interrupt();
			throw new TelegramWorkflowException("请求 Telegram API（" + method + "）被中断");
		}
		catch (IOException exception) {
			throw new TelegramWorkflowException("无法连接 Telegram API（" + method + "），请检查服务器网络或配置反代地址");
		}
		catch (IllegalArgumentException exception) {
			throw new TelegramWorkflowException("Telegram API 地址格式无效，请检查自定义网关 URL");
		}
	}

	private JsonNode parseTelegramResponse(String method, int statusCode, String responseBody) {
		JsonNode root;
		try {
			root = StringUtils.hasText(responseBody) ? objectMapper.readTree(responseBody) : objectMapper.createObjectNode();
		}
		catch (Exception exception) {
			throw new TelegramWorkflowException("Telegram API（" + method + "）返回了无法解析的响应，HTTP " + statusCode);
		}
		if (root.path("ok").asBoolean(false)) {
			return root.path("result");
		}
		var errorCode = root.path("error_code").asInt(statusCode);
		var description = root.path("description").asString("");
		if (errorCode == 401) {
			throw new TelegramWorkflowException("Telegram Bot Token 无效或已被撤销，请检查 @BotFather 下发的 Token");
		}
		if (errorCode == 409 && description.toLowerCase().contains("webhook")) {
			throw new TelegramWorkflowException("当前 Bot 已绑定 Webhook，无法同时使用轮询拉取；请先解绑 Webhook 或等待 Webhook 自动推送");
		}
		if (errorCode == 403 && description.toLowerCase().contains("blocked")) {
			throw new TelegramWorkflowException("对方已屏蔽或停用该 Bot，无法发送消息");
		}
		if (StringUtils.hasText(description)) {
			throw new TelegramWorkflowException("Telegram API 调用失败（" + errorCode + "）：" + description);
		}
		throw new TelegramWorkflowException("Telegram API（" + method + "）调用失败，HTTP " + statusCode);
	}

	public static String normalizeBaseUrl(String apiBaseUrl) {
		var raw = StringUtils.hasText(apiBaseUrl) ? apiBaseUrl.strip() : TelegramProperties.DEFAULT_API_BASE_URL;
		while (raw.endsWith("/")) {
			raw = raw.substring(0, raw.length() - 1);
		}
		return raw;
	}

	public record BotProfile(String botId, String username, String displayName) {
	}
}
