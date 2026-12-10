package com.yourcompany.salesagent.ai.application;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import org.springframework.util.StringUtils;

/**
 * 基于客户实际聊天内容优先识别回复语种（而非盲从客户端界面语言），
 * 自动跳过 Telegram 命令（如 /start）与纯数字/符号等无语种信号的消息。
 */
public final class ConversationLanguageDetector {

	private static final Pattern NON_LETTER_SPLIT = Pattern.compile("[^\\p{L}]+");

	/**
	 * 过滤系统在接收非文本消息时自动生成的中文占位标签（如 `🗿 [贴纸表情]`、`🖼️ [收到一张图片]`、`[文件: xx.pdf] caption`），
	 * 避免这些系统生成的中文标签被误判为客户发了中文消息。
	 */
	private static final Pattern SYSTEM_MEDIA_PLACEHOLDER = Pattern.compile(
			"\\[(?:贴纸表情|收到一个表情包|表情包|表情|收到一张图片|图片|收到一段语音消息|语音|收到音频文件|音频|收到一段视频[^\\]\\r\\n]*|视频|收到文件[^\\]\\r\\n]*|文件[^\\]\\r\\n]*|联系人名片|富文本消息|分享了群名片|分享了个人名片|飞书消息[^\\]\\r\\n]*)\\]");

	private static final Set<String> LATIN_LANGUAGES = Set.of("EN", "ES", "FR", "DE", "PT");

	private static final Set<String> EN_WORDS = Set.of(
			"hi", "hello", "hey", "dear", "please", "thanks", "thank", "we", "our", "you", "your",
			"need", "want", "looking", "price", "prices", "quote", "quotation", "lead", "time",
			"pcs", "pieces", "port", "what", "is", "are", "could", "would", "can", "how", "much",
			"with", "for", "the", "and", "from", "this", "that", "have", "send", "shipping",
			"delivery", "sample", "samples", "order", "moq", "cert", "certificate", "details", "info");

	private static final Set<String> ES_WORDS = Set.of(
			"hola", "buenos", "buenas", "gracias", "por", "favor", "precio", "precios",
			"necesito", "necesitamos", "quiero", "cotizacion", "cotización", "envio", "envío",
			"cuanto", "cuánto", "puerto", "somos", "para", "con", "entrega", "tiempo", "unidad", "unidades");

	private static final Set<String> FR_WORDS = Set.of(
			"bonjour", "bonsoir", "salut", "merci", "prix", "devis", "besoin", "livraison",
			"vous", "nous", "avec", "pour", "pouvez", "combien", "commande", "delai", "délai",
			"souhaitons", "voudrais", "voudrions", "port", "produit", "produits");

	private static final Set<String> DE_WORDS = Set.of(
			"hallo", "guten", "danke", "bitte", "preis", "preise", "angebot", "wir", "brauchen",
			"benötigen", "benotigen", "lieferzeit", "stück", "stuck", "hafen", "für", "fur",
			"und", "können", "konnen", "wieviel", "sehr", "geehrte", "anfrage");

	private static final Set<String> PT_WORDS = Set.of(
			"olá", "ola", "bom", "dia", "obrigado", "obrigada", "preço", "preco", "precisamos",
			"preciso", "orçamento", "orcamento", "envio", "você", "voce", "prazo", "entrega",
			"porto", "para", "com", "gostaria", "quantidade", "unidades");

	private ConversationLanguageDetector() {
	}

	public static String stripSystemPlaceholders(String raw) {
		if (!StringUtils.hasText(raw)) {
			return "";
		}
		return SYSTEM_MEDIA_PLACEHOLDER.matcher(raw).replaceAll(" ").replaceAll("\\s+", " ").strip();
	}

	public static boolean isSubstantiveMessage(String raw) {
		var cleaned = stripSystemPlaceholders(raw);
		if (!StringUtils.hasText(cleaned)) {
			return false;
		}
		if (cleaned.startsWith("/")) {
			return false;
		}
		for (int i = 0; i < cleaned.length(); ) {
			int cp = cleaned.codePointAt(i);
			if (Character.isLetter(cp)) {
				return true;
			}
			i += Character.charCount(cp);
		}
		return false;
	}

