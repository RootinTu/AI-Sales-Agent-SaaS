package com.yourcompany.salesagent.ai;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.yourcompany.salesagent.ai.application.DraftReplySanitizer;

class DraftReplySanitizerTests {

	@Test
	void preservesCleanConversationalReplies() {
		var reply = "Hi Alex, thanks for reaching out! Could you share your target quantity and destination port?";
		assertThat(DraftReplySanitizer.sanitize(reply)).isEqualTo(reply);
	}

	@Test
	void stripsCodeFenceLeadingLabelsAndWrappingQuotes() {
		var raw = """
				```text
				### 建议回复
				回复正文：
				"您好，关于您咨询的型号，目前标准交期为 7-10 个工作日，方便告知预计采购数量吗？"
				```
				""";
		assertThat(DraftReplySanitizer.sanitize(raw))
				.isEqualTo("您好，关于您咨询的型号，目前标准交期为 7-10 个工作日，方便告知预计采购数量吗？");
	}

	@Test
	void stripsEnglishBoldDraftPrefixAndKeepsInternalQuotes() {
		var raw = "**Suggested Reply:**\nHi, regarding \"Model X\", our MOQ is 50 units and lead time is 10 days.";
		assertThat(DraftReplySanitizer.sanitize(raw))
				.isEqualTo("Hi, regarding \"Model X\", our MOQ is 50 units and lead time is 10 days.");
	}

	@Test
	void doesNotStripSeparateQuotedSegments() {
		var raw = "\"Model A\" and \"Model B\" are both in stock.";
		assertThat(DraftReplySanitizer.sanitize(raw)).isEqualTo(raw);
	}
}
