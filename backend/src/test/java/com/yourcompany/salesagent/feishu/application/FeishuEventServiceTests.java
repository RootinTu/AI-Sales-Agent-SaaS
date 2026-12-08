package com.yourcompany.salesagent.feishu.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import com.yourcompany.salesagent.feishu.infrastructure.FeishuBotAccountRow;
import com.yourcompany.salesagent.feishu.infrastructure.FeishuBotClient;
import com.yourcompany.salesagent.feishu.infrastructure.FeishuConversationRow;
import com.yourcompany.salesagent.feishu.infrastructure.FeishuMapper;
import com.yourcompany.salesagent.feishu.infrastructure.FeishuMessageRow;
import com.yourcompany.salesagent.shared.security.SecretCipher;

import tools.jackson.databind.ObjectMapper;

class FeishuEventServiceTests {

	private FeishuMapper mapper;
	private FeishuBotClient botClient;
	private SecretCipher secretCipher;
	private ObjectMapper objectMapper;
	private FeishuEventService service;
	private UUID orgId;
	private UUID memberId;

	@BeforeEach
	void setUp() {
		mapper = mock(FeishuMapper.class);
		botClient = mock(FeishuBotClient.class);
		secretCipher = mock(SecretCipher.class);
		objectMapper = new ObjectMapper();
		var txManager = mock(PlatformTransactionManager.class);
		when(txManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
		var clock = Clock.fixed(Instant.parse("2026-12-07T02:00:00Z"), ZoneOffset.UTC);
		service = new FeishuEventService(mapper, botClient, secretCipher, objectMapper, txManager, clock);
		orgId = UUID.randomUUID();
		memberId = UUID.randomUUID();
	}

	@Test
	void urlVerificationReturnsChallengeAndRejectsInvalidToken() {
		var account = enabledAccount();
		when(mapper.selectAccountByWebhookKey(memberId)).thenReturn(account);

		var validBody = "{\"type\":\"url_verification\",\"token\":\"verify-tok\",\"challenge\":\"ch-12345\"}";
		var result = service.handleCallback(memberId, null, null, null, validBody);
		assertThat(result).containsEntry("challenge", "ch-12345");

		var invalidBody = "{\"type\":\"url_verification\",\"token\":\"wrong-tok\",\"challenge\":\"ch-12345\"}";
		assertThatThrownBy(() -> service.handleCallback(memberId, null, null, null, invalidBody))
				.isInstanceOf(AccessDeniedException.class);
	}

	@Test
	void encryptedCallbackDecryptsAndVerifiesSignature() throws Exception {
		var account = enabledAccount();
		account.setEncryptedEncryptKey("v1.enc-key");
		when(mapper.selectAccountByWebhookKey(memberId)).thenReturn(account);
		when(secretCipher.decrypt(orgId, "v1.enc-key")).thenReturn("my-feishu-encrypt-key");

		var plainJson = "{\"type\":\"url_verification\",\"token\":\"verify-tok\",\"challenge\":\"enc-ch-999\"}";
		var encryptedBase64 = encryptFeishu("my-feishu-encrypt-key", plainJson);
		var rawBody = "{\"encrypt\":\"" + encryptedBase64 + "\"}";
		var timestamp = "1796610000";
		var nonce = "nonce-42";
		var sig = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
				.digest((timestamp + nonce + "my-feishu-encrypt-key" + rawBody).getBytes(StandardCharsets.UTF_8)));

		var result = service.handleCallback(memberId, timestamp, nonce, sig, rawBody);
		assertThat(result).containsEntry("challenge", "enc-ch-999");

		assertThatThrownBy(() -> service.handleCallback(memberId, timestamp, nonce, "bad-sig", rawBody))
				.isInstanceOf(AccessDeniedException.class);
	}

