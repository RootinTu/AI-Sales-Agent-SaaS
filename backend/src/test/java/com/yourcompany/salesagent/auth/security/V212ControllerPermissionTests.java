package com.yourcompany.salesagent.auth.security;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import jakarta.servlet.Filter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import com.yourcompany.salesagent.agent.api.AgentRunController;
import com.yourcompany.salesagent.agent.application.SalesFollowUpAgentService;
import com.yourcompany.salesagent.analytics.api.AnalyticsController;
import com.yourcompany.salesagent.analytics.application.AnalyticsService;
import com.yourcompany.salesagent.auth.application.AuthService;
import com.yourcompany.salesagent.customer.api.CustomerImportController;
import com.yourcompany.salesagent.customer.application.CustomerImportService;
import com.yourcompany.salesagent.forecast.api.ForecastController;
import com.yourcompany.salesagent.forecast.application.ForecastService;
import com.yourcompany.salesagent.shared.api.ApiExceptionHandler;

@SpringJUnitConfig(V212ControllerPermissionTests.TestConfig.class)
@WebAppConfiguration
@TestPropertySource(properties = "app.security.cors.allowed-origin-patterns=http://localhost:5173")
class V212ControllerPermissionTests {

	@Autowired WebApplicationContext context;
	@Autowired AuthService authService;
	@Autowired ForecastService forecastService;
	@Autowired AnalyticsService analyticsService;
	@Autowired CustomerImportService customerImportService;
	@Autowired SalesFollowUpAgentService agentService;

	MockMvc mvc;
	static final UUID ORG_A = UUID.fromString("10000000-0000-0000-0000-000000000001");
	static final UUID MEMBER_1 = UUID.fromString("20000000-0000-0000-0000-000000000001");
	static final UUID MEMBER_2 = UUID.fromString("20000000-0000-0000-0000-000000000002");

	@BeforeEach
	void setUp() {
		reset(authService, forecastService, analyticsService, customerImportService, agentService);
		when(authService.resolveAccessToken("owner.jwt")).thenReturn(Optional.of(principal("OWNER", ORG_A, MEMBER_1)));
		when(authService.resolveAccessToken("admin.jwt")).thenReturn(Optional.of(principal("ADMIN", ORG_A, MEMBER_1)));
		when(authService.resolveAccessToken("manager.jwt")).thenReturn(Optional.of(principal("MANAGER", ORG_A, MEMBER_1)));
		when(authService.resolveAccessToken("sales.jwt")).thenReturn(Optional.of(principal("SALES", ORG_A, MEMBER_1)));
		when(authService.resolveAccessToken("viewer.jwt")).thenReturn(Optional.of(principal("VIEWER", ORG_A, MEMBER_1)));
		when(authService.resolveAccessToken("platform.jwt")).thenReturn(Optional.of(principal("PLATFORM_ADMIN", null, null)));

		mvc = MockMvcBuilders.webAppContextSetup(context)
				.addFilters(context.getBean("springSecurityFilterChain", Filter.class))
				.build();
	}

	@Test
	void blocksAnonymousAccessToAllV212EndpointsWith401() throws Exception {
		mvc.perform(get("/api/v1/forecast/summary")).andExpect(status().isUnauthorized());
		mvc.perform(get("/api/v1/analytics/overview")).andExpect(status().isUnauthorized());
		mvc.perform(get("/api/v1/analytics/funnel/details")).andExpect(status().isUnauthorized());
		mvc.perform(get("/api/v1/customers/export")).andExpect(status().isUnauthorized());
		mvc.perform(get("/api/v1/customers/import/template")).andExpect(status().isUnauthorized());
	}

	@Test
	void enforcesPreAuthorizeOnForecastTargetsEndpoint() throws Exception {
		String body = "{\"scopeType\":\"TEAM\",\"periodType\":\"QUARTER\",\"periodKey\":\"2026-Q4\",\"targetAmount\":1000000,\"currency\":\"CNY\"}";

		// SALES 与 VIEWER 被 Spring Security @PreAuthorize 直接拦截 403，服务层不被调用
		mvc.perform(put("/api/v1/forecast/targets")
				.header("Authorization", "Bearer sales.jwt")
				.contentType(MediaType.APPLICATION_JSON)
				.content(body))
				.andExpect(status().isForbidden());

		mvc.perform(put("/api/v1/forecast/targets")
				.header("Authorization", "Bearer viewer.jwt")
				.contentType(MediaType.APPLICATION_JSON)
				.content(body))
				.andExpect(status().isForbidden());

		verify(forecastService, never()).upsertTarget(any(), any());

		// MANAGER / ADMIN / OWNER 允许进入控制层
		mvc.perform(put("/api/v1/forecast/targets")
				.header("Authorization", "Bearer manager.jwt")
				.contentType(MediaType.APPLICATION_JSON)
				.content(body))
				.andExpect(status().isOk());
		verify(forecastService).upsertTarget(any(), any());
	}

