package com.yourcompany.salesagent.feishu.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

import com.yourcompany.salesagent.ai.application.InteractionSyncFilter;
import com.yourcompany.salesagent.customerservice.application.CustomerServiceEventHub;
import com.yourcompany.salesagent.feishu.infrastructure.FeishuBotAccountRow;
import com.yourcompany.salesagent.feishu.infrastructure.FeishuBotClient;
import com.yourcompany.salesagent.feishu.infrastructure.FeishuConversationRow;
import com.yourcompany.salesagent.feishu.infrastructure.FeishuEventCrypto;
import com.yourcompany.salesagent.feishu.infrastructure.FeishuMapper;
import com.yourcompany.salesagent.feishu.infrastructure.FeishuMessageRow;
import com.yourcompany.salesagent.shared.security.SecretCipher;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 负责处理飞书事件订阅回调（URL 校验 + im.message.receive_v1 幂等入库）。
 */
@Service
public class FeishuEventService {

	private static final Logger log = LoggerFactory.getLogger(FeishuEventService.class);

	private final FeishuMapper mapper;
	private final FeishuBotClient botClient;
	private final SecretCipher secretCipher;
	private final ObjectMapper objectMapper;
	private final TransactionTemplate transactionTemplate;
	private final Clock clock;
	private final CustomerServiceEventHub eventHub;

	public FeishuEventService(
			FeishuMapper mapper,
			FeishuBotClient botClient,
			SecretCipher secretCipher,
			ObjectMapper objectMapper,
			PlatformTransactionManager transactionManager,
			Clock clock) {
		this(mapper, botClient, secretCipher, objectMapper, transactionManager, clock, null);
	}

	@Autowired
	public FeishuEventService(
			FeishuMapper mapper,
			FeishuBotClient botClient,
			SecretCipher secretCipher,
			ObjectMapper objectMapper,
			PlatformTransactionManager transactionManager,
			Clock clock,
			CustomerServiceEventHub eventHub) {
		this.mapper = mapper;
		this.botClient = botClient;
		this.secretCipher = secretCipher;
		this.objectMapper = objectMapper;
		this.transactionTemplate = new TransactionTemplate(transactionManager);
		this.clock = clock;
		this.eventHub = eventHub;
	}

	public Map<String, Object> handleCallback(
			UUID accountKey,
			String timestamp,
			String nonce,
			String signature,
			String rawBody) {
		var account = mapper.selectAccountByWebhookKey(accountKey);
		if (account == null) {
			throw new AccessDeniedException("未找到对应的飞书机器人配置");
		}
		var payload = parseAndDecrypt(account, timestamp, nonce, signature, rawBody);

		// 1. 飞书后台保存回调地址时的 url_verification 挑战校验
		if ("url_verification".equals(payload.path("type").asString(""))) {
			verifyTokenIfConfigured(account.getVerificationToken(), payload.path("token").asString(null));
			var challenge = payload.path("challenge").asString("");
			return Map.of("challenge", challenge);
		}

		// 2. 校验事件 Token（兼容 Schema v2.0 header.token 与 v1.0 token）
		var header = payload.path("header");
		var incomingToken = trimToNull(header.path("token").asString(null));
		if (incomingToken == null) {
			incomingToken = trimToNull(payload.path("token").asString(null));
		}
		verifyTokenIfConfigured(account.getVerificationToken(), incomingToken);

		if (!account.isEnabled()) {
			return Map.of("code", 0, "ignored", true);
		}

		var eventType = header.path("event_type").asString("");
		if ("im.message.receive_v1".equals(eventType)) {
			ingestReceiveMessageEvent(account, payload.path("event"));
			var now = clock.instant();
			transactionTemplate.executeWithoutResult(status ->
					mapper.updateLastEvent(account.getOrganizationId(), account.getMemberId(), now, null));
		}
		return Map.of("code", 0);
	}