	public static String extractLatestSubstantiveText(String quotedText, List<String> inboundMessagesOldestToNewest) {
		if (isSubstantiveMessage(quotedText)) {
			return stripSystemPlaceholders(quotedText);
		}
		if (inboundMessagesOldestToNewest != null) {
			for (int i = inboundMessagesOldestToNewest.size() - 1; i >= 0; i--) {
				var candidate = inboundMessagesOldestToNewest.get(i);
				if (isSubstantiveMessage(candidate)) {
					return stripSystemPlaceholders(candidate);
				}
			}
		}
		return "";
	}

	public static String resolveTargetLanguage(
			String requested,
			String quotedText,
			List<String> inboundMessagesOldestToNewest,
			String clientLanguageCode,
			String defaultLanguage) {
		if (StringUtils.hasText(requested) && !"AUTO".equalsIgnoreCase(requested.strip())) {
			return requested.strip().toUpperCase(Locale.ROOT);
		}

		// 1. 优先依据客户实际发出的消息内容判定语种（引用消息最优先，其次最近实质性入站消息）
		var sampleText = buildDetectionSample(quotedText, inboundMessagesOldestToNewest);
		if (StringUtils.hasText(sampleText)) {
			var detected = detectLanguageFromText(sampleText, clientLanguageCode);
			if (StringUtils.hasText(detected)) {
				return detected;
			}
		}

		// 2. 仅当会话中尚无实质性客户文本（如仅发送了 /start 或纯数字）时，再回退客户端界面语言
		var fromClient = mapClientLanguageCode(clientLanguageCode);
		if (StringUtils.hasText(fromClient)) {
			return fromClient;
		}
		return StringUtils.hasText(defaultLanguage) ? defaultLanguage.strip().toUpperCase(Locale.ROOT) : "EN";
	}

	static String detectLanguageFromText(String text, String clientLanguageCode) {
		if (!StringUtils.hasText(text)) {
			return null;
		}
		int kana = 0;
		int cjk = 0;
		int cyrillic = 0;
		int arabic = 0;
		int latin = 0;

		for (int i = 0; i < text.length(); ) {
			int cp = text.codePointAt(i);
			if ((cp >= 0x3040 && cp <= 0x309F) || (cp >= 0x30A0 && cp <= 0x30FF)) {
				kana++;
			}
			else if ((cp >= 0x4E00 && cp <= 0x9FFF) || (cp >= 0x3400 && cp <= 0x4DBF)) {
				cjk++;
			}
			else if (cp >= 0x0400 && cp <= 0x04FF) {
				cyrillic++;
			}
			else if ((cp >= 0x0600 && cp <= 0x06FF) || (cp >= 0x0750 && cp <= 0x077F) || (cp >= 0x08A0 && cp <= 0x08FF)) {
				arabic++;
			}
			else if ((cp >= 'A' && cp <= 'Z') || (cp >= 'a' && cp <= 'z') || (cp >= 0x00C0 && cp <= 0x024F)) {
				latin++;
			}
			i += Character.charCount(cp);
		}

		if (kana >= 1) {
			return "JA";
		}
		if (cyrillic >= 2 && cyrillic * 2 >= latin) {
			return "RU";
		}
		if (arabic >= 2 && arabic * 2 >= latin) {
			return "AR";
		}
		if ((cjk >= 2 && (latin == 0 || cjk * 3 >= latin)) || (cjk >= 1 && latin == 0)) {
			return "ZH";
		}
		if (latin > 0) {
			return detectLatinLanguage(text, clientLanguageCode);
		}
		return null;
	}