	@Test
	void groupMessageStripsBotMentionCapturesGroupNameAndReplyTarget() {
		var account = enabledAccount();
		when(mapper.selectAccountByWebhookKey(memberId)).thenReturn(account);
		when(mapper.selectConversationByChatId(orgId, memberId, "oc_group_888")).thenReturn(null);
		when(mapper.insertMessageIfAbsent(any(FeishuMessageRow.class))).thenReturn(1);
		when(secretCipher.decrypt(orgId, "v1.app-secret")).thenReturn("plain-secret");
		when(botClient.getChatMemberNameBestEffort(
				"https://open.feishu.cn", "cli_app_1", "plain-secret", "oc_group_888", "ou_buyer_1"))
				.thenReturn("赵明远");
		when(botClient.getChatNameBestEffort("https://open.feishu.cn", "cli_app_1", "plain-secret", "oc_group_888"))
				.thenReturn("星辰新能源采购群");

		var rawBody = """
				{
				  "schema": "2.0",
				  "header": {
				    "event_id": "evt_1",
				    "event_type": "im.message.receive_v1",
				    "token": "verify-tok"
				  },
				  "event": {
				    "sender": {
				      "sender_type": "user",
				      "sender_id": { "open_id": "ou_buyer_1" }
				    },
				    "message": {
				      "message_id": "om_msg_102",
				      "parent_id": "om_msg_101",
				      "chat_id": "oc_group_888",
				      "chat_type": "group",
				      "create_time": "1796610000000",
				      "message_type": "text",
				      "content": "{\\"text\\":\\"@_user_1 请问20套含税报价多少？\\"}",
				      "mentions": [
				        { "key": "@_user_1", "id": { "open_id": "ou_bot_self" }, "name": "AI 销售客服" }
				      ]
				    }
				  }
				}
				""";

		var resp = service.handleCallback(memberId, null, null, null, rawBody);
		assertThat(resp).containsEntry("code", 0);

		var convCaptor = ArgumentCaptor.forClass(FeishuConversationRow.class);
		verify(mapper).insertConversation(convCaptor.capture());
		assertThat(convCaptor.getValue().getOwnerMemberId()).isEqualTo(memberId);
		assertThat(convCaptor.getValue().getChatType()).isEqualTo("GROUP");
		assertThat(convCaptor.getValue().getDisplayName()).isEqualTo("星辰新能源采购群");
		assertThat(convCaptor.getValue().getLastMessagePreview()).isEqualTo("赵明远: 请问20套含税报价多少？");

		var msgCaptor = ArgumentCaptor.forClass(FeishuMessageRow.class);
		verify(mapper).insertMessageIfAbsent(msgCaptor.capture());
		assertThat(msgCaptor.getValue().getBodyText()).isEqualTo("请问20套含税报价多少？");
		assertThat(msgCaptor.getValue().getSenderDisplayName()).isEqualTo("赵明远");
		assertThat(msgCaptor.getValue().getReplyToFeishuMessageId()).isEqualTo("om_msg_101");
		verify(mapper).updateLastEvent(eq(orgId), eq(memberId), any(Instant.class), eq(null));
	}

	@Test
	void duplicateFeishuMessageIsIgnoredIdempotently() {
		var account = enabledAccount();
		var existing = new FeishuConversationRow();
		existing.setId(UUID.randomUUID());
		existing.setOrganizationId(orgId);
		existing.setOwnerMemberId(memberId);
		existing.setChatId("oc_p2p_1");
		existing.setDisplayName("林婉清");
		when(mapper.selectAccountByWebhookKey(memberId)).thenReturn(account);
		when(mapper.selectConversationByChatId(orgId, memberId, "oc_p2p_1")).thenReturn(existing);
		when(mapper.insertMessageIfAbsent(any(FeishuMessageRow.class))).thenReturn(0);
		when(secretCipher.decrypt(orgId, "v1.app-secret")).thenReturn("plain-secret");

		var rawBody = """
				{
				  "schema": "2.0",
				  "header": { "event_type": "im.message.receive_v1", "token": "verify-tok" },
				  "event": {
				    "sender": { "sender_type": "user", "sender_id": { "open_id": "ou_1" } },
				    "message": {
				      "message_id": "om_dup_1",
				      "chat_id": "oc_p2p_1",
				      "chat_type": "p2p",
				      "message_type": "text",
				      "content": "{\\"text\\":\\"你好\\"}"
				    }
				  }
				}
				""";

		service.handleCallback(memberId, null, null, null, rawBody);
		verify(mapper, never()).updateConversationInbound(any(), any(), any(), any(), any(), any(), any(), any());
	}

