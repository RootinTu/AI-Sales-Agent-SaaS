package com.yourcompany.salesagent.telegram.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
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
import com.yourcompany.salesagent.shared.security.SecretCipher;
import com.yourcompany.salesagent.telegram.infrastructure.TelegramBotAccountRow;
import com.yourcompany.salesagent.telegram.infrastructure.TelegramBotClient;
import com.yourcompany.salesagent.telegram.infrastructure.TelegramConversationRow;
import com.yourcompany.salesagent.telegram.infrastructure.TelegramMapper;
import com.yourcompany.salesagent.telegram.infrastructure.TelegramMessageRow;

import tools.jackson.databind.JsonNode;

/**
 * 负责处理 Telegram Webhook 推送与 getUpdates 轮询入库。
 */
@Service
public class TelegramUpdateService {

	private static final Logger log = LoggerFactory.getLogger(TelegramUpdateService.class);

	private final TelegramMapper mapper;
	private final TelegramBotClient botClient;
	private final SecretCipher secretCipher;
	private final TransactionTemplate transactionTemplate;
	private final Clock clock;
	private final CustomerServiceEventHub eventHub;

	public TelegramUpdateService(
			TelegramMapper mapper,
			TelegramBotClient botClient,
			SecretCipher secretCipher,
			PlatformTransactionManager transactionManager,
			Clock clock) {
		this(mapper, botClient, secretCipher, transactionManager, clock, null);
	}

	@Autowired
	public TelegramUpdateService(
			TelegramMapper mapper,
			TelegramBotClient botClient,
			SecretCipher secretCipher,
			PlatformTransactionManager transactionManager,
			Clock clock,
			CustomerServiceEventHub eventHub) {
		this.mapper = mapper;
		this.botClient = botClient;
		this.secretCipher = secretCipher;
		this.transactionTemplate = new TransactionTemplate(transactionManager);
		this.clock = clock;
		this.eventHub = eventHub;
	}

	public void handleWebhook(UUID accountKey, String secretTokenHeader, JsonNode update) {
		var account = mapper.selectAccountByWebhookKey(accountKey);
		if (account == null || !account.isEnabled()) {
			throw new AccessDeniedException("Telegram Bot 未启用或不存在");
		}
		if (!matchesSecret(account.getWebhookSecret(), secretTokenHeader)) {
			throw new AccessDeniedException("Telegram Webhook Secret 校验失败");
		}
		if (update == null || update.isMissingNode() || update.isNull()) {
			return;
		}
		var updateId = update.path("update_id").asLong(0L);
		ingestUpdate(account, update);
		var now = clock.instant();
		transactionTemplate.executeWithoutResult(status ->
				mapper.updateSyncCursor(account.getOrganizationId(), account.getMemberId(), updateId, now, null));
	}

	public SyncResult syncNow(UUID organizationId, UUID memberId) {
		var account = mapper.selectAccount(organizationId, memberId);
		if (account == null || !StringUtils.hasText(account.getEncryptedBotToken())) {
			throw new TelegramWorkflowException("请先在设置页配置个人 Telegram Bot Token");
		}
		if (!account.isEnabled()) {
			throw new TelegramWorkflowException("Telegram Bot 当前处于停用状态，请先开启后再同步");
		}
		// 统一写入个人 Bot 归属的规范 (organization_id, member_id)，与 Webhook 和后台轮询一致，避免跨团队分裂会话
		return pullUpdates(account, account.getOrganizationId(), account.getMemberId());
	}

	public void pollOrganization(TelegramBotAccountRow account) {
		if (account == null || !account.isEnabled() || !account.isPollingEnabled()
				|| !StringUtils.hasText(account.getEncryptedBotToken())) {
			return;
		}
		try {
			pullUpdates(account, account.getOrganizationId(), account.getMemberId());
		}
		catch (Exception exception) {
			var message = truncate(exception.getMessage(), 480);
			log.warn("Telegram 后台轮询失败 orgId={} memberId={}: {}", account.getOrganizationId(), account.getMemberId(), message);
			var now = clock.instant();
			transactionTemplate.executeWithoutResult(status ->
					mapper.updateSyncCursor(account.getOrganizationId(), account.getMemberId(), account.getLastUpdateId(), now, message));
		}
	}

