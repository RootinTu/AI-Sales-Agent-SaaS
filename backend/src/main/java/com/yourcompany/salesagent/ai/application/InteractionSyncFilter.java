package com.yourcompany.salesagent.ai.application;

import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import org.springframework.util.StringUtils;

/**
 * 过滤同步到 CRM 客户跟进记录（interaction）的即时通讯噪声消息：
 * <ul>
 *   <li>跳过 Telegram/飞书机器人命令（如 /start、/help）</li>
 *   <li>跳过贴纸与表情包消息（STICKER、[贴纸表情]、[收到一个表情包]）</li>
 *   <li>跳过纯 Emoji/纯标点等无业务正文的消息（保留含字母/数字或文件/图片/语音/视频/名片等实质内容）</li>
 *   <li>跳过机器人自动发送的欢迎语（OUTBOUND 且 senderMemberId 为空）</li>
 * </ul>
 */
public final class InteractionSyncFilter {

	private static final Set<String> SUBSTANTIVE_MEDIA_TYPES = Set.of(
			"DOCUMENT", "FILE", "PHOTO", "IMAGE", "VOICE", "AUDIO", "VIDEO", "CONTACT", "POST");

	private static final Pattern STICKER_PLACEHOLDER = Pattern.compile(
			"\\[(?:贴纸表情|收到一个表情包|表情包|表情)\\]");

	private InteractionSyncFilter() {
	}

	public static boolean shouldRecordAsInteraction(
			String direction,
			String messageType,
			String bodyText,
			UUID senderMemberId) {
		if (!StringUtils.hasText(bodyText)) {
			return false;
		}
		if ("OUTBOUND".equalsIgnoreCase(direction) && senderMemberId == null) {
			return false;
		}
		var normalizedType = messageType == null ? "TEXT" : messageType.strip().toUpperCase();
		if ("STICKER".equals(normalizedType)) {
			return false;
		}
		var trimmed = bodyText.strip();
		if (trimmed.startsWith("/")) {
			return false;
		}
		if (SUBSTANTIVE_MEDIA_TYPES.contains(normalizedType)) {
			return true;
		}
		var withoutStickerTag = STICKER_PLACEHOLDER.matcher(trimmed).replaceAll("").strip();
		if (!StringUtils.hasText(withoutStickerTag)) {
			return false;
		}
		for (int i = 0; i < withoutStickerTag.length(); ) {
			int cp = withoutStickerTag.codePointAt(i);
			if (Character.isLetterOrDigit(cp)) {
				return true;
			}
			i += Character.charCount(cp);
		}
		return false;
	}
}
