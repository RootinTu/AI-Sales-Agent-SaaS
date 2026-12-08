package com.yourcompany.salesagent.telegram.application;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.PlatformTransactionManager;

import com.yourcompany.salesagent.ai.application.AiModelService;
import com.yourcompany.salesagent.ai.application.ModelCallRecorder;
import com.yourcompany.salesagent.ai.infrastructure.AiOrchestrationClient;
import com.yourcompany.salesagent.auth.security.AuthPrincipal;
import com.yourcompany.salesagent.feishu.application.FeishuService;
import com.yourcompany.salesagent.feishu.config.FeishuProperties;
import com.yourcompany.salesagent.feishu.infrastructure.FeishuBotClient;
import com.yourcompany.salesagent.feishu.infrastructure.FeishuMapper;
import com.yourcompany.salesagent.knowledge.application.KnowledgeService;
import com.yourcompany.salesagent.lead.application.LeadService;
import com.yourcompany.salesagent.shared.security.SecretCipher;
import com.yourcompany.salesagent.telegram.config.TelegramProperties;
import com.yourcompany.salesagent.telegram.infrastructure.TelegramBotClient;
import com.yourcompany.salesagent.telegram.infrastructure.TelegramMapper;

import tools.jackson.databind.ObjectMapper;

class CustomerServiceEntitlementTests {

	@Test
	void telegramRequiresDesktopOrSvipPlan() {
		var orgId = UUID.randomUUID();
		var actor = principal(orgId);
		var mapper = mock(TelegramMapper.class);
		var service = new TelegramService(
				mapper,
				new TelegramProperties("https://api.telegram.org", true, 15000L),
				mock(TelegramBotClient.class),
				mock(TelegramUpdateService.class),
				mock(SecretCipher.class),
				mock(LeadService.class),
				mock(AiModelService.class),
				mock(AiOrchestrationClient.class),
				mock(ModelCallRecorder.class),
				mock(KnowledgeService.class),
				new ObjectMapper(),
				mock(PlatformTransactionManager.class),
				Clock.fixed(Instant.parse("2026-12-08T01:00:00Z"), ZoneOffset.UTC));

		when(mapper.selectOrganizationPlanCode(orgId)).thenReturn("STARTER");
		assertThatThrownBy(() -> service.requireCustomerServiceAccess(actor, false))
				.isInstanceOf(AccessDeniedException.class)
				.hasMessageContaining("桌面客户端和企业 SVIP");

		assertThatCode(() -> service.requireCustomerServiceAccess(actor, true)).doesNotThrowAnyException();

		when(mapper.selectOrganizationPlanCode(orgId)).thenReturn("SVIP");
		assertThatCode(() -> service.requireCustomerServiceAccess(actor, false)).doesNotThrowAnyException();
	}

	@Test
	void feishuRequiresDesktopOrSvipPlan() {
		var orgId = UUID.randomUUID();
		var actor = principal(orgId);
		var mapper = mock(FeishuMapper.class);
		var service = new FeishuService(
				mapper,
				new FeishuProperties("https://open.feishu.cn"),
				mock(FeishuBotClient.class),
				mock(SecretCipher.class),
				mock(LeadService.class),
				mock(AiModelService.class),
				mock(AiOrchestrationClient.class),
				mock(ModelCallRecorder.class),
				mock(KnowledgeService.class),
				new ObjectMapper(),
				mock(PlatformTransactionManager.class),
				Clock.fixed(Instant.parse("2026-12-08T01:00:00Z"), ZoneOffset.UTC));

		when(mapper.selectOrganizationPlanCode(orgId)).thenReturn("PRO");
		assertThatThrownBy(() -> service.requireCustomerServiceAccess(actor, false))
				.isInstanceOf(AccessDeniedException.class)
				.hasMessageContaining("桌面客户端和企业 SVIP");

		assertThatCode(() -> service.requireCustomerServiceAccess(actor, true)).doesNotThrowAnyException();

		when(mapper.selectOrganizationPlanCode(orgId)).thenReturn("SVIP");
		assertThatCode(() -> service.requireCustomerServiceAccess(actor, false)).doesNotThrowAnyException();
	}

	private static AuthPrincipal principal(UUID orgId) {
		return new AuthPrincipal(
				UUID.randomUUID(),
				UUID.randomUUID(),
				orgId,
				UUID.randomUUID(),
				"owner@example.com",
				"Owner",
				"Demo Org",
				"OWNER",
				Instant.parse("2026-12-09T00:00:00Z"));
	}
}