	@Test
	void blocksViewerFromTriggeringAgentRunAndCustomerImportPreview() throws Exception {
		// AgentRunController 直接调用 BusinessAccess.requireWriter，VIEWER 返回 403
		mvc.perform(post("/api/v1/agent-runs")
				.header("Authorization", "Bearer viewer.jwt")
				.contentType(MediaType.APPLICATION_JSON)
				.content("{}"))
				.andExpect(status().isForbidden());
		verifyNoInteractions(agentService);

		// CustomerImportService 对 VIEWER 抛出 AccessDeniedException -> ApiExceptionHandler 映射 403
		when(customerImportService.preview(any(), any(), any())).thenThrow(new AccessDeniedException("只读角色禁止导入"));
		var file = new MockMultipartFile("file", "a.csv", "text/csv", "客户名称\n测试".getBytes(StandardCharsets.UTF_8));
		mvc.perform(multipart("/api/v1/customers/import/preview")
				.file(file)
				.header("Authorization", "Bearer viewer.jwt"))
				.andExpect(status().isForbidden());
	}

	@Test
	void mapsServiceAccessDeniedTo403ForSalesCrossOwnerAndPlatformAdminWithoutOrg() throws Exception {
		when(analyticsService.getOverview(any(), any(), any(), any(), any(), any()))
				.thenThrow(new AccessDeniedException("无权查看他人分析数据"));
		mvc.perform(get("/api/v1/analytics/overview?ownerId=" + MEMBER_2)
				.header("Authorization", "Bearer sales.jwt"))
				.andExpect(status().isForbidden());

		when(forecastService.getSummary(any(), any(), any(), any(), any(), any(), any()))
				.thenThrow(new AccessDeniedException("平台管理员无租户业务上下文"));
		mvc.perform(get("/api/v1/forecast/summary")
				.header("Authorization", "Bearer platform.jwt"))
				.andExpect(status().isForbidden());
	}

	@Test
	void forwardsForecastExportFilterAndPreservesConflictDetailMessage() throws Exception {
		var streaming = new ForecastService.StreamingExport(
				"test.csv", "text/csv;charset=UTF-8", 0L, false, "CSV", out -> {});
		when(forecastService.prepareForecastExport(any(), any(), any(), any(), any(), eq(MEMBER_2), eq("CNY"), eq("LOST"), eq("csv")))
				.thenReturn(streaming);
		mvc.perform(get("/api/v1/forecast/export?bucket=LOST&ownerId=" + MEMBER_2 + "&format=csv")
				.header("Authorization", "Bearer admin.jwt"))
				.andExpect(status().isOk());
		verify(forecastService).prepareForecastExport(any(), any(), any(), any(), any(), eq(MEMBER_2), eq("CNY"), eq("LOST"), eq("csv"));

		String body = "{\"scopeType\":\"TEAM\",\"periodType\":\"QUARTER\",\"periodKey\":\"2026-Q4\",\"targetAmount\":1000000,\"currency\":\"CNY\"}";
		when(forecastService.upsertTarget(any(), any()))
				.thenThrow(new OptimisticLockingFailureException("该周期销售目标已由其他成员创建，请刷新核对最新金额后再修改"));
		mvc.perform(put("/api/v1/forecast/targets")
				.header("Authorization", "Bearer manager.jwt")
				.contentType(MediaType.APPLICATION_JSON)
				.content(body))
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.detail").value("该周期销售目标已由其他成员创建，请刷新核对最新金额后再修改"));
	}

	private static AuthPrincipal principal(String role, UUID orgId, UUID memberId) {
		return new AuthPrincipal(
				UUID.randomUUID(), UUID.randomUUID(), orgId, memberId,
				role.toLowerCase() + "@example.com", role, "测试组织", role,
				Instant.parse("2099-01-01T00:00:00Z"));
	}

	@TestConfiguration
	@EnableWebSecurity
	@EnableWebMvc
	@Import({
			SecurityConfiguration.class,
			ApiExceptionHandler.class,
			ForecastController.class,
			AnalyticsController.class,
			CustomerImportController.class,
			AgentRunController.class
	})
	static class TestConfig {
		@Bean AuthService authService() { return mock(AuthService.class); }
		@Bean ForecastService forecastService() { return mock(ForecastService.class); }
		@Bean AnalyticsService analyticsService() { return mock(AnalyticsService.class); }
		@Bean CustomerImportService customerImportService() { return mock(CustomerImportService.class); }
		@Bean SalesFollowUpAgentService agentService() { return mock(SalesFollowUpAgentService.class); }
		@Bean BearerTokenAuthenticationFilter bearerFilter(AuthService service) { return new BearerTokenAuthenticationFilter(service); }
	}
}