	private JsonNode parseAndDecrypt(
			FeishuBotAccountRow account,
			String timestamp,
			String nonce,
			String signature,
			String rawBody) {
		JsonNode root;
		try {
			root = StringUtils.hasText(rawBody) ? objectMapper.readTree(rawBody) : objectMapper.createObjectNode();
		}
		catch (Exception exception) {
			throw new FeishuWorkflowException("飞书回调 JSON 格式无效");
		}
		if (!root.has("encrypt")) {
			return root;
		}
		if (!StringUtils.hasText(account.getEncryptedEncryptKey())) {
			throw new AccessDeniedException("收到飞书加密回调，但系统尚未配置 Encrypt Key");
		}
		var encryptKey = secretCipher.decrypt(account.getOrganizationId(), account.getEncryptedEncryptKey());
		if (StringUtils.hasText(signature)
				&& !FeishuEventCrypto.verifySignature(timestamp, nonce, encryptKey, rawBody, signature)) {
			throw new AccessDeniedException("飞书回调签名校验失败");
		}
		var decryptedJson = FeishuEventCrypto.decrypt(encryptKey, root.path("encrypt").asString(""));
		try {
			return objectMapper.readTree(decryptedJson);
		}
		catch (Exception exception) {
			throw new FeishuWorkflowException("解密后的飞书事件 JSON 无效");
		}
	}

