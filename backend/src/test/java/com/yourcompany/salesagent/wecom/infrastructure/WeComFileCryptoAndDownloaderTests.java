package com.yourcompany.salesagent.wecom.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

import org.junit.jupiter.api.Test;

import com.yourcompany.salesagent.wecom.application.WeComBotException;

class WeComFileCryptoAndDownloaderTests {

	@Test
	void decryptsAes256CbcWith16And32BytePkcs7PaddingAndUnpaddedBase64Key() {
		var rawKey = new byte[32];
		for (int i = 0; i < 32; i++) {
			rawKey[i] = (byte) (i + 1);
		}
		var unpaddedKey = Base64.getEncoder().withoutPadding().encodeToString(rawKey);
		assertThat(unpaddedKey).hasSize(43);

		var plain = "企业名称,联系人,电话\n和成科技,李明,13800001234\n".getBytes(StandardCharsets.UTF_8);

		var encrypted16 = WeComFileCrypto.encryptForTest(plain, unpaddedKey, 16);
		assertThat(WeComFileCrypto.decrypt(encrypted16, unpaddedKey)).isEqualTo(plain);

		var encrypted32 = WeComFileCrypto.encryptForTest(plain, unpaddedKey, 32);
		assertThat(WeComFileCrypto.decrypt(encrypted32, unpaddedKey)).isEqualTo(plain);
	}

	@Test
	void rejectsCorruptedPaddingAndNonHttpsUrl() {
		var rawKey = new byte[32];
		var key = Base64.getEncoder().encodeToString(rawKey);
		var badCipher = new byte[32];
		assertThatThrownBy(() -> WeComFileCrypto.decrypt(badCipher, key))
				.isInstanceOf(WeComBotException.class);

		assertThatThrownBy(() -> WeComFileDownloader.validateDownloadUri("http://example.com/a.pdf"))
				.isInstanceOf(WeComBotException.class)
				.hasMessageContaining("HTTPS");
	}

	@Test
	void parsesChineseRfc5987AndPlainFilenameFromDisposition() {
		var rfc5987 = "attachment; filename=\"fallback.pdf\"; filename*=UTF-8''%E4%BA%A7%E5%93%81%E6%8A%A5%E4%BB%B7%E6%94%BF%E7%AD%96.pdf";
		assertThat(WeComFileDownloader.resolveFilename(rfc5987, URI.create("https://wecom.local/dl"), null))
				.isEqualTo("产品报价政策.pdf");

		var plain = "attachment; filename=\"leads_2026.xlsx\"";
		assertThat(WeComFileDownloader.resolveFilename(plain, URI.create("https://wecom.local/dl"), null))
				.isEqualTo("leads_2026.xlsx");
	}
}
