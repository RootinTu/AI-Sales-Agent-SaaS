package com.yourcompany.salesagent.ai;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.yourcompany.salesagent.ai.application.InteractionSyncFilter;

class InteractionSyncFilterTests {

	@Test
	void filtersBotCommandsStickersPureEmojisAndAutoWelcomeMessages() {
		assertThat(InteractionSyncFilter.shouldRecordAsInteraction("INBOUND", "TEXT", "/start", null)).isFalse();
		assertThat(InteractionSyncFilter.shouldRecordAsInteraction("INBOUND", "TEXT", "/help@sales_bot", null)).isFalse();
		assertThat(InteractionSyncFilter.shouldRecordAsInteraction("INBOUND", "STICKER", "🗿 [贴纸表情]", null)).isFalse();
		assertThat(InteractionSyncFilter.shouldRecordAsInteraction("INBOUND", "STICKER", "😊 [收到一个表情包]", null)).isFalse();
		assertThat(InteractionSyncFilter.shouldRecordAsInteraction("INBOUND", "TEXT", "👍😂😂", null)).isFalse();
		assertThat(InteractionSyncFilter.shouldRecordAsInteraction("INBOUND", "TEXT", "???", null)).isFalse();
		// 自动欢迎语（OUTBOUND 且无人工发送人）不污染客户跟进记录
		assertThat(InteractionSyncFilter.shouldRecordAsInteraction(
				"OUTBOUND", "TEXT", "Hello! Thanks for reaching out.", null)).isFalse();
	}

	@Test
	void retainsRealTextRepliesAndBusinessAttachments() {
		var memberId = UUID.randomUUID();
		assertThat(InteractionSyncFilter.shouldRecordAsInteraction(
				"INBOUND", "TEXT", "Hi, we need 500 pcs of 10kW hybrid inverters.", null)).isTrue();
		assertThat(InteractionSyncFilter.shouldRecordAsInteraction(
				"OUTBOUND", "TEXT", "Sure, here is our FOB Ningbo quotation.", memberId)).isTrue();
		assertThat(InteractionSyncFilter.shouldRecordAsInteraction(
				"INBOUND", "DOCUMENT", "[收到文件: rfq.pdf]", null)).isTrue();
		assertThat(InteractionSyncFilter.shouldRecordAsInteraction(
				"INBOUND", "PHOTO", "[收到一张图片]", null)).isTrue();
		assertThat(InteractionSyncFilter.shouldRecordAsInteraction(
				"INBOUND", "VOICE", "[收到一段语音消息]", null)).isTrue();
	}
}
