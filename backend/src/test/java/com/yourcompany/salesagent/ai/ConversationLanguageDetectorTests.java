package com.yourcompany.salesagent.ai;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.yourcompany.salesagent.ai.application.ConversationLanguageDetector;

class ConversationLanguageDetectorTests {

	@Test
	void detectsEnglishInquiryEvenWhenTelegramClientLocaleIsChineseAndFollowedByCommands() {
		var inbound = List.of(
				"Hi, we need 500 pcs of 10kW hybrid inverters with CE cert for Hamburg port. What is your FOB Ningbo price and lead time?",
				"/start",
				"Hi, we need 500 pcs of 10kW hybrid inverters with CE cert for Hamburg port. What is your FOB Ningbo price and lead time?",
				"1",
				"/start");

		assertThat(ConversationLanguageDetector.resolveTargetLanguage("AUTO", null, inbound, "zh-hans", "EN"))
				.isEqualTo("EN");
		assertThat(ConversationLanguageDetector.extractLatestSubstantiveText(null, inbound))
				.startsWith("Hi, we need 500 pcs of 10kW hybrid inverters");
	}

	@Test
	void respectsExplicitRequestedLanguage() {
		var inbound = List.of("Hi, what is your MOQ and FOB price?");
		assertThat(ConversationLanguageDetector.resolveTargetLanguage("ZH", null, inbound, "en", "EN"))
				.isEqualTo("ZH");
		assertThat(ConversationLanguageDetector.resolveTargetLanguage("de", null, inbound, "zh-hans", "EN"))
				.isEqualTo("DE");
	}

	@Test
	void prioritizesQuotedMessageLanguageOverOlderMessages() {
		var inbound = List.of("Hi, we need 500 pcs of 10kW hybrid inverters.");
		assertThat(ConversationLanguageDetector.resolveTargetLanguage(
				"AUTO", "您好，这款 10kW 逆变器的交期和报价麻烦发我一下", inbound, "en", "EN"))
				.isEqualTo("ZH");
	}

	@Test
	void detectsNonLatinScriptsAccurately() {
		assertThat(ConversationLanguageDetector.resolveTargetLanguage(
				"AUTO", null, List.of("你好，我们需要500台10kW逆变器CE认证FOB宁波报价"), "en", "EN"))
				.isEqualTo("ZH");
		assertThat(ConversationLanguageDetector.resolveTargetLanguage(
				"AUTO", null, List.of("こんにちは、10kWインバーターの見積もりをお願いします。"), "en", "EN"))
				.isEqualTo("JA");
		assertThat(ConversationLanguageDetector.resolveTargetLanguage(
				"AUTO", null, List.of("Здравствуйте, какая цена FOB Нинбо за 500 штук?"), "en", "EN"))
				.isEqualTo("RU");
		assertThat(ConversationLanguageDetector.resolveTargetLanguage(
				"AUTO", null, List.of("مرحبا، نحتاج عرض سعر لـ 500 قطعة مع شهادة CE"), "en", "EN"))
				.isEqualTo("AR");
	}

	@Test
	void detectsEuropeanLatinLanguagesAccurately() {
		assertThat(ConversationLanguageDetector.resolveTargetLanguage(
				"AUTO", null, List.of("Hola, necesitamos cotización y precio FOB para 500 unidades, gracias."), "zh-hans", "EN"))
				.isEqualTo("ES");
		assertThat(ConversationLanguageDetector.resolveTargetLanguage(
				"AUTO", null, List.of("Bonjour, pouvez-vous nous envoyer un devis et le délai de livraison ? Merci."), "zh-hans", "EN"))
				.isEqualTo("FR");
		assertThat(ConversationLanguageDetector.resolveTargetLanguage(
				"AUTO", null, List.of("Hallo, wir benötigen ein Angebot und die Lieferzeit für 500 Stück, danke."), "zh-hans", "EN"))
				.isEqualTo("DE");
		assertThat(ConversationLanguageDetector.resolveTargetLanguage(
				"AUTO", null, List.of("Olá, precisamos de orçamento e prazo de entrega para 500 unidades, obrigado."), "zh-hans", "EN"))
				.isEqualTo("PT");
	}

	@Test
	void doesNotFallBackToChineseForShortLatinTextWhenClientIsChinese() {
		assertThat(ConversationLanguageDetector.resolveTargetLanguage(
				"AUTO", null, List.of("10kW FOB?"), "zh-hans", "EN"))
				.isEqualTo("EN");
		assertThat(ConversationLanguageDetector.resolveTargetLanguage(
				"AUTO", null, List.of("10kW FOB?"), "de", "EN"))
				.isEqualTo("DE");
	}

	@Test
	void fallsBackToClientLocaleOnlyWhenNoSubstantiveMessagesExist() {
		assertThat(ConversationLanguageDetector.resolveTargetLanguage(
				"AUTO", null, List.of("/start", "1", "???"), "zh-hans", "EN"))
				.isEqualTo("ZH");
		assertThat(ConversationLanguageDetector.resolveTargetLanguage(
				"AUTO", null, List.of("/start"), null, "EN"))
				.isEqualTo("EN");
	}

	@Test
	void ignoresSystemChineseStickerAndMediaPlaceholdersAfterEnglishInquiry() {
		var inbound = List.of(
				"Send the quotation and the full certificate package by [date]. 500 units is a single project order.",
				"🗿 [贴纸表情]",
				"🖼️ [收到一张图片]",
				"[收到文件: spec.pdf]");

		assertThat(ConversationLanguageDetector.resolveTargetLanguage("AUTO", null, inbound, "zh-hans", "EN"))
				.isEqualTo("EN");
		assertThat(ConversationLanguageDetector.extractLatestSubstantiveText(null, inbound))
				.startsWith("Send the quotation and the full certificate package");
	}

	@Test
	void detectsLanguageFromRealCaptionAfterMediaPlaceholder() {
		assertThat(ConversationLanguageDetector.resolveTargetLanguage(
				"AUTO", null, List.of("[图片] Please send FOB Ningbo quote for 500 pcs"), "zh-hans", "EN"))
				.isEqualTo("EN");
		assertThat(ConversationLanguageDetector.resolveTargetLanguage(
				"AUTO", null, List.of("[图片] 麻烦发一下这个型号的阶梯报价和交期"), "en", "EN"))
				.isEqualTo("ZH");
	}
}