	private void ingestReceiveMessageEvent(FeishuBotAccountRow account, JsonNode event) {
		if (event == null || event.isMissingNode() || !event.isObject()) {
			return;
		}
		var sender = event.path("sender");
		if ("app".equalsIgnoreCase(sender.path("sender_type").asString(""))) {
			return;
		}
		var message = event.path("message");
		if (message.isMissingNode() || !message.isObject()) {
			return;
		}
		var chatId = trimToNull(message.path("chat_id").asString(null));
		var feishuMessageId = trimToNull(message.path("message_id").asString(null));
		if (chatId == null) {
			return;
		}
		var rawChatType = message.path("chat_type").asString("p2p");
		var chatType = "group".equalsIgnoreCase(rawChatType) ? "GROUP" : "P2P";
		var isGroup = "GROUP".equals(chatType);

		var senderOpenId = trimToNull(sender.path("sender_id").path("open_id").asString(null));
		var parentMessageId = trimToNull(message.path("parent_id").asString(null));
		var occurredAt = parseEpochMillis(message.path("create_time").asString(null));
		var parsed = parseMessageContent(message, account.getBotOpenId());
		if (!StringUtils.hasText(parsed.bodyText())) {
			return;
		}

		// 事务外尽力补全群名与发言人姓名（超时 3 秒，缺通讯录权限时静默降级，确保 3 秒内返回飞书 200）
		var orgId = account.getOrganizationId();
		var ownerMemberId = account.getMemberId();
		var existingConv = mapper.selectConversationByChatId(orgId, ownerMemberId, chatId);
		String resolvedSenderName = null;
		String resolvedGroupName = existingConv != null && isGroup ? existingConv.getDisplayName() : null;
		try {
			var appSecret = secretCipher.decrypt(orgId, account.getEncryptedAppSecret());
			if (senderOpenId != null) {
				// 优先通过 im/v1/chats/{chat_id}/members 读取昵称：仅需 im:chat:readonly，且兼容外部群与外部联系人
				resolvedSenderName = botClient.getChatMemberNameBestEffort(
						account.getApiBaseUrl(), account.getAppId(), appSecret, chatId, senderOpenId);
				if (resolvedSenderName == null) {
					resolvedSenderName = botClient.getUserNameBestEffort(
							account.getApiBaseUrl(), account.getAppId(), appSecret, senderOpenId);
				}
			}
			if (isGroup && (!StringUtils.hasText(resolvedGroupName) || resolvedGroupName.startsWith("飞书群聊 #"))) {
				var fetchedGroup = botClient.getChatNameBestEffort(
						account.getApiBaseUrl(), account.getAppId(), appSecret, chatId);
				if (StringUtils.hasText(fetchedGroup)) {
					resolvedGroupName = fetchedGroup;
				}
			}
		}
		catch (Exception exception) {
			log.debug("飞书补全会话信息跳过: {}", exception.getMessage());
		}

		final var senderDisplayName = resolvedSenderName != null
				? resolvedSenderName
				: (senderOpenId != null ? shortOpenIdLabel(senderOpenId) : "飞书客户");
		final var conversationTitle = isGroup
				? (StringUtils.hasText(resolvedGroupName) ? resolvedGroupName : "飞书群聊 #" + shortId(chatId))
				: senderDisplayName;
		final var previewText = isGroup ? senderDisplayName + ": " + parsed.bodyText() : parsed.bodyText();
		final var preview = preview(previewText);
		final var now = clock.instant();

		var insertedConversationId = transactionTemplate.execute(status -> {
			var conversation = mapper.selectConversationByChatId(orgId, ownerMemberId, chatId);
			var createdConversation = false;
			if (conversation == null) {
				conversation = new FeishuConversationRow();
				conversation.setId(UUID.randomUUID());
				conversation.setOrganizationId(orgId);
				conversation.setOwnerMemberId(ownerMemberId);
				conversation.setChatId(chatId);
				conversation.setChatType(chatType);
				conversation.setDisplayName(conversationTitle);
				conversation.setStatus("UNMATCHED");
				conversation.setUnreadCount(1);
				conversation.setLastInboundAt(occurredAt);
				conversation.setLastMessageAt(occurredAt);
				conversation.setLastMessagePreview(preview);
				conversation.setCreatedAt(now);
				conversation.setUpdatedAt(now);
				mapper.insertConversation(conversation);
				createdConversation = true;
			}

			var convOrgId = conversation.getOrganizationId();
			var row = new FeishuMessageRow();
			row.setId(UUID.randomUUID());
			row.setOrganizationId(convOrgId);
			row.setConversationId(conversation.getId());
			row.setFeishuMessageId(feishuMessageId);
			row.setDirection("INBOUND");
			row.setMessageType(parsed.messageType());
			row.setBodyText(parsed.bodyText());
			row.setAttachmentName(parsed.attachmentName());
			row.setDeliveryStatus("RECEIVED");
			row.setSenderOpenId(senderOpenId);
			row.setSenderDisplayName(senderDisplayName);
			row.setReplyToFeishuMessageId(parentMessageId);
			row.setOccurredAt(occurredAt);
			row.setCreatedAt(now);

			if (mapper.insertMessageIfAbsent(row) == 0) {
				return null;
			}

			if (!createdConversation) {
				var nextStatus = conversation.getCustomerId() == null ? "UNMATCHED" : "OPEN";
				mapper.updateConversationInbound(
						convOrgId,
						conversation.getId(),
						conversationTitle,
						nextStatus,
						occurredAt,
						occurredAt,
						preview,
						now);
			}

			if (conversation.getCustomerId() != null
					&& InteractionSyncFilter.shouldRecordAsInteraction("INBOUND", parsed.messageType(), parsed.bodyText(), null)) {
				var interactionId = UUID.randomUUID();
				var externalId = feishuMessageId != null
						? "fs:" + chatId + ":" + feishuMessageId
						: "fs:" + chatId + ":" + row.getId();
				var subject = isGroup
						? "飞书群消息 · " + conversationTitle + " (" + senderDisplayName + ")"
						: "飞书客户消息 · " + conversationTitle;
				if (mapper.insertInteraction(
						interactionId,
						convOrgId,
						conversation.getCustomerId(),
						"INBOUND",
						subject,
						parsed.bodyText(),
						preview,
						externalId,
						occurredAt,
						now) > 0) {
					mapper.attachMessageInteraction(convOrgId, row.getId(), interactionId);
					mapper.touchCustomerLastInteraction(convOrgId, conversation.getCustomerId(), occurredAt, now);
				}
			}
			return conversation.getId();
		});
		if (insertedConversationId != null && eventHub != null) {
			var userId = account.getUserId() != null ? account.getUserId() : account.getMemberId();
			eventHub.publish(userId, "FEISHU", insertedConversationId, "INBOUND_MESSAGE");
		}
	}

