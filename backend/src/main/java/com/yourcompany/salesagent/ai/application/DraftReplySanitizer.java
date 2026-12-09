package com.yourcompany.salesagent.ai.application;

import java.util.regex.Pattern;

import org.springframework.util.StringUtils;

/**
 * 清洗即时通讯（Telegram / 飞书）AI 起草回复，去除偶发的代码围栏、模板化前缀标签与最外层对称引号，
 * 确保填入聊天输入框的始终是可直接发送给客户的纯净正文。
 */
public final class DraftReplySanitizer {

	private static final Pattern LEADING_HEADING = Pattern.compile(
			"(?i)^#{1,6}\\s*(?:建议回复|回复草稿|参考回复|回复正文|起草回复|草稿内容|草稿|Suggested\\s+Reply|Draft\\s+Reply|Draft|Reply)\\s*(?:\\r?\\n)+");

	private static final Pattern LEADING_LABEL = Pattern.compile(
			"(?i)^(?:\\*\\*)?(?:以下是(?:为您)?(?:起草|准备|生成)的回复(?:内容|正文)?|建议回复(?:内容|正文)?|参考回复(?:内容|正文)?|回复正文|回复草稿|起草回复|可直接发送的回复(?:正文)?|Draft\\s+Reply|Suggested\\s+Reply|Here\\s+is\\s+(?:a|the)\\s+(?:suggested\\s+|draft\\s+)?reply|Reply|Draft)(?:\\*\\*)?\\s*[:：]\\s*(?:\\*\\*)?\\s*(?:\\r?\\n)?");

	private DraftReplySanitizer() {
	}

	public static String sanitize(String raw) {
		if (!StringUtils.hasText(raw)) {
			return "";
		}
		var text = stripCodeFence(raw).strip();
		for (int i = 0; i < 2; i++) {
			var next = LEADING_HEADING.matcher(text).replaceFirst("").strip();
			next = LEADING_LABEL.matcher(next).replaceFirst("").strip();
			if (next.equals(text)) {
				break;
			}
			text = next;
		}
		text = stripCodeFence(text).strip();
		text = stripWrappingQuotes(text).strip();
		return text;
	}

	private static String stripCodeFence(String text) {
		var trimmed = text.strip();
		if (trimmed.startsWith("```") && trimmed.endsWith("```") && trimmed.length() >= 6) {
			var firstNewline = trimmed.indexOf('\n');
			if (firstNewline > 0 && firstNewline < trimmed.length() - 3) {
				return trimmed.substring(firstNewline + 1, trimmed.length() - 3).strip();
			}
		}
		return trimmed;
	}

	private static String stripWrappingQuotes(String text) {
		if (text.length() < 2) {
			return text;
		}
		char first = text.charAt(0);
		char last = text.charAt(text.length() - 1);
		if ((first == '"' && last == '"')
				|| (first == '“' && last == '”')
				|| (first == '「' && last == '」')) {
			if (text.indexOf(last, 1) == text.length() - 1) {
				return text.substring(1, text.length() - 1);
			}
		}
		return text;
	}
}
