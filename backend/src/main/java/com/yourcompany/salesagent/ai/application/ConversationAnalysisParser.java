package com.yourcompany.salesagent.ai.application;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.springframework.util.StringUtils;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 解析 ai-service `/v1/chat/analyze` 返回的统一聊天分析 JSON，
 * 兼容标准 `ANALYSIS_SYSTEM_PROMPT` 字段（needs / painPoints / budgetSignal / timelineSignal /
 * decisionMakerSignal / suggestedNextAction / recommendedActions）与即时客服字段（keySignals / nextAction / suggestedLanguage）。
 */
public final class ConversationAnalysisParser {

	private static final Set<String> SUPPORTED_LANGUAGES = Set.of("EN", "ZH", "JA", "RU", "ES", "FR", "DE", "AR", "PT");

	private ConversationAnalysisParser() {
	}

	public static ParsedAnalysis parse(
			ObjectMapper objectMapper,
			String rawContent,
			String fallbackLang,
			String defaultNextAction,
			String fallbackNextAction) {
		var cleaned = stripCodeFence(rawContent);
		var safeFallbackLang = StringUtils.hasText(fallbackLang) ? fallbackLang.strip().toUpperCase(Locale.ROOT) : "EN";
		try {
			JsonNode node = objectMapper.readTree(cleaned);
			if (node != null && node.isObject()) {
				var summary = trimToNull(node.path("summary").asString(null));
				var sentiment = normalizeUpper(node.path("sentiment").asString(null), "NEUTRAL");
				var intentLevel = normalizeUpper(node.path("intentLevel").asString(null), "MEDIUM");

				var nextAction = firstNonBlank(
						trimToNull(node.path("nextAction").asString(null)),
						trimToNull(node.path("suggestedNextAction").asString(null)),
						firstItem(readStringList(node.path("recommendedActions"))));

				var keySignals = extractKeySignals(node);
				var risks = readStringList(node.path("risks"));
				if (risks.isEmpty()) {
					risks = readStringList(node.path("objections"));
				}

				var rawSuggestedLang = trimToNull(node.path("suggestedLanguage").asString(null));
				var suggestedLang = rawSuggestedLang != null
						&& SUPPORTED_LANGUAGES.contains(rawSuggestedLang.toUpperCase(Locale.ROOT))
						? rawSuggestedLang.toUpperCase(Locale.ROOT)
						: safeFallbackLang;

				return new ParsedAnalysis(
						summary != null ? summary : truncate(rawContent, 1200),
						sentiment,
						intentLevel,
						keySignals,
						risks,
						nextAction != null ? nextAction : defaultNextAction,
						suggestedLang);
			}
		}
		catch (Exception ignored) {
			// 模型返回自然语言时兜底为可读摘要
		}
		return new ParsedAnalysis(
				truncate(rawContent, 1200),
				"NEUTRAL",
				"MEDIUM",
				List.of(),
				List.of(),
				fallbackNextAction,
				safeFallbackLang);
	}

	private static List<String> extractKeySignals(JsonNode node) {
		var signals = new LinkedHashSet<>(readStringList(node.path("keySignals")));
		if (!signals.isEmpty()) {
			return List.copyOf(signals);
		}
		addPrefixed(signals, "预算：", node.path("budgetSignal").asString(null));
		addPrefixed(signals, "交期/时间：", node.path("timelineSignal").asString(null));
		addPrefixed(signals, "决策人：", node.path("decisionMakerSignal").asString(null));
		signals.addAll(readStringList(node.path("needs")));
		for (var pain : readStringList(node.path("painPoints"))) {
			addPrefixed(signals, "痛点：", pain);
		}
		for (var objection : readStringList(node.path("objections"))) {
			addPrefixed(signals, "顾虑：", objection);
		}
		if (signals.size() <= 8) {
			return List.copyOf(signals);
		}
		return new ArrayList<>(signals).subList(0, 8);
	}

	private static void addPrefixed(Set<String> target, String prefix, String rawValue) {
		var value = trimToNull(rawValue);
		if (value == null) {
			return;
		}
		if (value.startsWith(prefix)) {
			target.add(value);
		}
		else {
			target.add(prefix + value);
		}
	}

	private static List<String> readStringList(JsonNode node) {
		var result = new ArrayList<String>();
		if (node != null && node.isArray()) {
			for (var item : node) {
				var text = trimToNull(item.asString(null));
				if (text != null) {
					result.add(text);
				}
			}
		}
		return result;
	}

	private static String firstItem(List<String> list) {
		return list.isEmpty() ? null : list.get(0);
	}

	private static String firstNonBlank(String... values) {
		for (var value : values) {
			if (StringUtils.hasText(value)) {
				return value.strip();
			}
		}
		return null;
	}

	private static String normalizeUpper(String raw, String fallback) {
		var clean = trimToNull(raw);
		return clean != null ? clean.toUpperCase(Locale.ROOT) : fallback;
	}

	private static String stripCodeFence(String text) {
		if (!StringUtils.hasText(text)) {
			return "";
		}
		var trimmed = text.strip();
		if (trimmed.startsWith("```")) {
			var firstNewline = trimmed.indexOf('\n');
			if (firstNewline > 0) {
				trimmed = trimmed.substring(firstNewline + 1);
			}
			if (trimmed.endsWith("```")) {
				trimmed = trimmed.substring(0, trimmed.length() - 3);
			}
		}
		return trimmed.strip();
	}

	private static String trimToNull(String value) {
		return StringUtils.hasText(value) ? value.strip() : null;
	}

	private static String truncate(String value, int maxLength) {
		if (!StringUtils.hasText(value)) {
			return "";
		}
		var clean = value.strip();
		return clean.length() <= maxLength ? clean : clean.substring(0, maxLength);
	}

	public record ParsedAnalysis(
			String summary,
			String sentiment,
			String intentLevel,
			List<String> keySignals,
			List<String> risks,
			String nextAction,
			String suggestedLanguage) {
	}
}