	private ParsedContent parseMessageContent(JsonNode message, String botOpenId) {
		var rawType = message.path("message_type").asString("text").toLowerCase();
		var rawContent = message.path("content").asString("");
		JsonNode contentNode = objectMapper.createObjectNode();
		if (StringUtils.hasText(rawContent)) {
			try {
				contentNode = objectMapper.readTree(rawContent);
			}
			catch (Exception ignored) {
				return new ParsedContent("TEXT", rawContent.strip(), null);
			}
		}

		return switch (rawType) {
			case "text" -> {
				var text = contentNode.path("text").asString("");
				text = replaceMentions(text, message.path("mentions"), botOpenId).strip();
				yield new ParsedContent("TEXT", text, null);
			}
			case "post" -> {
				var extracted = extractPostText(contentNode);
				yield new ParsedContent("POST", StringUtils.hasText(extracted) ? extracted : "[富文本消息]", null);
			}
			case "image" -> new ParsedContent("IMAGE", "🖼️ [收到一张图片]", null);
			case "sticker" -> new ParsedContent("STICKER", "😊 [收到一个表情包]", null);
			case "file" -> {
				var fileName = trimToNull(contentNode.path("file_name").asString(null));
				yield new ParsedContent("FILE", "[收到文件: " + (fileName != null ? fileName : "未命名文件") + "]", fileName);
			}
			case "audio" -> new ParsedContent("AUDIO", "[收到一段语音消息]", null);
			case "media" -> {
				var fileName = trimToNull(contentNode.path("file_name").asString(null));
				yield new ParsedContent("VIDEO", "[收到一段视频" + (fileName != null ? ": " + fileName : "") + "]", fileName);
			}
			case "share_chat" -> new ParsedContent("OTHER", "[分享了群名片]", null);
			case "share_user" -> new ParsedContent("OTHER", "[分享了个人名片]", null);
			default -> new ParsedContent("OTHER", "[飞书消息: " + rawType + "]", null);
		};
	}

	private static String replaceMentions(String text, JsonNode mentions, String botOpenId) {
		if (!StringUtils.hasText(text) || mentions == null || !mentions.isArray()) {
			return text;
		}
		var result = text;
		for (var mention : mentions) {
			var key = mention.path("key").asString("");
			if (!StringUtils.hasText(key)) {
				continue;
			}
			var mentionOpenId = mention.path("id").path("open_id").asString("");
			var name = mention.path("name").asString("");
			// 群聊里客户 @机器人 触发时，去掉机器人的占位符让正文更清爽
			if (StringUtils.hasText(botOpenId) && botOpenId.equals(mentionOpenId)) {
				result = result.replace(key, "");
			}
			else if (StringUtils.hasText(name)) {
				result = result.replace(key, "@" + name);
			}
		}
		return result.replaceAll("\\s+", " ");
	}

	private static String extractPostText(JsonNode postNode) {
		var builder = new StringBuilder();
		var title = trimToNull(postNode.path("title").asString(null));
		if (title != null) {
			builder.append(title).append("\n");
		}
		var content = postNode.path("content");
		if (content.isArray()) {
			for (var line : content) {
				if (!line.isArray()) continue;
				for (var elem : line) {
					var text = trimToNull(elem.path("text").asString(null));
					if (text != null) {
						builder.append(text);
					}
				}
				builder.append("\n");
			}
		}
		return builder.toString().strip();
	}

	private Instant parseEpochMillis(String raw) {
		if (StringUtils.hasText(raw)) {
			try {
				return Instant.ofEpochMilli(Long.parseLong(raw.strip()));
			}
			catch (NumberFormatException ignored) {
				// 忽略无效时间戳
			}
		}
		return clock.instant();
	}

	private static void verifyTokenIfConfigured(String expected, String actual) {
		if (!StringUtils.hasText(expected)) {
			return;
		}
		if (!StringUtils.hasText(actual) || !MessageDigest.isEqual(
				expected.strip().getBytes(StandardCharsets.UTF_8),
				actual.strip().getBytes(StandardCharsets.UTF_8))) {
			throw new AccessDeniedException("飞书 Verification Token 校验失败");
		}
	}

	private static String shortOpenIdLabel(String openId) {
		return "飞书用户 " + shortId(openId);
	}

	private static String shortId(String id) {
		if (!StringUtils.hasText(id)) {
			return "unknown";
		}
		var clean = id.strip();
		return clean.length() <= 6 ? clean : clean.substring(clean.length() - 6);
	}

	private static String preview(String text) {
		if (!StringUtils.hasText(text)) {
			return "";
		}
		var normalized = text.replaceAll("\\s+", " ").strip();
		return normalized.length() <= 160 ? normalized : normalized.substring(0, 157) + "...";
	}

	private static String trimToNull(String value) {
		return StringUtils.hasText(value) ? value.strip() : null;
	}

	private record ParsedContent(String messageType, String bodyText, String attachmentName) {
	}
}