	@Test
	void linkedConversationWritesCustomerInteraction() {
		var account = enabledAccount();
		var customerId = UUID.randomUUID();
		var existing = new FeishuConversationRow();
		existing.setId(UUID.randomUUID());
		existing.setOrganizationId(orgId);
		existing.setOwnerMemberId(memberId);
		existing.setChatId("oc_p2p_2");
		existing.setDisplayName("林婉清");
		existing.setCustomerId(customerId);
		when(mapper.selectAccountByWebhookKey(memberId)).thenReturn(account);
		when(mapper.selectConversationByChatId(orgId, memberId, "oc_p2p_2")).thenReturn(existing);
		when(mapper.insertMessageIfAbsent(any(FeishuMessageRow.class))).thenReturn(1);
		when(secretCipher.decrypt(orgId, "v1.app-secret")).thenReturn("plain-secret");
		when(botClient.getUserNameBestEffort(anyString(), anyString(), anyString(), eq("ou_lin"))).thenReturn("林婉清");
		when(mapper.insertInteraction(any(), eq(orgId), eq(customerId), eq("INBOUND"), anyString(),
				eq("请发一下最新报价单"), anyString(), eq("fs:oc_p2p_2:om_200"), any(), any())).thenReturn(1);

		var rawBody = """
				{
				  "schema": "2.0",
				  "header": { "event_type": "im.message.receive_v1", "token": "verify-tok" },
				  "event": {
				    "sender": { "sender_type": "user", "sender_id": { "open_id": "ou_lin" } },
				    "message": {
				      "message_id": "om_200",
				      "chat_id": "oc_p2p_2",
				      "chat_type": "p2p",
				      "message_type": "text",
				      "content": "{\\"text\\":\\"请发一下最新报价单\\"}"
				    }
				  }
				}
				""";

		service.handleCallback(memberId, null, null, null, rawBody);
		verify(mapper).insertInteraction(any(), eq(orgId), eq(customerId), eq("INBOUND"), anyString(),
				eq("请发一下最新报价单"), anyString(), eq("fs:oc_p2p_2:om_200"), any(), any());
		verify(mapper).touchCustomerLastInteraction(eq(orgId), eq(customerId), any(), any());
	}

	private FeishuBotAccountRow enabledAccount() {
		var account = new FeishuBotAccountRow();
		account.setOrganizationId(orgId);
		account.setMemberId(memberId);
		account.setAppId("cli_app_1");
		account.setEncryptedAppSecret("v1.app-secret");
		account.setVerificationToken("verify-tok");
		account.setApiBaseUrl("https://open.feishu.cn");
		account.setBotOpenId("ou_bot_self");
		account.setBotName("AI 销售客服");
		account.setEnabled(true);
		return account;
	}

	private static String encryptFeishu(String encryptKey, String plaintext) throws Exception {
		var keyBytes = MessageDigest.getInstance("SHA-256").digest(encryptKey.getBytes(StandardCharsets.UTF_8));
		var iv = new byte[16];
		for (int i = 0; i < 16; i++) iv[i] = (byte) (i + 1);
		var cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
		cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(keyBytes, "AES"), new IvParameterSpec(iv));
		var cipherBytes = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
		var combined = new byte[16 + cipherBytes.length];
		System.arraycopy(iv, 0, combined, 0, 16);
		System.arraycopy(cipherBytes, 0, combined, 16, cipherBytes.length);
		return Base64.getEncoder().encodeToString(combined);
	}
}
