package com.yourcompany.salesagent.feishu.infrastructure;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import com.yourcompany.salesagent.feishu.application.FeishuWorkflowException;
import com.yourcompany.salesagent.feishu.config.FeishuProperties;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 飞书 / Lark 开放平台 HTTP 客户端（支持国内 open.feishu.cn 与海外 open.larksuite.com）。
 * 所有错误消息均避免泄露 App Secret 与 tenant_access_token。
 */
@Component
public class FeishuBotClient {

	private static final Logger log = LoggerFactory.getLogger(FeishuBotClient.class);
	private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(8);
	private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(15);
	private static final Duration METADATA_TIMEOUT = Duration.ofSeconds(3);

	private final ObjectMapper objectMapper;
	private final HttpClient httpClient;
	private final ConcurrentHashMap<String, CachedToken> tokenCache = new ConcurrentHashMap<>();
	private final ConcurrentHashMap<String, CachedMembers> chatMembersCache = new ConcurrentHashMap<>();

	public FeishuBotClient(ObjectMapper objectMapper) {
		this.objectMapper = objectMapper;
		this.httpClient = HttpClient.newBuilder()
				.version(HttpClient.Version.HTTP_1_1)
				.connectTimeout(CONNECT_TIMEOUT)
				.build();
	}

	public void invalidateToken(String apiBaseUrl, String appId) {
		if (StringUtils.hasText(appId)) {
			tokenCache.remove(normalizeBaseUrl(apiBaseUrl) + "|" + appId.strip());
		}
	}

	public BotInfo getBotInfo(String apiBaseUrl, String appId, String appSecret) {
		var token = fetchTenantAccessToken(apiBaseUrl, appId, appSecret, true);
		var root = sendGet(apiBaseUrl, "/open-apis/bot/v3/info", token, REQUEST_TIMEOUT);
		var bot = root.path("bot");
		var openId = trimToNull(bot.path("open_id").asString(null));
		var appName = trimToNull(bot.path("app_name").asString(null));
		if (openId == null && appName == null) {
			throw new FeishuWorkflowException("已获取 Token，但未能读取机器人信息，请确认已在飞书应用后台开启「机器人」能力");
		}
		return new BotInfo(openId, appName != null ? appName : "飞书机器人");
	}

	public String getChatNameBestEffort(String apiBaseUrl, String appId, String appSecret, String chatId) {
		if (!StringUtils.hasText(chatId)) {
			return null;
		}
		try {
			var token = fetchTenantAccessToken(apiBaseUrl, appId, appSecret, false);
			var encoded = URLEncoder.encode(chatId.strip(), StandardCharsets.UTF_8);
			var root = sendGet(apiBaseUrl, "/open-apis/im/v1/chats/" + encoded, token, METADATA_TIMEOUT);
			return trimToNull(root.path("data").path("name").asString(null));
		}
		catch (Exception exception) {
			log.debug("飞书获取群名称跳过 chatId={}: {}", chatId, exception.getMessage());
			return null;
		}
	}

	public String getChatMemberNameBestEffort(
			String apiBaseUrl, String appId, String appSecret, String chatId, String openId) {
		if (!StringUtils.hasText(chatId) || !StringUtils.hasText(openId)) {
			return null;
		}
		var base = normalizeBaseUrl(apiBaseUrl);
		var cacheKey = base + "|" + appId.strip() + "|" + chatId.strip();
		var now = Instant.now();
		var cached = chatMembersCache.get(cacheKey);
		if (cached != null && cached.expiresAt().isAfter(now)) {
			var found = cached.namesByOpenId().get(openId.strip());
			if (found != null) {
				return found;
			}
		}
		try {
			var token = fetchTenantAccessToken(apiBaseUrl, appId, appSecret, false);
			var encodedChatId = URLEncoder.encode(chatId.strip(), StandardCharsets.UTF_8);
			var names = new LinkedHashMap<String, String>();
			String pageToken = null;
			for (int page = 0; page < 3; page++) {
				var query = "?member_id_type=open_id&page_size=100"
						+ (StringUtils.hasText(pageToken)
								? "&page_token=" + URLEncoder.encode(pageToken, StandardCharsets.UTF_8)
								: "");
				var root = sendGet(
						apiBaseUrl,
						"/open-apis/im/v1/chats/" + encodedChatId + "/members" + query,
						token,
						METADATA_TIMEOUT);
				var data = root.path("data");
				var items = data.path("items");
				if (items.isArray()) {
					for (var item : items) {
						var mid = trimToNull(item.path("member_id").asString(null));
						var name = trimToNull(item.path("name").asString(null));
						if (mid != null && name != null) {
							names.put(mid, name);
						}
					}
				}
				if (names.containsKey(openId.strip()) || !data.path("has_more").asBoolean(false)) {
					break;
				}
				pageToken = trimToNull(data.path("page_token").asString(null));
				if (pageToken == null) {
					break;
				}
			}
			if (!names.isEmpty()) {
				chatMembersCache.put(cacheKey, new CachedMembers(Map.copyOf(names), now.plusSeconds(600)));
			}
			return names.get(openId.strip());
		}
		catch (Exception exception) {
			log.debug("飞书通过群成员列表获取昵称跳过 chatId={} openId={}: {}", chatId, openId, exception.getMessage());
			return null;
		}
	}