	private SyncResult pullUpdates(TelegramBotAccountRow account, UUID targetOrganizationId, UUID targetMemberId) {
		var token = secretCipher.decrypt(account.getOrganizationId(), account.getEncryptedBotToken());
		var nextOffset = account.getLastUpdateId() > 0 ? account.getLastUpdateId() + 1 : 0L;
		try {
			var updates = botClient.getUpdates(account.getApiBaseUrl(), token, nextOffset);
			var imported = 0;
			var maxUpdateId = account.getLastUpdateId();
			for (var update : updates) {
				var updateId = update.path("update_id").asLong(0L);
				if (updateId > maxUpdateId) {
					maxUpdateId = updateId;
				}
				if (ingestUpdate(account, targetOrganizationId, targetMemberId, update)) {
					imported++;
				}
			}
			var finalMaxUpdateId = maxUpdateId;
			var now = clock.instant();
			transactionTemplate.executeWithoutResult(status ->
					mapper.updateSyncCursor(account.getOrganizationId(), account.getMemberId(), finalMaxUpdateId, now, null));
			return new SyncResult(imported, finalMaxUpdateId);
		}
		catch (TelegramWorkflowException exception) {
			var now = clock.instant();
			var errorMsg = truncate(exception.getMessage(), 480);
			transactionTemplate.executeWithoutResult(status ->
					mapper.updateSyncCursor(account.getOrganizationId(), account.getMemberId(), account.getLastUpdateId(), now, errorMsg));
			throw exception;
		}
	}

	/**
	 * 解析并幂等入库一条 Telegram Update。
	 *
	 * @return true 表示成功写入新入站消息
	 */
	boolean ingestUpdate(TelegramBotAccountRow account, JsonNode update) {
		return ingestUpdate(account, account.getOrganizationId(), account.getMemberId(), update);
	}

