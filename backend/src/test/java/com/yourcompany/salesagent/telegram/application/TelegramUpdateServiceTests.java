package com.yourcompany.salesagent.telegram.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import com.yourcompany.salesagent.customerservice.application.CustomerServiceEventHub;
import com.yourcompany.salesagent.shared.security.SecretCipher;
import com.yourcompany.salesagent.telegram.infrastructure.TelegramBotAccountRow;
import com.yourcompany.salesagent.telegram.infrastructure.TelegramBotClient;
import com.yourcompany.salesagent.telegram.infrastructure.TelegramConversationRow;
import com.yourcompany.salesagent.telegram.infrastructure.TelegramMapper;
import com.yourcompany.salesagent.telegram.infrastructure.TelegramMessageRow;

import tools.jackson.databind.ObjectMapper;

class TelegramUpdateServiceTests {

	private TelegramMapper mapper;
	private TelegramBotClient botClient;
	private SecretCipher secretCipher;
	private ObjectMapper objectMapper;
	private TelegramUpdateService service;
	private UUID orgId;
	private UUID memberId;

	@BeforeEach
	void setUp() {
		mapper = mock(TelegramMapper.class);
		botClient = mock(TelegramBotClient.class);
		secretCipher = mock(SecretCipher.class);
		objectMapper = new ObjectMapper();
		var txManager = mock(PlatformTransactionManager.class);
		when(txManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
		var clock = Clock.fixed(Instant.parse("2026-12-04T08:00:00Z"), ZoneOffset.UTC);
		service = new TelegramUpdateService(mapper, botClient, secretCipher, txManager, clock);
		orgId = UUID.randomUUID();
		memberId = UUID.randomUUID();
	}

	@Test
	void webhookRejectsInvalidSecretToken() throws Exception {
		var account = enabledAccount();
		when(mapper.selectAccountByWebhookKey(memberId)).thenReturn(account);
		var payload = objectMapper.readTree("{\"update_id\":10}");

		assertThatThrownBy(() -> service.handleWebhook(memberId, "wrong-secret", payload))
				.isInstanceOf(AccessDeniedException.class);
		verify(mapper, never()).insertConversation(any());
	}

	@Test
	void webhookIngestsStartMessageAndSendsWelcomeAutoReply() throws Exception {
		var account = enabledAccount();
		when(mapper.selectAccountByWebhookKey(memberId)).thenReturn(account);
		when(mapper.selectConversationByChatId(orgId, memberId, "619820411")).thenReturn(null);
		when(mapper.insertMessageIfAbsent(any(TelegramMessageRow.class))).thenReturn(1);
		when(secretCipher.decrypt(orgId, "v1.encrypted")).thenReturn("123456:PLAIN-TOKEN");
		when(botClient.sendMessage("https://api.telegram.org", "123456:PLAIN-TOKEN", "619820411", "Welcome buyer!"))
				.thenReturn(888L);

		var update = objectMapper.readTree("""
				{
				  "update_id": 501,
				  "message": {
				    "message_id": 101,
				    "date": 1796371200,
				    "from": {
				      "id": 619820411,
				      "is_bot": false,
				      "first_name": "Marcus",
				      "last_name": "Weber",
				      "username": "marcus_solar_de",
				      "language_code": "de"
				    },
				    "chat": {
				      "id": 619820411,
				      "type": "private"
				    },
				    "text": "/start"
				  }
				}
				""");

		service.handleWebhook(memberId, "valid-secret", update);

		var convCaptor = ArgumentCaptor.forClass(TelegramConversationRow.class);
		verify(mapper).insertConversation(convCaptor.capture());
		assertThat(convCaptor.getValue().getOwnerMemberId()).isEqualTo(memberId);
		assertThat(convCaptor.getValue().getDisplayName()).isEqualTo("Marcus Weber");
		assertThat(convCaptor.getValue().getUsername()).isEqualTo("marcus_solar_de");
		assertThat(convCaptor.getValue().getLanguageCode()).isEqualTo("de");
		assertThat(convCaptor.getValue().getStatus()).isEqualTo("UNMATCHED");

		verify(botClient).sendMessage("https://api.telegram.org", "123456:PLAIN-TOKEN", "619820411", "Welcome buyer!");
		verify(mapper).insertOutboundMessage(any(TelegramMessageRow.class));
		verify(mapper).touchConversationAfterAutoWelcome(eq(orgId), any(UUID.class), any(Instant.class), any(Instant.class));
		verify(mapper, never()).updateConversationOutbound(any(), any(), any(), any(), any(), any());
		verify(mapper).updateSyncCursor(eq(orgId), eq(memberId), eq(501L), any(Instant.class), eq(null));
	}

	@Test
	void repeatedStartOnExistingConversationDoesNotResendWelcomeOrClearUnread() throws Exception {
		var account = enabledAccount();
		var existingConv = new TelegramConversationRow();
		existingConv.setId(UUID.randomUUID());
		existingConv.setOrganizationId(orgId);
		existingConv.setOwnerMemberId(memberId);
		existingConv.setChatId("619820411");
		existingConv.setDisplayName("Marcus Weber");
		when(mapper.selectAccountByWebhookKey(memberId)).thenReturn(account);
		when(mapper.selectConversationByChatId(orgId, memberId, "619820411")).thenReturn(existingConv);
		when(mapper.insertMessageIfAbsent(any(TelegramMessageRow.class))).thenReturn(1);

		var update = objectMapper.readTree("""
				{
				  "update_id": 509,
				  "message": {
				    "message_id": 199,
				    "date": 1796371500,
				    "from": { "id": 619820411, "is_bot": false, "first_name": "Marcus" },
				    "chat": { "id": 619820411, "type": "private" },
				    "text": "/start"
				  }
				}
				""");

		service.handleWebhook(memberId, "valid-secret", update);

		verify(botClient, never()).sendMessage(anyString(), anyString(), anyString(), anyString());
		verify(mapper, never()).updateConversationOutbound(any(), any(), any(), any(), any(), any());
	}

	@Test
	void inboundMessageForCrossTeamClaimedConversationRoutesToClaimedOrg() throws Exception {
		var account = enabledAccount();
		var orgB = UUID.randomUUID();
		var memberB = UUID.randomUUID();
		var convId = UUID.randomUUID();
		var customerB = UUID.randomUUID();
		var claimedConv = new TelegramConversationRow();
		claimedConv.setId(convId);
		claimedConv.setOrganizationId(orgB);
		claimedConv.setOwnerMemberId(memberB);
		claimedConv.setChatId("8709718777");
		claimedConv.setDisplayName("Ri Tu");
		claimedConv.setCustomerId(customerB);
		when(mapper.selectAccountByWebhookKey(memberId)).thenReturn(account);
		when(mapper.selectConversationByChatId(orgId, memberId, "8709718777")).thenReturn(claimedConv);
		when(mapper.insertMessageIfAbsent(any(TelegramMessageRow.class))).thenReturn(1);
		when(mapper.insertInteraction(any(), eq(orgB), eq(customerB), eq("INBOUND"), anyString(), anyString(),
				anyString(), eq("tg:8709718777:401"), any(), any())).thenReturn(1);

		var update = objectMapper.readTree("""
				{
				  "update_id": 510,
				  "message": {
				    "message_id": 401,
				    "date": 1796371600,
				    "from": { "id": 8709718777, "is_bot": false, "first_name": "Ri", "last_name": "Tu" },
				    "chat": { "id": 8709718777, "type": "private" },
				    "text": "Following up on the VDE certificate package."
				  }
				}
				""");

		service.handleWebhook(memberId, "valid-secret", update);

		var msgCaptor = ArgumentCaptor.forClass(TelegramMessageRow.class);
		verify(mapper).insertMessageIfAbsent(msgCaptor.capture());
		assertThat(msgCaptor.getValue().getOrganizationId()).isEqualTo(orgB);
		verify(mapper).insertInteraction(any(), eq(orgB), eq(customerB), eq("INBOUND"), anyString(),
				eq("Following up on the VDE certificate package."), anyString(), eq("tg:8709718777:401"), any(), any());
	}

	@Test
	void linkedConversationSkipsInteractionForStickersAndBotCommands() throws Exception {
		var account = enabledAccount();
		var convId = UUID.randomUUID();
		var customerId = UUID.randomUUID();
		var existingConv = new TelegramConversationRow();
		existingConv.setId(convId);
		existingConv.setOrganizationId(orgId);
		existingConv.setOwnerMemberId(memberId);
		existingConv.setChatId("8709718777");
		existingConv.setDisplayName("Ri Tu");
		existingConv.setCustomerId(customerId);
		when(mapper.selectAccountByWebhookKey(memberId)).thenReturn(account);
		when(mapper.selectConversationByChatId(orgId, memberId, "8709718777")).thenReturn(existingConv);
		when(mapper.insertMessageIfAbsent(any(TelegramMessageRow.class))).thenReturn(1);

		var stickerUpdate = objectMapper.readTree("""
				{
				  "update_id": 511,
				  "message": {
				    "message_id": 402,
				    "date": 1796371700,
				    "from": { "id": 8709718777, "is_bot": false, "first_name": "Ri" },
				    "chat": { "id": 8709718777, "type": "private" },
				    "sticker": { "emoji": "🗿" }
				  }
				}
				""");
		var startUpdate = objectMapper.readTree("""
				{
				  "update_id": 512,
				  "message": {
				    "message_id": 403,
				    "date": 1796371760,
				    "from": { "id": 8709718777, "is_bot": false, "first_name": "Ri" },
				    "chat": { "id": 8709718777, "type": "private" },
				    "text": "/start"
				  }
				}
				""");

		service.handleWebhook(memberId, "valid-secret", stickerUpdate);
		service.handleWebhook(memberId, "valid-secret", startUpdate);

		verify(mapper, never()).insertInteraction(
				any(), any(), any(), anyString(), anyString(), anyString(), anyString(), anyString(), any(), any());
	}

	@Test
	void inboundMessagePublishesRealtimeSseEventToAccountOwnerUser() throws Exception {
		var eventHub = mock(CustomerServiceEventHub.class);
		var txManager = mock(PlatformTransactionManager.class);
		when(txManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
		var clock = Clock.fixed(Instant.parse("2026-12-04T08:00:00Z"), ZoneOffset.UTC);
		var sseService = new TelegramUpdateService(mapper, botClient, secretCipher, txManager, clock, eventHub);

		var userId = UUID.randomUUID();
		var account = enabledAccount();
		account.setUserId(userId);
		when(mapper.selectAccountByWebhookKey(memberId)).thenReturn(account);
		when(mapper.selectConversationByChatId(orgId, memberId, "8709718777")).thenReturn(null);
		when(mapper.insertMessageIfAbsent(any(TelegramMessageRow.class))).thenReturn(1);

		var update = objectMapper.readTree("""
				{
				  "update_id": 601,
				  "message": {
				    "message_id": 701,
				    "date": 1796371800,
				    "from": { "id": 8709718777, "is_bot": false, "first_name": "Ri" },
				    "chat": { "id": 8709718777, "type": "private" },
				    "text": "Hi, please send quotation."
				  }
				}
				""");

		sseService.handleWebhook(memberId, "valid-secret", update);

		verify(eventHub).publish(eq(userId), eq("TELEGRAM"), any(UUID.class), eq("INBOUND_MESSAGE"));
	}

	@Test
	void duplicateTelegramMessageIsIgnoredIdempotently() throws Exception {
		var account = enabledAccount();
		var existingConv = new TelegramConversationRow();
		existingConv.setId(UUID.randomUUID());
		existingConv.setOrganizationId(orgId);
		existingConv.setOwnerMemberId(memberId);
		existingConv.setChatId("619820411");
		existingConv.setDisplayName("Marcus Weber");
		when(mapper.selectAccountByWebhookKey(memberId)).thenReturn(account);
		when(mapper.selectConversationByChatId(orgId, memberId, "619820411")).thenReturn(existingConv);
		when(mapper.insertMessageIfAbsent(any(TelegramMessageRow.class))).thenReturn(0);

		var update = objectMapper.readTree("""
				{
				  "update_id": 502,
				  "message": {
				    "message_id": 101,
				    "date": 1796371200,
				    "from": { "id": 619820411, "is_bot": false, "first_name": "Marcus" },
				    "chat": { "id": 619820411, "type": "private" },
				    "text": "/start"
				  }
				}
				""");

		service.handleWebhook(memberId, "valid-secret", update);

		verify(mapper, never()).updateConversationInbound(
				any(), any(), any(), any(), any(), any(), any(), any(), any(), any());
		verify(botClient, never()).sendMessage(anyString(), anyString(), anyString(), anyString());
	}

	@Test
	void linkedConversationWritesCustomerInteraction() throws Exception {
		var account = enabledAccount();
		var convId = UUID.randomUUID();
		var customerId = UUID.randomUUID();
		var existingConv = new TelegramConversationRow();
		existingConv.setId(convId);
		existingConv.setOrganizationId(orgId);
		existingConv.setOwnerMemberId(memberId);
		existingConv.setChatId("740112985");
		existingConv.setDisplayName("Alexey Petrov");
		existingConv.setCustomerId(customerId);
		when(mapper.selectAccountByWebhookKey(memberId)).thenReturn(account);
		when(mapper.selectConversationByChatId(orgId, memberId, "740112985")).thenReturn(existingConv);
		when(mapper.insertMessageIfAbsent(any(TelegramMessageRow.class))).thenReturn(1);
		when(mapper.insertInteraction(any(), eq(orgId), eq(customerId), eq("INBOUND"), anyString(), anyString(),
				anyString(), eq("tg:740112985:205"), any(), any())).thenReturn(1);

		var update = objectMapper.readTree("""
				{
				  "update_id": 503,
				  "message": {
				    "message_id": 205,
				    "date": 1796371260,
				    "from": { "id": 740112985, "is_bot": false, "first_name": "Alexey", "language_code": "ru" },
				    "chat": { "id": 740112985, "type": "private" },
				    "text": "Need FOB price for 300 units"
				  }
				}
				""");

		service.handleWebhook(memberId, "valid-secret", update);

		verify(mapper).insertInteraction(any(), eq(orgId), eq(customerId), eq("INBOUND"), anyString(),
				eq("Need FOB price for 300 units"), anyString(), eq("tg:740112985:205"), any(), any());
		verify(mapper).touchCustomerLastInteraction(eq(orgId), eq(customerId), any(), any());
		verify(mapper).updateSyncCursor(eq(orgId), eq(memberId), anyLong(), any(), eq(null));
	}

	@Test
	void groupMessagePreservesGroupTitleAndCapturesSpeakerAndReplyTarget() throws Exception {
		var account = enabledAccount();
		when(mapper.selectAccountByWebhookKey(memberId)).thenReturn(account);
		when(mapper.selectConversationByChatId(orgId, memberId, "-1002298410221")).thenReturn(null);
		when(mapper.insertMessageIfAbsent(any(TelegramMessageRow.class))).thenReturn(1);

		var update = objectMapper.readTree("""
				{
				  "update_id": 504,
				  "message": {
				    "message_id": 302,
				    "date": 1796371300,
				    "from": {
				      "id": 9910022,
				      "is_bot": false,
				      "first_name": "Tomasz",
				      "last_name": "Nowak",
				      "username": "tomasz_pl",
				      "language_code": "pl"
				    },
				    "chat": {
				      "id": -1002298410221,
				      "type": "supergroup",
				      "title": "Europe Solar Procurement"
				    },
				    "reply_to_message": {
				      "message_id": 301
				    },
				    "text": "What is warranty for 300 pcs?"
				  }
				}
				""");

		service.handleWebhook(memberId, "valid-secret", update);

		var convCaptor = ArgumentCaptor.forClass(TelegramConversationRow.class);
		verify(mapper).insertConversation(convCaptor.capture());
		assertThat(convCaptor.getValue().getOwnerMemberId()).isEqualTo(memberId);
		assertThat(convCaptor.getValue().getChatType()).isEqualTo("SUPERGROUP");
		assertThat(convCaptor.getValue().getDisplayName()).isEqualTo("Europe Solar Procurement");
		assertThat(convCaptor.getValue().getLastMessagePreview()).startsWith("Tomasz Nowak: ");

		var msgCaptor = ArgumentCaptor.forClass(TelegramMessageRow.class);
		verify(mapper).insertMessageIfAbsent(msgCaptor.capture());
		assertThat(msgCaptor.getValue().getSenderDisplayName()).isEqualTo("Tomasz Nowak");
		assertThat(msgCaptor.getValue().getSenderUsername()).isEqualTo("tomasz_pl");
		assertThat(msgCaptor.getValue().getReplyToTelegramMessageId()).isEqualTo(301L);
		verify(botClient, never()).sendMessage(anyString(), anyString(), anyString(), anyString());
	}

	@Test
	void manualSyncFromAnotherTeamIngestsIntoCanonicalPersonalBotAccount() throws Exception {
		var orgB = UUID.randomUUID();
		var memberB = UUID.randomUUID();
		var account = enabledAccount();
		account.setPollingEnabled(true);
		when(mapper.selectAccount(orgB, memberB)).thenReturn(account);
		when(secretCipher.decrypt(orgId, "v1.encrypted")).thenReturn("123456:PLAIN-TOKEN");
		var update = objectMapper.readTree("""
				{
				  "update_id": 601,
				  "message": {
				    "message_id": 401,
				    "date": 1796371400,
				    "from": { "id": 880011, "is_bot": false, "first_name": "Elena" },
				    "chat": { "id": 880011, "type": "private" },
				    "text": "Hello from Team B sync"
				  }
				}
				""");
		when(botClient.getUpdates("https://api.telegram.org", "123456:PLAIN-TOKEN", 0L))
				.thenReturn(java.util.List.of(update));
		when(mapper.selectConversationByChatId(orgId, memberId, "880011")).thenReturn(null);
		when(mapper.insertMessageIfAbsent(any(TelegramMessageRow.class))).thenReturn(1);

		var result = service.syncNow(orgB, memberB);

		assertThat(result.imported()).isEqualTo(1);
		assertThat(result.lastUpdateId()).isEqualTo(601L);
		var convCaptor = ArgumentCaptor.forClass(TelegramConversationRow.class);
		verify(mapper).insertConversation(convCaptor.capture());
		assertThat(convCaptor.getValue().getOrganizationId()).isEqualTo(orgId);
		assertThat(convCaptor.getValue().getOwnerMemberId()).isEqualTo(memberId);
		verify(mapper).updateSyncCursor(eq(orgId), eq(memberId), eq(601L), any(Instant.class), eq(null));
	}

	private TelegramBotAccountRow enabledAccount() {
		var account = new TelegramBotAccountRow();
		account.setOrganizationId(orgId);
		account.setMemberId(memberId);
		account.setEncryptedBotToken("v1.encrypted");
		account.setApiBaseUrl("https://api.telegram.org");
		account.setWebhookSecret("valid-secret");
		account.setWelcomeMessage("Welcome buyer!");
		account.setEnabled(true);
		account.setPollingEnabled(false);
		return account;
	}
}