	public String getUserNameBestEffort(String apiBaseUrl, String appId, String appSecret, String openId) {
		if (!StringUtils.hasText(openId)) {
			return null;
		}
		try {
			var token = fetchTenantAccessToken(apiBaseUrl, appId, appSecret, false);
			var encoded = URLEncoder.encode(openId.strip(), StandardCharsets.UTF_8);
			var root = sendGet(
					apiBaseUrl,
					"/open-apis/contact/v3/users/" + encoded + "?user_id_type=open_id",
					token,
					METADATA_TIMEOUT);
			var user = root.path("data").path("user");
			var name = trimToNull(user.path("name").asString(null));
			if (name != null) return name;
			var nickname = trimToNull(user.path("nickname").asString(null));
			if (nickname != null) return nickname;
			return trimToNull(user.path("en_name").asString(null));
		}
		catch (Exception exception) {
			log.debug("飞书获取用户姓名跳过 openId={}: {}", openId, exception.getMessage());
			return null;
		}
	}

	public String sendTextMessage(
			String apiBaseUrl,
			String appId,
			String appSecret,
			String chatId,
			String text,
			String replyToFeishuMessageId) {
		var token = fetchTenantAccessToken(apiBaseUrl, appId, appSecret, false);
		var contentJson = toJson(Map.of("text", text));
		var payload = new LinkedHashMap<String, Object>();
		payload.put("msg_type", "text");
		payload.put("content", contentJson);

		String path;
		if (StringUtils.hasText(replyToFeishuMessageId)) {
			var encodedMid = URLEncoder.encode(replyToFeishuMessageId.strip(), StandardCharsets.UTF_8);
			path = "/open-apis/im/v1/messages/" + encodedMid + "/reply";
		}
		else {
			payload.put("receive_id", chatId);
			path = "/open-apis/im/v1/messages?receive_id_type=chat_id";
		}
		var root = sendPost(apiBaseUrl, path, token, payload, REQUEST_TIMEOUT);
		return trimToNull(root.path("data").path("message_id").asString(null));
	}

	private String fetchTenantAccessToken(String apiBaseUrl, String appId, String appSecret, boolean forceRefresh) {
		if (!StringUtils.hasText(appId) || !StringUtils.hasText(appSecret)) {
			throw new FeishuWorkflowException("尚未配置飞书 App ID 或 App Secret");
		}
		var base = normalizeBaseUrl(apiBaseUrl);
		var cacheKey = base + "|" + appId.strip();
		var now = Instant.now();
		if (!forceRefresh) {
			var cached = tokenCache.get(cacheKey);
			if (cached != null && cached.expiresAt().isAfter(now.plusSeconds(120))) {
				return cached.token();
			}
		}
		var root = sendPost(
				base,
				"/open-apis/auth/v3/tenant_access_token/internal",
				null,
				Map.of("app_id", appId.strip(), "app_secret", appSecret.strip()),
				REQUEST_TIMEOUT);
		var token = trimToNull(root.path("tenant_access_token").asString(null));
		if (token == null) {
			throw new FeishuWorkflowException("飞书鉴权失败：未返回 tenant_access_token，请核对 App ID 与 App Secret");
		}
		var expireSeconds = root.path("expire").asLong(7200L);
		tokenCache.put(cacheKey, new CachedToken(token, now.plusSeconds(Math.max(expireSeconds, 300L))));
		return token;
	}