	boolean ingestUpdate(TelegramBotAccountRow account, UUID targetOrganizationId, UUID targetMemberId, JsonNode update) {
		var message = update.path("message");
		if (message.isMissingNode() || message.isNull() || !message.isObject()) {
			return false;
		}
		var from = message.path("from");
		if (from.path("is_bot").asBoolean(false)) {
			return false;
		}
		var chat = message.path("chat");
		var chatId = extractChatId(chat);
		if (!StringUtils.hasText(chatId)) {
			return false;
		}
		var chatType = normalizeChatType(chat.path("type").asString("private"));
		var isGroupChat = !"PRIVATE".equals(chatType);
		var senderUsername = trimToNull(from.path("username").asString(null));
		var senderDisplayName = resolveSenderDisplayName(from, senderUsername);
		var conversationUsername = isGroupChat
				? trimToNull(chat.path("username").asString(null))
				: (senderUsername != null ? senderUsername : trimToNull(chat.path("username").asString(null)));
		var displayName = resolveConversationDisplayName(chatType, from, chat, chatId);
		var languageCode = trimToNull(from.path("language_code").asString(null));
		var telegramMessageId = message.path("message_id").isNumber() ? message.path("message_id").longValue() : null;
		var replyToMessageIdNode = message.path("reply_to_message").path("message_id");
		var replyToTelegramMessageId = replyToMessageIdNode.isNumber() ? replyToMessageIdNode.longValue() : null;
		var occurredAt = message.path("date").isNumber()
				? Instant.ofEpochSecond(message.path("date").longValue())
				: clock.instant();
		var parsed = extractMessageContent(message);
		if (!StringUtils.hasText(parsed.bodyText())) {
			return false;
		}
		var previewText = isGroupChat && StringUtils.hasText(senderDisplayName)
				? senderDisplayName + ": " + parsed.bodyText()
				: parsed.bodyText();
		var preview = preview(previewText);
		var now = clock.instant();

		var ingestResult = transactionTemplate.execute(status -> {
			var orgId = targetOrganizationId;
			var ownerMemberId = targetMemberId;
			var conversation = mapper.selectConversationByChatId(orgId, ownerMemberId, chatId);
			var createdConversation = false;
			if (conversation == null) {
				conversation = new TelegramConversationRow();
				conversation.setId(UUID.randomUUID());
				conversation.setOrganizationId(orgId);
				conversation.setOwnerMemberId(ownerMemberId);
				conversation.setChatId(chatId);
				conversation.setChatType(chatType);
				conversation.setUsername(conversationUsername);
				conversation.setDisplayName(displayName);
				conversation.setLanguageCode(languageCode);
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
			var row = new TelegramMessageRow();
			row.setId(UUID.randomUUID());
			row.setOrganizationId(convOrgId);
			row.setConversationId(conversation.getId());
			row.setTelegramMessageId(telegramMessageId);
			row.setDirection("INBOUND");
			row.setMessageType(parsed.messageType());
			row.setBodyText(parsed.bodyText());
			row.setAttachmentName(parsed.attachmentName());
			row.setDeliveryStatus("RECEIVED");
			row.setSenderDisplayName(senderDisplayName);
			row.setSenderUsername(senderUsername);
			row.setReplyToTelegramMessageId(replyToTelegramMessageId);
			row.setOccurredAt(occurredAt);
			row.setCreatedAt(now);

			var inserted = mapper.insertMessageIfAbsent(row);
			if (inserted == 0) {
				return new IngestOutcome(false, null, false);
			}

			if (!createdConversation) {
				var nextStatus = conversation.getCustomerId() == null ? "UNMATCHED" : "OPEN";
				mapper.updateConversationInbound(
						convOrgId,
						conversation.getId(),
						conversationUsername,
						displayName,
						languageCode,
						nextStatus,
						occurredAt,
						occurredAt,
						preview,
						now);
			}

			if (conversation.getCustomerId() != null
					&& InteractionSyncFilter.shouldRecordAsInteraction("INBOUND", parsed.messageType(), parsed.bodyText(), null)) {
				var interactionId = UUID.randomUUID();
				var externalId = telegramMessageId != null
						? "tg:" + chatId + ":" + telegramMessageId
						: "tg:" + chatId + ":" + row.getId();
				var subject = isGroupChat
						? "Telegram 群消息 · " + displayName + (StringUtils.hasText(senderDisplayName) ? " (" + senderDisplayName + ")" : "")
						: "Telegram 客户消息 · " + displayName;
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

			// 仅在首次建会话且买家发送 /start 时自动回复欢迎语，避免老会话重复触发覆盖询盘
			var isStartCommand = createdConversation
					&& "PRIVATE".equals(chatType)
					&& parsed.bodyText().strip().toLowerCase().startsWith("/start")
					&& StringUtils.hasText(account.getWelcomeMessage());
			return new IngestOutcome(true, conversation, isStartCommand);
		});

		if (ingestResult == null || !ingestResult.inserted()) {
			return false;
		}
		publishEvent(account, ingestResult.conversation().getId(), "INBOUND_MESSAGE");
		if (ingestResult.shouldSendWelcome()) {
			sendWelcomeAutoReply(account, ingestResult.conversation());
		}
		return true;
	}

	private void sendWelcomeAutoReply(TelegramBotAccountRow account, TelegramConversationRow conversation) {
		var welcome = account.getWelcomeMessage() == null ? "" : account.getWelcomeMessage().strip();
		if (!StringUtils.hasText(welcome)) {
			return;
		}
		try {
			var token = secretCipher.decrypt(account.getOrganizationId(), account.getEncryptedBotToken());
			var sentMsgId = botClient.sendMessage(account.getApiBaseUrl(), token, conversation.getChatId(), welcome);
			var now = clock.instant();
			var convOrgId = conversation.getOrganizationId();
			transactionTemplate.executeWithoutResult(status -> {
				var outRow = new TelegramMessageRow();
				outRow.setId(UUID.randomUUID());
				outRow.setOrganizationId(convOrgId);
				outRow.setConversationId(conversation.getId());
				outRow.setTelegramMessageId(sentMsgId);
				outRow.setDirection("OUTBOUND");
				outRow.setMessageType("TEXT");
				outRow.setBodyText(welcome);
				outRow.setDeliveryStatus("SENT");
				outRow.setOccurredAt(now);
				outRow.setCreatedAt(now);
				mapper.insertOutboundMessage(outRow);
				// 自动欢迎语不清空客户未读数，也不覆盖客户真实询盘预览
				mapper.touchConversationAfterAutoWelcome(convOrgId, conversation.getId(), now, now);
			});
			publishEvent(account, conversation.getId(), "OUTBOUND_MESSAGE");
		}
		catch (Exception exception) {
			// 自动欢迎语发送失败不阻断 Webhook 200 响应，仅记录日志
			log.warn("Telegram 自动欢迎语发送失败 orgId={} chatId={}: {}",
					account.getOrganizationId(), conversation.getChatId(), exception.getMessage());
		}
	}

	private void publishEvent(TelegramBotAccountRow account, UUID conversationId, String eventType) {
		if (eventHub == null || account == null) {
			return;
		}
		var userId = account.getUserId() != null ? account.getUserId() : account.getMemberId();
		eventHub.publish(userId, "TELEGRAM", conversationId, eventType);
	}

	private static boolean matchesSecret(String expected, String actual) {
		if (!StringUtils.hasText(expected) || !StringUtils.hasText(actual)) {
			return false;
		}
		return MessageDigest.isEqual(
				expected.getBytes(StandardCharsets.UTF_8),
				actual.getBytes(StandardCharsets.UTF_8));
	}

	private static String extractChatId(JsonNode chat) {
		var idNode = chat.path("id");
		if (idNode.isMissingNode() || idNode.isNull()) {
			return null;
		}
		return idNode.asString(null);
	}

	private static String normalizeChatType(String raw) {
		if (!StringUtils.hasText(raw)) {
			return "PRIVATE";
		}
		return switch (raw.strip().toLowerCase()) {
			case "group" -> "GROUP";
			case "supergroup" -> "SUPERGROUP";
			case "channel" -> "CHANNEL";
			default -> "PRIVATE";
		};
	}

	private static String resolveSenderDisplayName(JsonNode from, String senderUsername) {
		var firstName = trimToNull(from.path("first_name").asString(null));
		var lastName = trimToNull(from.path("last_name").asString(null));
		if (firstName != null || lastName != null) {
			return ((firstName == null ? "" : firstName) + " " + (lastName == null ? "" : lastName)).strip();
		}
		if (senderUsername != null) {
			return "@" + senderUsername;
		}
		return null;
	}

	private static String resolveConversationDisplayName(
			String chatType, JsonNode from, JsonNode chat, String chatId) {
		if (!"PRIVATE".equals(chatType)) {
			var title = trimToNull(chat.path("title").asString(null));
			if (title != null) {
				return title;
			}
			return "Telegram 群组 #" + chatId;
		}
		var senderName = resolveSenderDisplayName(from, trimToNull(from.path("username").asString(null)));
		if (senderName != null) {
			return senderName;
		}
		var title = trimToNull(chat.path("title").asString(null));
		if (title != null) {
			return title;
		}
		return "Telegram #" + chatId;
	}

	private static ParsedContent extractMessageContent(JsonNode message) {
		var text = trimToNull(message.path("text").asString(null));
		if (text != null) {
			return new ParsedContent("TEXT", text, null);
		}
		var caption = trimToNull(message.path("caption").asString(null));
		if (message.has("document")) {
			var fileName = trimToNull(message.path("document").path("file_name").asString(null));
			var body = caption != null
					? "[文件: " + (fileName != null ? fileName : "未命名文件") + "] " + caption
					: "[收到文件: " + (fileName != null ? fileName : "未命名文件") + "]";
			return new ParsedContent("DOCUMENT", body, fileName);
		}
		if (message.has("photo")) {
			var body = caption != null ? "[图片] " + caption : "[收到一张图片]";
			return new ParsedContent("PHOTO", body, null);
		}
		if (message.has("voice")) {
			return new ParsedContent("VOICE", caption != null ? "[语音] " + caption : "[收到一段语音消息]", null);
		}
		if (message.has("audio")) {
			var fileName = trimToNull(message.path("audio").path("file_name").asString(null));
			return new ParsedContent("AUDIO", caption != null ? "[音频] " + caption : "[收到音频文件]", fileName);
		}
		if (message.has("video")) {
			var fileName = trimToNull(message.path("video").path("file_name").asString(null));
			return new ParsedContent("VIDEO", caption != null ? "[视频] " + caption : "[收到一段视频]", fileName);
		}
		if (message.has("sticker")) {
			var emoji = trimToNull(message.path("sticker").path("emoji").asString(null));
			return new ParsedContent("STICKER", (emoji != null ? emoji + " " : "😊 ") + "[贴纸表情]", null);
		}
		if (message.has("contact")) {
			var phone = trimToNull(message.path("contact").path("phone_number").asString(null));
			var name = trimToNull(message.path("contact").path("first_name").asString(null));
			var label = (name != null ? name + " " : "") + (phone != null ? phone : "");
			return new ParsedContent("CONTACT", "[联系人名片] " + label.strip(), null);
		}
		if (caption != null) {
			return new ParsedContent("OTHER", caption, null);
		}
		return new ParsedContent("OTHER", null, null);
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

	private static String truncate(String value, int maxLength) {
		if (!StringUtils.hasText(value)) {
			return null;
		}
		var clean = value.strip();
		return clean.length() <= maxLength ? clean : clean.substring(0, maxLength);
	}

	private record ParsedContent(String messageType, String bodyText, String attachmentName) {
	}

	private record IngestOutcome(boolean inserted, TelegramConversationRow conversation, boolean shouldSendWelcome) {
	}

	public record SyncResult(int imported, long lastUpdateId) {
	}
}