	private static String buildDetectionSample(String quotedText, List<String> inboundMessagesOldestToNewest) {
		if (isSubstantiveMessage(quotedText)) {
			return stripSystemPlaceholders(quotedText);
		}
		if (inboundMessagesOldestToNewest == null || inboundMessagesOldestToNewest.isEmpty()) {
			return "";
		}
		var recent = new ArrayList<String>();
		for (int i = inboundMessagesOldestToNewest.size() - 1; i >= 0 && recent.size() < 3; i--) {
			var candidate = inboundMessagesOldestToNewest.get(i);
			if (isSubstantiveMessage(candidate)) {
				var cleaned = stripSystemPlaceholders(candidate);
				recent.add(cleaned);
				// 如果最新一条实质性消息已包含明确语种信息且长度足够，直接以最新一条为准（支持客户中途切换语种）
				if (recent.size() == 1 && cleaned.length() >= 12) {
					return cleaned;
				}
			}
		}
		return String.join(" ", recent);
	}

	private static String detectLatinLanguage(String text, String clientLanguageCode) {
		var lower = text.toLowerCase(Locale.ROOT);
		int en = 0;
		int es = 0;
		int fr = 0;
		int de = 0;
		int pt = 0;

		if (lower.indexOf('¿') >= 0 || lower.indexOf('¡') >= 0 || lower.indexOf('ñ') >= 0) {
			es += 4;
		}
		if (lower.indexOf('ß') >= 0) {
			de += 4;
		}
		if (lower.indexOf('ä') >= 0 || lower.indexOf('ö') >= 0 || lower.indexOf('ü') >= 0) {
			de += 2;
		}
		if (lower.indexOf('ã') >= 0 || lower.indexOf('õ') >= 0) {
			pt += 4;
		}
		if (lower.indexOf('œ') >= 0 || lower.indexOf('ê') >= 0 || lower.indexOf('è') >= 0 || lower.indexOf('à') >= 0) {
			fr += 2;
		}

		for (var token : NON_LETTER_SPLIT.split(lower)) {
			if (token.isEmpty()) {
				continue;
			}
			if (EN_WORDS.contains(token)) en += 2;
			if (ES_WORDS.contains(token)) es += 2;
			if (FR_WORDS.contains(token)) fr += 2;
			if (DE_WORDS.contains(token)) de += 2;
			if (PT_WORDS.contains(token)) pt += 2;
		}

		var scores = Map.of("EN", en, "ES", es, "FR", fr, "DE", de, "PT", pt);
		int maxScore = scores.values().stream().mapToInt(Integer::intValue).max().orElse(0);

		var clientLang = mapClientLanguageCode(clientLanguageCode);
		var clientLatinLang = (clientLang != null && LATIN_LANGUAGES.contains(clientLang)) ? clientLang : null;

		if (maxScore == 0) {
			return clientLatinLang != null ? clientLatinLang : "EN";
		}

		var topLanguages = scores.entrySet().stream()
				.filter(entry -> entry.getValue() == maxScore)
				.map(Map.Entry::getKey)
				.toList();
		if (topLanguages.size() == 1) {
			return topLanguages.get(0);
		}
		if (clientLatinLang != null && topLanguages.contains(clientLatinLang)) {
			return clientLatinLang;
		}
		if (topLanguages.contains("EN")) {
			return "EN";
		}
		return topLanguages.get(0);
	}

	public static String mapClientLanguageCode(String clientLanguageCode) {
		if (!StringUtils.hasText(clientLanguageCode)) {
			return null;
		}
		var lower = clientLanguageCode.strip().toLowerCase(Locale.ROOT);
		if (lower.startsWith("zh")) return "ZH";
		if (lower.startsWith("en")) return "EN";
		if (lower.startsWith("ru")) return "RU";
		if (lower.startsWith("es")) return "ES";
		if (lower.startsWith("fr")) return "FR";
		if (lower.startsWith("de")) return "DE";
		if (lower.startsWith("ar")) return "AR";
		if (lower.startsWith("ja")) return "JA";
		if (lower.startsWith("pt")) return "PT";
		return null;
	}
}