	private JsonNode sendGet(String apiBaseUrl, String path, String bearerToken, Duration timeout) {
		var base = normalizeBaseUrl(apiBaseUrl);
		var uri = URI.create(base + path);
		try {
			var builder = HttpRequest.newBuilder(uri)
					.timeout(timeout)
					.header("Accept", "application/json")
					.GET();
			if (StringUtils.hasText(bearerToken)) {
				builder.header("Authorization", "Bearer " + bearerToken);
			}
			var response = httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
			return parseResponse(path, response.statusCode(), response.body());
		}
		catch (FeishuWorkflowException exception) {
			throw exception;
		}
		catch (InterruptedException exception) {
			Thread.currentThread().interrupt();
			throw new FeishuWorkflowException("请求飞书开放平台接口被中断");
		}
		catch (IOException exception) {
			throw new FeishuWorkflowException("无法连接飞书开放平台，请检查服务器网络与 API 地址");
		}
		catch (IllegalArgumentException exception) {
			throw new FeishuWorkflowException("飞书 API 地址格式无效");
		}
	}

	private JsonNode sendPost(
			String apiBaseUrl, String path, String bearerToken, Map<String, Object> body, Duration timeout) {
		var base = normalizeBaseUrl(apiBaseUrl);
		var uri = URI.create(base + path);
		try {
			var builder = HttpRequest.newBuilder(uri)
					.timeout(timeout)
					.header("Content-Type", "application/json; charset=UTF-8")
					.header("Accept", "application/json")
					.POST(HttpRequest.BodyPublishers.ofString(toJson(body), StandardCharsets.UTF_8));
			if (StringUtils.hasText(bearerToken)) {
				builder.header("Authorization", "Bearer " + bearerToken);
			}
			var response = httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
			return parseResponse(path, response.statusCode(), response.body());
		}
		catch (FeishuWorkflowException exception) {
			throw exception;
		}
		catch (InterruptedException exception) {
			Thread.currentThread().interrupt();
			throw new FeishuWorkflowException("请求飞书开放平台接口被中断");
		}
		catch (IOException exception) {
			throw new FeishuWorkflowException("无法连接飞书开放平台，请检查服务器网络与 API 地址");
		}
		catch (IllegalArgumentException exception) {
			throw new FeishuWorkflowException("飞书 API 地址格式无效");
		}
	}

	private JsonNode parseResponse(String path, int statusCode, String body) {
		JsonNode root;
		try {
			root = StringUtils.hasText(body) ? objectMapper.readTree(body) : objectMapper.createObjectNode();
		}
		catch (Exception exception) {
			throw new FeishuWorkflowException("飞书开放平台返回了无法解析的响应，HTTP " + statusCode);
		}
		var code = root.path("code").asInt(statusCode >= 200 && statusCode < 300 ? 0 : statusCode);
		if (code == 0 && statusCode >= 200 && statusCode < 300) {
			return root;
		}
		var msg = trimToNull(root.path("msg").asString(null));
		if (code == 10003 || code == 10014 || code == 99991663) {
			throw new FeishuWorkflowException("飞书 App ID 或 App Secret 无效，请检查飞书开放平台凭据");
		}
		if (code == 99991672 || (msg != null && msg.toLowerCase().contains("permission"))) {
			throw new FeishuWorkflowException("飞书应用权限不足（" + code + "）：请在开放平台开通 im:message:send_as_bot 权限并发布新版本");
		}
		if (code == 230002 || code == 230027) {
			throw new FeishuWorkflowException("机器人不在该群聊或已被移出，无法发送消息（" + code + "）");
		}
		if (msg != null) {
			throw new FeishuWorkflowException("飞书 API 调用失败（" + code + "）：" + msg);
		}
		throw new FeishuWorkflowException("飞书 API 调用失败（" + path + "），HTTP " + statusCode);
	}

	private String toJson(Object value) {
		try {
			return objectMapper.writeValueAsString(value);
		}
		catch (Exception exception) {
			throw new FeishuWorkflowException("序列化飞书请求失败", exception);
		}
	}

	public static String normalizeBaseUrl(String apiBaseUrl) {
		var raw = StringUtils.hasText(apiBaseUrl) ? apiBaseUrl.strip() : FeishuProperties.DEFAULT_API_BASE_URL;
		while (raw.endsWith("/")) {
			raw = raw.substring(0, raw.length() - 1);
		}
		return raw;
	}

	private static String trimToNull(String value) {
		return StringUtils.hasText(value) ? value.strip() : null;
	}

	private record CachedToken(String token, Instant expiresAt) {
	}

	private record CachedMembers(Map<String, String> namesByOpenId, Instant expiresAt) {
	}

	public record BotInfo(String openId, String appName) {
	}
}
