package com.yourcompany.salesagent.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.ZipInputStream;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.w3c.dom.Element;

import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.type.JdbcType;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.web.server.ResponseStatusException;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.OptimisticLockerInnerInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yourcompany.salesagent.analytics.infrastructure.AnalyticsMapper;
import com.yourcompany.salesagent.approval.api.ApprovalDecisionRequest;
import com.yourcompany.salesagent.approval.application.ApprovalService;
import com.yourcompany.salesagent.approval.infrastructure.ApprovalMapper;
import com.yourcompany.salesagent.tool.email.GenerateEmailDraftTool;
import com.yourcompany.salesagent.tool.infrastructure.ToolExecutionMapper;
import com.yourcompany.salesagent.tool.registry.ToolExecutionService;
import com.yourcompany.salesagent.tool.registry.ToolRegistry;
import org.springframework.transaction.support.TransactionTemplate;
import com.yourcompany.salesagent.audit.application.AuditLogService;
import com.yourcompany.salesagent.audit.infrastructure.AuditEventMapper;
import com.yourcompany.salesagent.auth.security.AuthPrincipal;
import com.yourcompany.salesagent.customer.api.CustomerImportConfirmRequest;
import com.yourcompany.salesagent.customer.api.CustomerImportJobResponse;
import com.yourcompany.salesagent.customer.api.CustomerUpsertRequest;
import com.yourcompany.salesagent.customer.application.CustomerImportService;
import com.yourcompany.salesagent.customer.application.CustomerService;
import com.yourcompany.salesagent.customer.domain.CustomerSource;
import com.yourcompany.salesagent.customer.domain.CustomerStage;
import com.yourcompany.salesagent.customer.domain.CustomerStatus;
import com.yourcompany.salesagent.customer.infrastructure.CustomerContactMapper;
import com.yourcompany.salesagent.customer.infrastructure.CustomerImportMapper;
import com.yourcompany.salesagent.customer.infrastructure.CustomerMapper;
import com.yourcompany.salesagent.forecast.api.ForecastPeriodType;
import com.yourcompany.salesagent.forecast.api.SalesTargetUpsertRequest;
import com.yourcompany.salesagent.forecast.application.ForecastService;
import com.yourcompany.salesagent.forecast.infrastructure.ForecastMapper;
import com.yourcompany.salesagent.shared.persistence.JsonbMapTypeHandler;
import com.yourcompany.salesagent.shared.persistence.UuidTypeHandler;
import com.yourcompany.salesagent.shared.spreadsheet.SpreadsheetCodec;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;

/**
 * 隔离 PostgreSQL 真实迁移与全链路验收集成测试：
 * - 本地普通单测未配置 V212_TEST_DB_URL 时跳过；当设置 V212_REQUIRE_POSTGRES=true（数据库 CI 验收任务）时，
 *   缺失数据库连接、缺失 pgvector（V212_REQUIRE_PGVECTOR=true）或缺失上一部署基线目录（V212_REQUIRE_BASELINE_UPGRADE=true）
 *   将直接失败，绝不静默跳过；
 * - 在独立临时 schema 中按生产 Flyway 顺序执行完整 V1..V40 迁移链（含 V11__uploaded_files.sql，
 *   并在本地未安装 pgvector 扩展且未开启 V212_REQUIRE_PGVECTOR 时兼容执行 V21 非向量 DDL 且显式记录日志）；
 * - 使用真实 Flyway 校验原始 V39 校验和（1875891402）、空库初始化及上一部署版本（686d425）V39 -> V40 升级（不关闭校验、不使用 repair）；
 * - 使用真实 Spring DataSourceTransactionManager + MyBatis-Plus（含 OptimisticLockerInnerInterceptor）
 *   + CustomerService + CustomerImportService + ForecastService + AnalyticsMapper；
 * - 测试结束后彻底 DROP SCHEMA CASCADE 清理，绝不触碰任何现有业务数据。
 */
class V212PostgresIntegrationTests {

	private static final Logger LOGGER = LoggerFactory.getLogger(V212PostgresIntegrationTests.class);

	@BeforeAll
	static void verifyDatabaseEnvironment() {
		boolean requirePostgres = "true".equalsIgnoreCase(System.getenv("V212_REQUIRE_POSTGRES"));
		String url = System.getenv("V212_TEST_DB_URL");
		if (url == null || url.isBlank()) {
			if (requirePostgres) {
				throw new IllegalStateException("V212_REQUIRE_POSTGRES=true 但未提供 V212_TEST_DB_URL，禁止静默跳过数据库验收测试");
			}
			Assumptions.assumeTrue(false, "未提供 V212_TEST_DB_URL，跳过本地隔离 PostgreSQL 集成测试");
		}
	}

	private static final List<String> PRODUCTION_MIGRATIONS = List.of(
			"V1__initial_schema.sql",
			"V2__interaction_chat_import.sql",
			"V3__chat_ai_analysis.sql",
			"V4__local_authentication.sql",
			"V5__encrypted_ai_model_configuration.sql",
			"V6__audit_event_query_indexes.sql",
			"V7__admin_management_indexes.sql",
			"V8__assistant_chat_history.sql",
			"V9__agent_run_mcp_assistant_trigger.sql",
			"V10__email_configuration.sql",
			"V11__uploaded_files.sql",
			"V12__model_call_optional_run.sql",
			"V13__member_token_quota.sql",
			"V14__organization_token_budget.sql",
			"V15__opportunity_management.sql",
			"V16__enterprise_knowledge.sql",
			"V17__proactive_follow_ups.sql",
			"V18__email_reply_loop.sql",
			"V19__quote_to_cash.sql",
			"V20__agent_mode_support.sql",
			"V21__knowledge_pgvector.sql",
			"V22__agent_model_configuration.sql",
			"V23__split_model_quotas_and_agent_models.sql",
			"V24__agent_afp_calibration.sql",
			"V25__agent_volcengine_control_plane_credentials.sql",
			"V26__wecom_bot_integration.sql",
			"V27__telegram_bot_integration.sql",
			"V28__telegram_group_sender_and_reply.sql",
			"V29__feishu_bot_integration.sql",
			"V30__personal_channel_and_model_configurations.sql",
			"V31__user_scoped_personal_configurations.sql",
			"V32__decouple_default_and_agent_model_configurations.sql",
			"V33__personal_inbox_cross_team_claim.sql",
			"V34__platform_ops_and_license_codes.sql",
			"V35__product_coding_rules_and_units.sql",
			"V36__platform_subscription_plans.sql",
			"V37__agent_pending_write_actions.sql",
			"V38__agent_desktop_runs.sql",
			"V39__forecast_targets_and_customer_imports.sql",
			"V40__export_consistency.sql"
	);

	private static final int EXPECTED_ORIGINAL_V39_CHECKSUM = 1875891402;

	private static final String V21_NON_VECTOR_FALLBACK_DDL = """
			ALTER TABLE ai_model_configuration
			    ADD COLUMN IF NOT EXISTS embedding_model varchar(120);
			ALTER TABLE knowledge_chunk
			    ADD COLUMN IF NOT EXISTS embedding_model varchar(120);
			ALTER TABLE model_call DROP CONSTRAINT IF EXISTS ck_model_call_purpose;
			ALTER TABLE model_call ADD CONSTRAINT ck_model_call_purpose
			    CHECK (purpose IN ('SALES_ANALYSIS', 'EMAIL_DRAFT', 'SUMMARY', 'KNOWLEDGE_QA', 'KNOWLEDGE_EMBEDDING', 'PLANNING', 'AGENT_PLAN'));
			""";

	@Test
	void verifiesFullProductionMigrationChainAndAllV212RealDatabaseAcceptanceCriteria() throws Exception {
		var url = System.getenv("V212_TEST_DB_URL");
		var user = System.getenv().getOrDefault("V212_TEST_DB_USER", "postgres");
		var pass = System.getenv().getOrDefault("V212_TEST_DB_PASSWORD", "");
		var schema = "v212_it_" + UUID.randomUUID().toString().replace("-", "");

		var adminConfig = new HikariConfig();
		adminConfig.setDriverClassName("org.postgresql.Driver");
		adminConfig.setJdbcUrl(url);
		adminConfig.setUsername(user);
		adminConfig.setPassword(pass);
		adminConfig.setMaximumPoolSize(2);

		var sep = url.contains("?") ? "&" : "?";
		var scopedConfig = new HikariConfig();
		scopedConfig.setDriverClassName("org.postgresql.Driver");
		scopedConfig.setJdbcUrl(url + sep + "currentSchema=" + schema + ",public");
		scopedConfig.setUsername(user);
		scopedConfig.setPassword(pass);
		scopedConfig.setMaximumPoolSize(10);

		try (var adminDs = new HikariDataSource(adminConfig)) {
			boolean requirePgVector = "true".equalsIgnoreCase(System.getenv("V212_REQUIRE_PGVECTOR"));
			// 在创建测试 schema 前验证 pgvector 扩展处于 public schema，防止双 schema/多测试并发时扩展落入私有 schema
			ensureExtensionInPublicSchemaIfAvailable(adminDs, "vector", requirePgVector);

			try (var conn = adminDs.getConnection(); var st = conn.createStatement()) {
				st.execute("CREATE SCHEMA " + schema);
			}

			try (var scopedDs = new HikariDataSource(scopedConfig)) {
				// 0. 按生产 Flyway 顺序执行完整 V1..V40 迁移链
				runFullProductionMigrations(scopedDs, schema);

				// 构造真实 Spring 事务 + MyBatis-Plus + Service 运行时
				var txManager = new DataSourceTransactionManager(scopedDs);
				var cfg = new MybatisConfiguration();
				cfg.setMapUnderscoreToCamelCase(true);
				cfg.setEnvironment(new Environment("v212-it", new SpringManagedTransactionFactory(), scopedDs));
				var interceptor = new MybatisPlusInterceptor();
				interceptor.addInnerInterceptor(new PaginationInnerInterceptor(DbType.POSTGRE_SQL));
				interceptor.addInnerInterceptor(new OptimisticLockerInnerInterceptor());
				cfg.addInterceptor(interceptor);
				cfg.getTypeHandlerRegistry().register(UUID.class, JdbcType.OTHER, UuidTypeHandler.class);
				cfg.getTypeHandlerRegistry().register(UUID.class, UuidTypeHandler.class);
				cfg.getTypeHandlerRegistry().register(Map.class, JsonbMapTypeHandler.class);
				cfg.addMapper(CustomerMapper.class);
				cfg.addMapper(CustomerContactMapper.class);
				cfg.addMapper(CustomerImportMapper.class);
				cfg.addMapper(ForecastMapper.class);
				cfg.addMapper(AnalyticsMapper.class);
				cfg.addMapper(ApprovalMapper.class);
				cfg.addMapper(ToolExecutionMapper.class);
				parseXml(cfg, "/mapper/approval/ApprovalMapper.xml");
				parseXml(cfg, "/mapper/tool/ToolExecutionMapper.xml");
				cfg.addMapper(AuditEventMapper.class);
				parseXml(cfg, "/mapper/customer/CustomerMapper.xml");
				parseXml(cfg, "/mapper/customer/CustomerImportMapper.xml");
				parseXml(cfg, "/mapper/forecast/ForecastMapper.xml");
				parseXml(cfg, "/mapper/analytics/AnalyticsMapper.xml");
				parseXml(cfg, "/mapper/audit/AuditEventMapper.xml");

				var sessionFactory = new MybatisSqlSessionFactoryBuilder().build(cfg);
				var sqlSessionTemplate = new SqlSessionTemplate(sessionFactory);

				var customerMapper = sqlSessionTemplate.getMapper(CustomerMapper.class);
				var contactMapper = sqlSessionTemplate.getMapper(CustomerContactMapper.class);
				var realImportMapper = sqlSessionTemplate.getMapper(CustomerImportMapper.class);
				var forecastMapper = sqlSessionTemplate.getMapper(ForecastMapper.class);
				var analyticsMapper = sqlSessionTemplate.getMapper(AnalyticsMapper.class);
				var auditEventMapper = sqlSessionTemplate.getMapper(AuditEventMapper.class);

				// 用于测试项 #11（finishJob 返回 0 行时回滚真实 PostgreSQL 事务）的可控委托代理，其余所有调用 100% 直通真实 PostgreSQL
				var forceZeroFinishJobId = new AtomicReference<UUID>();
				var importMapper = (CustomerImportMapper) Proxy.newProxyInstance(
						CustomerImportMapper.class.getClassLoader(),
						new Class<?>[] { CustomerImportMapper.class },
						(proxy, method, args) -> {
							if ("finishJob".equals(method.getName())
									&& args != null && args.length >= 3
									&& "COMPLETED".equals(args[2])
									&& args[1] != null
									&& args[1].equals(forceZeroFinishJobId.get())) {
								return 0;
							}
							try {
								return method.invoke(realImportMapper, args);
							}
							catch (InvocationTargetException ex) {
								throw ex.getTargetException();
							}
						});

				var fixedNow = Instant.parse("2026-12-22T09:00:00Z");
				var fixedClock = Clock.fixed(fixedNow, ZoneOffset.UTC);
				var auditLogService = new AuditLogService(auditEventMapper);
				var customerService = new CustomerService(customerMapper, contactMapper, fixedClock);
				var importService = new CustomerImportService(
						importMapper, customerService, auditLogService, txManager, fixedClock, 10 * 1024 * 1024L, 5000);
				var forecastService = new ForecastService(forecastMapper, auditLogService, fixedClock, txManager);

				// 构造隔离测试租户、成员与初始数据
				UUID orgA = UUID.randomUUID();
				UUID orgB = UUID.randomUUID();
				UUID orgExport = UUID.randomUUID();
				UUID user1 = UUID.randomUUID();
				UUID user2 = UUID.randomUUID();
				UUID userExport = UUID.randomUUID();
				UUID member1 = UUID.randomUUID();
				UUID member2 = UUID.randomUUID();
				UUID memberExport = UUID.randomUUID();
				UUID existingCustomerId = UUID.randomUUID();
				UUID agentCfg = UUID.randomUUID();
				UUID run1 = UUID.randomUUID();
				UUID action1 = UUID.randomUUID();
				UUID approval1 = UUID.randomUUID();
				UUID thread1 = UUID.randomUUID();
				UUID outMail = UUID.randomUUID();

				Instant start = Instant.parse("2026-10-01T00:00:00Z");
				Instant mid = Instant.parse("2026-11-15T08:00:00Z");
				Instant end = Instant.parse("2027-01-01T00:00:00Z");

				try (var conn = scopedDs.getConnection()) {
					conn.setAutoCommit(true);
					exec(conn, "INSERT INTO organization(id, slug, name, timezone) VALUES (?, 'org-a', '租户A', 'Asia/Shanghai')", orgA);
					exec(conn, "INSERT INTO organization(id, slug, name, timezone) VALUES (?, 'org-b', '租户B', 'Asia/Shanghai')", orgB);
					exec(conn, "INSERT INTO organization(id, slug, name, timezone) VALUES (?, 'org-exp', '导出压测租户', 'Asia/Shanghai')", orgExport);
					exec(conn, "INSERT INTO app_user(id, email, display_name, auth_provider, auth_subject) VALUES (?, 'admin@a.local', '王总', 'LOCAL', 'u1')", user1);
					exec(conn, "INSERT INTO app_user(id, email, display_name, auth_provider, auth_subject) VALUES (?, 'sales@a.local', '李强', 'LOCAL', 'u2')", user2);
					exec(conn, "INSERT INTO app_user(id, email, display_name, auth_provider, auth_subject) VALUES (?, 'exp@exp.local', '导出管理员', 'LOCAL', 'u3')", userExport);
					exec(conn, "INSERT INTO organization_member(id, organization_id, user_id, role, status) VALUES (?, ?, ?, 'ADMIN', 'ACTIVE')", member1, orgA, user1);
					exec(conn, "INSERT INTO organization_member(id, organization_id, user_id, role, status) VALUES (?, ?, ?, 'SALES', 'ACTIVE')", member2, orgA, user2);
					exec(conn, "INSERT INTO organization_member(id, organization_id, user_id, role, status) VALUES (?, ?, ?, 'ADMIN', 'ACTIVE')", memberExport, orgExport, userExport);

					// 初始已有客户：WON + ARCHIVED + CRM，JSONB attributes 写入 score/estimatedValue/nextAction，version=2
					exec(conn, """
							INSERT INTO customer(
								id, organization_id, name, industry, employee_range, stage, status, source,
								owner_member_id, next_follow_up_at, attributes, created_at, updated_at, version
							) VALUES (?, ?, '云岚科技', '工业制造', '500-1000', 'WON', 'ARCHIVED', 'CRM',
								?, ?, '{"score":95,"estimatedValue":500000,"nextAction":"年度续约回访"}'::jsonb, ?, ?, 2)
							""",
							existingCustomerId, orgA, member2, Timestamp.from(Instant.parse("2026-12-31T02:00:00Z")),
							Timestamp.from(mid), Timestamp.from(mid));
					exec(conn, "INSERT INTO customer_contact(id, organization_id, customer_id, full_name, email, phone, is_primary) VALUES (?, ?, ?, '林总', 'lin@yunlan.com', '021-58881234', true)",
							UUID.randomUUID(), orgA, existingCustomerId);

					// Forecast §5.6 必测商机 + 1 笔 USD 商机（多币种隔离）
					exec(conn, "INSERT INTO opportunity(id, organization_id, customer_id, owner_member_id, name, stage, status, amount, currency, probability, closed_at, created_at) VALUES (?, ?, ?, ?, '已赢单CNY', 'WON', 'WON', 200000, 'CNY', 100, ?, ?)", UUID.randomUUID(), orgA, existingCustomerId, member1, Timestamp.from(mid), Timestamp.from(mid));
					exec(conn, "INSERT INTO opportunity(id, organization_id, customer_id, owner_member_id, name, stage, status, amount, currency, probability, closed_at, created_at) VALUES (?, ?, ?, ?, '已赢单USD', 'WON', 'WON', 50000, 'USD', 100, ?, ?)", UUID.randomUUID(), orgA, existingCustomerId, member1, Timestamp.from(mid), Timestamp.from(mid));
					exec(conn, "INSERT INTO opportunity(id, organization_id, customer_id, owner_member_id, name, stage, status, amount, currency, probability, expected_close_date, attributes, created_at) VALUES (?, ?, ?, ?, '承诺商机', 'NEGOTIATION', 'OPEN', 300000, 'CNY', 80, DATE '2026-12-20', '{\"forecastCategory\":\"COMMIT\"}'::jsonb, ?)", UUID.randomUUID(), orgA, existingCustomerId, member1, Timestamp.from(mid));
					exec(conn, "INSERT INTO opportunity(id, organization_id, customer_id, owner_member_id, name, stage, status, amount, currency, probability, expected_close_date, attributes, created_at) VALUES (?, ?, ?, ?, '最佳商机', 'PROPOSAL', 'OPEN', 200000, 'CNY', 50, DATE '2026-12-21', '{\"forecastCategory\":\"BEST_CASE\"}'::jsonb, ?)", UUID.randomUUID(), orgA, existingCustomerId, member1, Timestamp.from(mid));
					exec(conn, "INSERT INTO opportunity(id, organization_id, customer_id, owner_member_id, name, stage, status, amount, currency, probability, expected_close_date, attributes, created_at) VALUES (?, ?, ?, ?, '管道商机', 'DISCOVERY', 'OPEN', 100000, 'CNY', 30, DATE '2026-12-22', '{\"forecastCategory\":\"PIPELINE\"}'::jsonb, ?)", UUID.randomUUID(), orgA, existingCustomerId, member1, Timestamp.from(mid));
					exec(conn, "INSERT INTO opportunity(id, organization_id, customer_id, owner_member_id, name, stage, status, amount, currency, probability, closed_at, created_at) VALUES (?, ?, ?, ?, '已输单', 'LOST', 'LOST', 500000, 'CNY', 0, ?, ?)", UUID.randomUUID(), orgA, existingCustomerId, member1, Timestamp.from(mid), Timestamp.from(mid));

					// Analytics 漏斗、1 外发 + 3 回复、多币种模型成本（使用真实生产 DDL 字段：enabled/prompt_version/schema_version/policy_decision/idempotency_key）
					exec(conn, "INSERT INTO agent_config(id, organization_id, name, agent_type, enabled, prompt_version, schema_version) VALUES (?, ?, '默认跟进', 'SALES_FOLLOW_UP', true, 'v1', 'v1')",
							agentCfg, orgA);
					exec(conn, "INSERT INTO agent_run(id, organization_id, agent_config_id, initiated_by_member_id, trigger_type, status, business_date, processed_count, started_at, completed_at, created_at) VALUES (?, ?, ?, ?, 'MANUAL', 'COMPLETED', DATE '2026-11-15', 99, ?, ?, ?)",
							run1, orgA, agentCfg, member1, Timestamp.from(mid), Timestamp.from(mid.plusSeconds(3)), Timestamp.from(mid));
					exec(conn, "INSERT INTO action_request(id, organization_id, run_id, customer_id, requested_by_member_id, action_type, risk_level, status, tool_name, tool_version, reason, payload, payload_hash, requires_approval, policy_decision, idempotency_key, created_at) VALUES (?, ?, ?, ?, ?, 'SEND_EMAIL', 'HIGH', 'SUCCEEDED', 'email.send', '1', '跟进', '{}'::jsonb, repeat('a', 64), true, 'REQUIRE_APPROVAL', 'act-idem-1', ?)",
							action1, orgA, run1, existingCustomerId, member1, Timestamp.from(mid));
					exec(conn, "INSERT INTO approval(id, organization_id, action_request_id, requested_by_member_id, decided_by_member_id, status, request_reason, content_hash, requested_at, decided_at) VALUES (?, ?, ?, ?, ?, 'APPROVED', '审批通过', repeat('b', 64), ?, ?)",
							approval1, orgA, action1, member1, member1, Timestamp.from(mid), Timestamp.from(mid.plusSeconds(5)));
					exec(conn, "INSERT INTO mail_message(id, organization_id, customer_id, owner_member_id, action_request_id, thread_id, direction, status, message_id, from_address, subject, body_text, occurred_at, created_at) VALUES (?, ?, ?, ?, ?, ?, 'OUTBOUND', 'SENT', '<out1@a>', 'sales@a.com', '方案沟通', '正文', ?, ?)",
							outMail, orgA, existingCustomerId, member1, action1, thread1, Timestamp.from(mid.plusSeconds(10)), Timestamp.from(mid.plusSeconds(10)));
					for (int i = 1; i <= 3; i++) {
						exec(conn, "INSERT INTO mail_message(id, organization_id, customer_id, owner_member_id, thread_id, direction, status, message_id, from_address, subject, body_text, occurred_at, created_at) VALUES (?, ?, ?, ?, ?, 'INBOUND', 'RECEIVED', ?, 'lin@yunlan.com', 'Re: 方案沟通', '回复', ?, ?)",
								UUID.randomUUID(), orgA, existingCustomerId, member1, thread1, "<in" + i + "@a>", Timestamp.from(mid.plusSeconds(60L * i)), Timestamp.from(mid.plusSeconds(60L * i)));
					}
					exec(conn, "INSERT INTO model_call(id, organization_id, run_id, member_id, purpose, provider, model, prompt_version, status, input_tokens, output_tokens, estimated_cost, cost_currency, latency_ms, started_at, completed_at) VALUES (?, ?, ?, ?, 'SALES_ANALYSIS', 'QWEN', 'qwen-plus', 'v1', 'SUCCEEDED', 100, 50, 1.50, 'CNY', 300, ?, ?)",
							UUID.randomUUID(), orgA, run1, member1, Timestamp.from(mid), Timestamp.from(mid.plusSeconds(1)));
					exec(conn, "INSERT INTO model_call(id, organization_id, run_id, member_id, purpose, provider, model, prompt_version, status, input_tokens, output_tokens, estimated_cost, cost_currency, latency_ms, started_at, completed_at) VALUES (?, ?, ?, ?, 'EMAIL_DRAFT', 'OPENAI', 'gpt-4o', 'v1', 'SUCCEEDED', 100, 50, 0.25, 'USD', 400, ?, ?)",
							UUID.randomUUID(), orgA, run1, member1, Timestamp.from(mid), Timestamp.from(mid.plusSeconds(1)));
				}

				var admin = principal(orgA, member1, "ADMIN", "王总");
				var otherMember = principal(orgA, member2, "SALES", "李强");
				var exportAdmin = principal(orgExport, memberExport, "ADMIN", "导出管理员");

				// =========================================================================
				// 验收项 #5：P0 回归 — JSONB 客户字段（score / estimatedValue / nextAction）与 version 读取正确
				// =========================================================================
				var dupRows = realImportMapper.selectExistingCustomersForDuplicateCheck(orgA);
				assertThat(dupRows).hasSize(1);
				var loadedExisting = dupRows.get(0);
				assertThat(loadedExisting.name()).isEqualTo("云岚科技");
				assertThat(loadedExisting.stage()).isEqualTo("WON");
				assertThat(loadedExisting.status()).isEqualTo("ARCHIVED");
				assertThat(loadedExisting.score()).isEqualTo(95);
				assertThat(loadedExisting.estimatedValue()).isEqualByComparingTo("500000");
				assertThat(loadedExisting.nextAction()).isEqualTo("年度续约回访");
				assertThat(loadedExisting.version()).isEqualTo(2L);

				// =========================================================================
				// 验收项 #1 #2 #3 #4 #7 #8：真实 Excel (.xlsx) 端到端新客户导入 + 已有客户更新
				// - 空字段保留原值；WON/ARCHIVED/CRM 不被默认值覆盖；fieldDiffs 与真实 DB 写入一致；重复确认不重复写入
				// =========================================================================
				byte[] xlsxBytes = SpreadsheetCodec.writeXlsx(List.of(new SpreadsheetCodec.SheetData(
						"客户导入",
						List.of("客户名称", "企业官网", "所属行业", "企业规模", "客户阶段", "客户状态", "客户来源", "负责人",
								"客户评分", "预计价值", "下一步动作", "联系人姓名", "联系人邮箱", "联系人电话"),
						List.of(
								// 第2行：全新客户（校验 JSONB 属性写入 + 前导零电话）
								List.of("星辰精密设备", "https://xingchen.example.com", "高端装备", "200-500", "需求确认", "有效", "批量导入", "李强",
										"88", "320000", "安排方案演示", "周总", "zhou@xingchen.com", "021-60001234"),
								// 第3行：已有客户 云岚科技（仅补充企业官网，其余列全部留空 -> 保留 WON/ARCHIVED/CRM/score=95/estimatedValue=500000/nextAction/李强/林总）
								List.of("云岚科技", "https://yunlan.example.com", "", "", "", "", "", "",
										"", "", "", "", "", "")
						))));

				var xlsxPreview = importService.preview(admin, "real_e2e.xlsx", xlsxBytes);
				assertThat(xlsxPreview.totalRows()).isEqualTo(2);
				assertThat(xlsxPreview.validRows()).isEqualTo(1);
				assertThat(xlsxPreview.exactDuplicateRows()).isEqualTo(1);
				var existingPreviewRow = xlsxPreview.rows().stream().filter(r -> r.lineNumber() == 3).findFirst().orElseThrow();
				assertThat(existingPreviewRow.matchedCustomers()).hasSize(1);
				assertThat(existingPreviewRow.matchedCustomers().get(0).expectedVersion()).isEqualTo(2L);
				assertThat(existingPreviewRow.fieldDiffs()).hasSize(1);
				assertThat(existingPreviewRow.fieldDiffs().get(0).field()).isEqualTo("website");
				assertThat(existingPreviewRow.fieldDiffs().get(0).beforeValue()).isEqualTo("（空）");
				assertThat(existingPreviewRow.fieldDiffs().get(0).afterValue()).isEqualTo("https://yunlan.example.com");

				var confirmReq1 = new CustomerImportConfirmRequest(
						xlsxPreview.jobId(), "idem-e2e-1", List.of(), true, List.of(3));
				var confirmRes1 = importService.confirm(admin, confirmReq1);
				assertThat(confirmRes1.status()).isEqualTo("COMPLETED");
				assertThat(confirmRes1.importedCount()).isEqualTo(1);
				assertThat(confirmRes1.updatedCount()).isEqualTo(1);

				// 复查真实 PostgreSQL 数据：新客户 JSONB 与电话正确；老客户仅官网变更，WON/ARCHIVED/CRM 与所有空列完整保留！
				var updatedYunlan = customerService.findCustomer(admin, existingCustomerId);
				assertThat(updatedYunlan.website()).isEqualTo("https://yunlan.example.com");
				assertThat(updatedYunlan.stage()).isEqualTo(CustomerStage.WON);
				assertThat(updatedYunlan.status()).isEqualTo(CustomerStatus.ARCHIVED);
				assertThat(updatedYunlan.source()).isEqualTo(CustomerSource.CRM);
				assertThat(updatedYunlan.industry()).isEqualTo("工业制造");
				assertThat(updatedYunlan.employeeRange()).isEqualTo("500-1000");
				assertThat(updatedYunlan.score()).isEqualTo(95);
				assertThat(updatedYunlan.estimatedValue()).isEqualByComparingTo("500000");
				assertThat(updatedYunlan.nextAction()).isEqualTo("年度续约回访");
				assertThat(updatedYunlan.ownerMemberId()).isEqualTo(member2);
				assertThat(updatedYunlan.primaryContact().name()).isEqualTo("林总");
				assertThat(updatedYunlan.primaryContact().email()).isEqualTo("lin@yunlan.com");
				assertThat(updatedYunlan.primaryContact().phone()).isEqualTo("021-58881234");
				assertThat(updatedYunlan.version()).isEqualTo(3L);

				var afterImportDups = realImportMapper.selectExistingCustomersForDuplicateCheck(orgA);
				var createdXingchen = afterImportDups.stream().filter(c -> "星辰精密设备".equals(c.name())).findFirst().orElseThrow();
				assertThat(createdXingchen.score()).isEqualTo(88);
				assertThat(createdXingchen.estimatedValue()).isEqualByComparingTo("320000");
				assertThat(createdXingchen.nextAction()).isEqualTo("安排方案演示");
				assertThat(createdXingchen.primaryContactPhone()).isEqualTo("021-60001234");
				long countAfterFirstConfirm = countCustomers(scopedDs, orgA);
				assertThat(countAfterFirstConfirm).isEqualTo(2L);

				// 验收项 #8：重复确认（同 jobId、同幂等键、同参数）返回已提交结果，绝不重复写入
				var replayRes = importService.confirm(admin, confirmReq1);
				assertThat(replayRes.status()).isEqualTo("COMPLETED");
				assertThat(replayRes.importedCount()).isEqualTo(1);
				assertThat(countCustomers(scopedDs, orgA)).isEqualTo(2L);

				// =========================================================================
				// 验收项 #9：幂等键跨任务复用与变更参数复用均返回 409 Conflict
				// =========================================================================
				var secondPreview = importService.preview(admin, "job2.csv", "客户名称\n独立新客户\n".getBytes(StandardCharsets.UTF_8));
				assertThatThrownBy(() -> importService.confirm(admin, new CustomerImportConfirmRequest(
						secondPreview.jobId(), "idem-e2e-1", List.of(), false, List.of())))
						.isInstanceOf(ResponseStatusException.class)
						.hasMessageContaining("409 CONFLICT");
				assertThatThrownBy(() -> importService.confirm(admin, new CustomerImportConfirmRequest(
						xlsxPreview.jobId(), "idem-e2e-1", List.of(2), false, List.of())))
						.isInstanceOf(ResponseStatusException.class)
						.hasMessageContaining("409 CONFLICT");
				assertThat(countCustomers(scopedDs, orgA)).isEqualTo(2L);

				// =========================================================================
				// 验收项 #6：5000 行预览可访问最后一页并按状态筛选超出第 200 行的疑似重复记录
				// =========================================================================
				var sb5000 = new StringBuilder("客户名称,联系人邮箱,联系人电话\n");
				for (int i = 1; i <= 5000; i++) {
					if (i == 4990) {
						sb5000.append("云岚科技有限公司,fuzzy@yunlan.com,021-99994990\n");
					}
					else {
						sb5000.append("五千批客户").append(i).append(",b").append(i).append("@batch.local,010-7000").append(i).append('\n');
					}
				}
				var preview5000 = importService.preview(admin, "batch_5000.csv", sb5000.toString().getBytes(StandardCharsets.UTF_8));
				assertThat(preview5000.totalRows()).isEqualTo(5000);
				assertThat(preview5000.suspectedDuplicateRows()).isGreaterThanOrEqualTo(1);
				var lastPage = importService.listPreviewRows(admin, preview5000.jobId(), "ALL", 99, 50);
				assertThat(lastPage.totalElements()).isEqualTo(5000);
				assertThat(lastPage.content()).hasSize(50);
				assertThat(lastPage.content().get(49).lineNumber()).isEqualTo(5001);
				assertThat(lastPage.content().get(49).customerName()).isEqualTo("五千批客户5000");
				var suspectPage = importService.listPreviewRows(admin, preview5000.jobId(), "SUSPECTED_DUPLICATE", 0, 50);
				assertThat(suspectPage.content()).anyMatch(r -> r.lineNumber() == 4991);

				// =========================================================================
				// 验收项 #10：并发修改客户不会被静默覆盖（预览后被他人修改，确认时触发版本冲突并保留他人修改）
				// =========================================================================
				var conflictPreview = importService.preview(admin, "conflict.csv",
						"客户名称,企业官网\n云岚科技,https://stale-import.example.com\n".getBytes(StandardCharsets.UTF_8));
				// 预览后，另一位成员（李强）在真实 DB 中修改了该客户官网 -> version 3 -> 4
				var currentBeforeConcurrentEdit = customerService.findCustomer(otherMember, existingCustomerId);
				customerService.updateCustomer(otherMember, existingCustomerId, new CustomerUpsertRequest(
						currentBeforeConcurrentEdit.name(),
						"https://concurrent-human-edit.example.com",
						currentBeforeConcurrentEdit.industry(),
						currentBeforeConcurrentEdit.employeeRange(),
						currentBeforeConcurrentEdit.stage(),
						currentBeforeConcurrentEdit.status(),
						currentBeforeConcurrentEdit.source(),
						currentBeforeConcurrentEdit.ownerMemberId(),
						currentBeforeConcurrentEdit.score(),
						currentBeforeConcurrentEdit.estimatedValue(),
						currentBeforeConcurrentEdit.nextAction(),
						currentBeforeConcurrentEdit.nextFollowUpAt(),
						currentBeforeConcurrentEdit.primaryContact().name(),
						currentBeforeConcurrentEdit.primaryContact().email(),
						currentBeforeConcurrentEdit.primaryContact().phone()));
				assertThatThrownBy(() -> importService.confirm(admin, new CustomerImportConfirmRequest(
						conflictPreview.jobId(), "idem-conflict-1", List.of(), true, List.of(2))))
						.isInstanceOf(OptimisticLockingFailureException.class)
						.hasMessageContaining("版本冲突");
				// 验证并发人工修改丝毫未被静默覆盖！
				var afterConflict = customerService.findCustomer(admin, existingCustomerId);
				assertThat(afterConflict.website()).isEqualTo("https://concurrent-human-edit.example.com");
				assertThat(afterConflict.version()).isEqualTo(4L);

				// =========================================================================
				// 验收项 #11：finishJob 影响行数为 0 时，真实 PostgreSQL 中的客户写入一并回滚
				// =========================================================================
				long countBeforeRollback = countCustomers(scopedDs, orgA);
				var rollbackPreview = importService.preview(admin, "rollback.csv",
						"客户名称,联系人邮箱\n必须回滚客户A,rb1@test.local\n必须回滚客户B,rb2@test.local\n".getBytes(StandardCharsets.UTF_8));
				forceZeroFinishJobId.set(rollbackPreview.jobId());
				try {
					assertThatThrownBy(() -> importService.confirm(admin, new CustomerImportConfirmRequest(
							rollbackPreview.jobId(), "idem-rollback-1", List.of(), false, List.of())))
							.isInstanceOf(IllegalStateException.class)
							.hasMessageContaining("影响行数=0");
				}
				finally {
					forceZeroFinishJobId.set(null);
				}
				// 核心断言：真实 PostgreSQL 中客户表行数完全不变，零部分写入！且 FAILED 任务统计互斥合计等于 totalRows
				assertThat(countCustomers(scopedDs, orgA)).isEqualTo(countBeforeRollback);
				var rolledBackJob = realImportMapper.selectJob(orgA, rollbackPreview.jobId());
				assertThat(rolledBackJob.status()).isEqualTo("FAILED");
				assertThat(rolledBackJob.totalRows()).isEqualTo(2);
				assertThat(rolledBackJob.importedCount()).isZero();
				assertThat(rolledBackJob.updatedCount()).isZero();
				assertThat(rolledBackJob.skippedCount()).isZero();
				assertThat(rolledBackJob.failedCount()).isEqualTo(2);
				assertThat(rolledBackJob.importedCount() + rolledBackJob.updatedCount()
						+ rolledBackJob.skippedCount() + rolledBackJob.failedCount())
						.isEqualTo(rolledBackJob.totalRows());

				// =========================================================================
				// 验收项 #12：已批准 SUSPECTED_DUPLICATE 在确认前出现精确重复时阻止重复创建
				// =========================================================================
				var suspectPreview = importService.preview(admin, "suspect_recheck.csv",
						"客户名称,联系人邮箱\n云岚科技有限公司,new@yunlan-dup.com\n".getBytes(StandardCharsets.UTF_8));
				assertThat(suspectPreview.suspectedDuplicateRows()).isEqualTo(1);
				// 在确认之前，系统中先写入了同名精确客户 "云岚科技有限公司"
				customerService.createCustomer(admin, new CustomerUpsertRequest(
						"云岚科技有限公司", null, "工业制造", null,
						CustomerStage.LEAD, CustomerStatus.ACTIVE, CustomerSource.MANUAL,
						member1, 60, BigDecimal.TEN, null, null, null, null, null));
				long countBeforeSuspectConfirm = countCustomers(scopedDs, orgA);

				var suspectConfirmRes = importService.confirm(admin, new CustomerImportConfirmRequest(
						suspectPreview.jobId(), "idem-suspect-recheck", List.of(2), false, List.of()));
				assertThat(suspectConfirmRes.importedCount()).isZero();
				assertThat(suspectConfirmRes.skippedCount()).isEqualTo(1);
				var suspectErrors = importService.exportJobErrors(admin, suspectPreview.jobId(), "csv");
				var suspectRows = SpreadsheetCodec.readTable(suspectErrors.filename(), suspectErrors.bytes(), 10, 4000).rows();
				assertThat(suspectRows).hasSize(1);
				assertThat(suspectRows.get(0).cells().get(4)).contains("执行前复核");
				assertThat(countCustomers(scopedDs, orgA)).isEqualTo(countBeforeSuspectConfirm);

				// =========================================================================
				// P1 #3 附加实库验证：双任务并发导入同一新客户通过 pg_advisory_xact_lock 串行化，仅创建 1 条
				// =========================================================================
				var racePreview1 = importService.preview(admin, "race1.csv", "客户名称,联系人邮箱\n并发竞争客户,race@corp.local\n".getBytes(StandardCharsets.UTF_8));
				var racePreview2 = importService.preview(admin, "race2.csv", "客户名称,联系人邮箱\n并发竞争客户,race@corp.local\n".getBytes(StandardCharsets.UTF_8));
				long countBeforeRace = countCustomers(scopedDs, orgA);
				var executor = Executors.newFixedThreadPool(2);
				try {
					var ready = new CountDownLatch(2);
					var go = new CountDownLatch(1);
					Future<CustomerImportJobResponse> f1 = executor.submit(() -> {
						ready.countDown();
						go.await();
						return importService.confirm(admin, new CustomerImportConfirmRequest(racePreview1.jobId(), "idem-race-a", List.of(), false, List.of()));
					});
					Future<CustomerImportJobResponse> f2 = executor.submit(() -> {
						ready.countDown();
						go.await();
						return importService.confirm(admin, new CustomerImportConfirmRequest(racePreview2.jobId(), "idem-race-b", List.of(), false, List.of()));
					});
					ready.await();
					go.countDown();
					var r1 = f1.get();
					var r2 = f2.get();
					assertThat(r1.importedCount() + r2.importedCount()).isEqualTo(1);
					assertThat(r1.skippedCount() + r2.skippedCount()).isEqualTo(1);
					assertThat(countCustomers(scopedDs, orgA)).isEqualTo(countBeforeRace + 1);
				}
				finally {
					executor.shutdownNow();
				}

				// =========================================================================
				// P1 #3 附加实库验证：清理任务绝不删除有效租约 PROCESSING 任务；过期租约 PROCESSING 回收为 FAILED
				// =========================================================================
				UUID activeProcId = UUID.randomUUID();
				UUID staleProcId = UUID.randomUUID();
				UUID expiredPreviewId = UUID.randomUUID();
				try (var conn = scopedDs.getConnection()) {
					conn.setAutoCommit(true);
					// 即使 expires_at 已过去，但仍在有效租约内的 PROCESSING 任务绝不能被删除！
					exec(conn, "INSERT INTO customer_import_job(id, organization_id, created_by_member_id, filename, file_sha256, status, created_at, expires_at, lease_expires_at) VALUES (?, ?, ?, 'active.csv', repeat('1', 64), 'PROCESSING', ?, ?, ?)",
							activeProcId, orgA, member1, Timestamp.from(fixedNow.minusSeconds(7200)), Timestamp.from(fixedNow.minusSeconds(60)), Timestamp.from(fixedNow.plusSeconds(300)));
					// 租约已过期的 PROCESSING 任务应回收为 FAILED（而非直接物理删除），且统计口径互斥（failed_count = total_rows, skipped_count = 0）
					exec(conn, "INSERT INTO customer_import_job(id, organization_id, created_by_member_id, filename, file_sha256, status, total_rows, created_at, expires_at, lease_expires_at) VALUES (?, ?, ?, 'stale.csv', repeat('2', 64), 'PROCESSING', 5, ?, ?, ?)",
							staleProcId, orgA, member1, Timestamp.from(fixedNow.minusSeconds(7200)), Timestamp.from(fixedNow.plusSeconds(3600)), Timestamp.from(fixedNow.minusSeconds(60)));
					// 过期 PREVIEWED 任务应被清理
					exec(conn, "INSERT INTO customer_import_job(id, organization_id, created_by_member_id, filename, file_sha256, status, created_at, expires_at) VALUES (?, ?, ?, 'old.csv', repeat('3', 64), 'PREVIEWED', ?, ?)",
							expiredPreviewId, orgA, member1, Timestamp.from(fixedNow.minusSeconds(7200)), Timestamp.from(fixedNow.minusSeconds(60)));
				}
				importService.purgeExpiredJobs();
				assertThat(realImportMapper.selectJob(orgA, activeProcId)).isNotNull();
				assertThat(realImportMapper.selectJob(orgA, activeProcId).status()).isEqualTo("PROCESSING");
				var reclaimedStaleJob = realImportMapper.selectJob(orgA, staleProcId);
				assertThat(reclaimedStaleJob).isNotNull();
				assertThat(reclaimedStaleJob.status()).isEqualTo("FAILED");
				assertThat(reclaimedStaleJob.importedCount()).isZero();
				assertThat(reclaimedStaleJob.updatedCount()).isZero();
				assertThat(reclaimedStaleJob.skippedCount()).isZero();
				assertThat(reclaimedStaleJob.failedCount()).isEqualTo(5);
				assertThat(realImportMapper.selectJob(orgA, expiredPreviewId)).isNull();

				// =========================================================================
				// 验收项 #13：超过原导出上限（>5000 条）的商机预测明细可以流式完整导出，truncated=false
				// =========================================================================
				UUID expCustomerId = UUID.randomUUID();
				try (var conn = scopedDs.getConnection()) {
					conn.setAutoCommit(true);
					exec(conn, "INSERT INTO customer(id, organization_id, name, stage, status, source, owner_member_id, created_at) VALUES (?, ?, '大数据客户', 'PROPOSAL', 'ACTIVE', 'CRM', ?, ?)",
							expCustomerId, orgExport, memberExport, Timestamp.from(mid));
					exec(conn, """
							INSERT INTO opportunity(
								id, organization_id, customer_id, owner_member_id, name, stage, status,
								amount, currency, probability, expected_close_date, attributes, created_at
							)
							SELECT gen_random_uuid(), ?, ?, ?, '大批量商机-' || gs, 'PROPOSAL', 'OPEN',
								1000.00, 'CNY', 50, DATE '2026-12-15', '{"forecastCategory":"PIPELINE"}'::jsonb, ?
							FROM generate_series(1, 5050) AS gs
							""", orgExport, expCustomerId, memberExport, Timestamp.from(mid));
				}
				var streamingExport = forecastService.prepareForecastExport(
						exportAdmin, ForecastPeriodType.QUARTER, "2026-Q4", null, null, null, "CNY", "ALL", "csv");
				assertThat(streamingExport.truncated()).isFalse();
				assertThat(streamingExport.totalRows()).isEqualTo(5050);
				var exportOut = new ByteArrayOutputStream();
				streamingExport.body().writeTo(exportOut);
				var parsedExport = SpreadsheetCodec.readTable(streamingExport.filename(), exportOut.toByteArray(), 6000, 4000);
				assertThat(parsedExport.rows()).hasSize(5050);
				var exportedOppNames = new HashSet<String>();
				for (var row : parsedExport.rows()) {
					exportedOppNames.add(row.cells().get(0));
				}
				assertThat(exportedOppNames).hasSize(5050);
				assertThat(exportedOppNames).isEqualTo(loadOpportunityNames(scopedDs, orgExport));

				// =========================================================================
				// P1-04 实库回归：预测导出严格保留 bucket 与 ownerId 筛选条件（含 LOST 仅导已输单）
				// =========================================================================
				var lostExport = forecastService.prepareForecastExport(
						admin, ForecastPeriodType.QUARTER, "2026-Q4", null, null, member1, "CNY", "LOST", "csv");
				var lostOut = new ByteArrayOutputStream();
				lostExport.body().writeTo(lostOut);
				var parsedLost = SpreadsheetCodec.readTable(lostExport.filename(), lostOut.toByteArray(), 100, 4000);
				assertThat(parsedLost.rows()).hasSize(1);
				assertThat(parsedLost.rows().get(0).cells().get(0)).isEqualTo("已输单");

				var commitExport = forecastService.prepareForecastExport(
						admin, ForecastPeriodType.QUARTER, "2026-Q4", null, null, member1, "CNY", "COMMIT", "csv");
				var commitOut = new ByteArrayOutputStream();
				commitExport.body().writeTo(commitOut);
				var parsedCommit = SpreadsheetCodec.readTable(commitExport.filename(), commitOut.toByteArray(), 100, 4000);
				assertThat(parsedCommit.rows()).hasSize(1);
				assertThat(parsedCommit.rows().get(0).cells().get(0)).isEqualTo("承诺商机");

				var otherOwnerWonExport = forecastService.prepareForecastExport(
						admin, ForecastPeriodType.QUARTER, "2026-Q4", null, null, member2, "CNY", "WON", "csv");
				var otherOwnerOut = new ByteArrayOutputStream();
				otherOwnerWonExport.body().writeTo(otherOwnerOut);
				var parsedOtherWon = SpreadsheetCodec.readTable(otherOwnerWonExport.filename(), otherOwnerOut.toByteArray(), 100, 4000);
				assertThat(parsedOtherWon.rows()).isEmpty();

				// =========================================================================
				// P1-01 实库回归（复现实验）：20,001 条完全相同 updated_at 的客户导出，0 重复 0 遗漏
				// =========================================================================
				UUID orgSameTs = UUID.randomUUID();
				UUID userSameTs = UUID.randomUUID();
				UUID memberSameTs = UUID.randomUUID();
				try (var conn = scopedDs.getConnection()) {
					conn.setAutoCommit(true);
					exec(conn, "INSERT INTO organization(id, slug, name, timezone) VALUES (?, 'org-20k', '两万客户导出租户', 'Asia/Shanghai')", orgSameTs);
					exec(conn, "INSERT INTO app_user(id, email, display_name, auth_provider, auth_subject) VALUES (?, 'u20k@exp.local', '压测管理员', 'LOCAL', 'u20k')", userSameTs);
					exec(conn, "INSERT INTO organization_member(id, organization_id, user_id, role, status) VALUES (?, ?, ?, 'ADMIN', 'ACTIVE')", memberSameTs, orgSameTs, userSameTs);
					exec(conn, """
							INSERT INTO customer(
								id, organization_id, owner_member_id, name, stage, status, source, created_at, updated_at
							)
							SELECT gen_random_uuid(), ?, ?, '同时间戳客户-' || lpad(gs::text, 5, '0'), 'LEAD', 'ACTIVE', 'IMPORT', ?, ?
							FROM generate_series(1, 20001) AS gs
							""", orgSameTs, memberSameTs, Timestamp.from(mid), Timestamp.from(mid));
				}
				var sameTsAdmin = principal(orgSameTs, memberSameTs, "ADMIN", "压测管理员");
				var custExport = importService.prepareCustomerExport(sameTsAdmin, "", null, CustomerStatus.ACTIVE, "csv");
				var custExportOut = new ByteArrayOutputStream();
				custExport.body().writeTo(custExportOut);
				var parsedCust = SpreadsheetCodec.readTable(custExport.filename(), custExportOut.toByteArray(), 25000, 4000);
				assertThat(parsedCust.rows()).hasSize(20001);
				var exportedCustNames = new HashSet<String>();
				for (var row : parsedCust.rows()) {
					exportedCustNames.add(row.cells().get(0));
				}
				assertThat(exportedCustNames).hasSize(20001);
				assertThat(exportedCustNames).isEqualTo(loadCustomerNames(scopedDs, orgSameTs));

				// =========================================================================
				// P1-01 并发快照回归：导出首批字节后并发 UPDATE/INSERT 仍保持快照一致，无漂移重复或漏行
				// =========================================================================
				UUID orgSnap = UUID.randomUUID();
				UUID userSnap = UUID.randomUUID();
				UUID memberSnap = UUID.randomUUID();
				Instant snapBase = Instant.parse("2026-12-01T00:00:00Z");
				try (var conn = scopedDs.getConnection()) {
					conn.setAutoCommit(true);
					exec(conn, "INSERT INTO organization(id, slug, name, timezone) VALUES (?, 'org-snap', '快照一致性租户', 'Asia/Shanghai')", orgSnap);
					exec(conn, "INSERT INTO app_user(id, email, display_name, auth_provider, auth_subject) VALUES (?, 'snap@exp.local', '快照管理员', 'LOCAL', 'usnap')", userSnap);
					exec(conn, "INSERT INTO organization_member(id, organization_id, user_id, role, status) VALUES (?, ?, ?, 'ADMIN', 'ACTIVE')", memberSnap, orgSnap, userSnap);
					exec(conn, """
							INSERT INTO customer(
								id, organization_id, owner_member_id, name, stage, status, source, created_at, updated_at
							)
							SELECT gen_random_uuid(), ?, ?, '快照客户-' || lpad(gs::text, 4, '0'), 'LEAD', 'ACTIVE', 'IMPORT',
								?, ?::timestamptz + (gs * interval '1 second')
							FROM generate_series(1, 1200) AS gs
							""", orgSnap, memberSnap, Timestamp.from(snapBase), Timestamp.from(snapBase));
				}
				var snapBeforeNames = loadCustomerNames(scopedDs, orgSnap);
				assertThat(snapBeforeNames).hasSize(1200);
				var snapAdmin = principal(orgSnap, memberSnap, "ADMIN", "快照管理员");
				var snapStream = importService.prepareCustomerExport(snapAdmin, "", null, CustomerStatus.ACTIVE, "csv");
				var mutated = new AtomicBoolean(false);
				var snapBaos = new ByteArrayOutputStream();
				var mutatingOut = new OutputStream() {
					@Override
					public void write(int b) throws IOException {
						snapBaos.write(b);
						maybeMutate();
					}

					@Override
					public void write(byte[] b, int off, int len) throws IOException {
						snapBaos.write(b, off, len);
						maybeMutate();
					}

					private void maybeMutate() {
						if (snapBaos.size() > 8192 && mutated.compareAndSet(false, true)) {
							try (var c2 = scopedDs.getConnection()) {
								c2.setAutoCommit(true);
								exec(c2, "UPDATE customer SET updated_at = ? WHERE organization_id = ? AND name = '快照客户-0001'",
										Timestamp.from(snapBase.plusSeconds(99999)), orgSnap);
								exec(c2, "INSERT INTO customer(id, organization_id, owner_member_id, name, stage, status, source, created_at, updated_at) VALUES (?, ?, ?, '并发新增客户', 'LEAD', 'ACTIVE', 'MANUAL', ?, ?)",
										UUID.randomUUID(), orgSnap, memberSnap, Timestamp.from(snapBase.plusSeconds(99999)), Timestamp.from(snapBase.plusSeconds(99999)));
							}
							catch (Exception ex) {
								throw new RuntimeException(ex);
							}
						}
					}
				};
				snapStream.body().writeTo(mutatingOut);
				assertThat(mutated.get()).isTrue();
				var parsedSnap = SpreadsheetCodec.readTable(snapStream.filename(), snapBaos.toByteArray(), 2000, 4000);
				assertThat(parsedSnap.rows()).hasSize(1200);
				var exportedSnapNames = new HashSet<String>();
				for (var row : parsedSnap.rows()) {
					exportedSnapNames.add(row.cells().get(0));
				}
				assertThat(exportedSnapNames).isEqualTo(snapBeforeNames);

				// =========================================================================
				// P2-01 实库回归：audit_event 表真实记录 STARTED / SUCCEEDED / INTERRUPTED
				// =========================================================================
				var successAuditResults = loadAuditResultsForAction(scopedDs, orgSameTs, "CUSTOMER_EXPORT");
				assertThat(successAuditResults).containsExactly("STARTED", "SUCCEEDED");
				try (var conn = scopedDs.getConnection();
						var ps = conn.prepareStatement("SELECT (metadata->>'writtenRows')::bigint FROM audit_event WHERE organization_id = ? AND action = 'CUSTOMER_EXPORT' AND result = 'SUCCEEDED' LIMIT 1")) {
					ps.setObject(1, orgSameTs);
					try (var rs = ps.executeQuery()) {
						assertThat(rs.next()).isTrue();
						assertThat(rs.getLong(1)).isEqualTo(20001L);
					}
				}
				var interruptedCustExport = importService.prepareCustomerExport(exportAdmin, "", null, CustomerStatus.ACTIVE, "csv");
				var disconnectWrites = new AtomicInteger(0);
				assertThatThrownBy(() -> interruptedCustExport.body().writeTo(new OutputStream() {
					@Override
					public void write(int b) throws IOException {
						if (disconnectWrites.incrementAndGet() > 5) {
							throw new SocketException("Broken pipe");
						}
					}
				})).isInstanceOf(SocketException.class);
				assertThat(loadAuditResultsForAction(scopedDs, orgExport, "CUSTOMER_EXPORT"))
						.containsExactly("STARTED", "INTERRUPTED");

				// 验证非断连异常记录 STARTED + FAILED（不存在 SUCCEEDED）
				var failedCustExport = importService.prepareCustomerExport(exportAdmin, "", null, CustomerStatus.ACTIVE, "csv");
				var failWrites = new AtomicInteger(0);
				assertThatThrownBy(() -> failedCustExport.body().writeTo(new OutputStream() {
					@Override
					public void write(int b) throws IOException {
						if (failWrites.incrementAndGet() > 5) {
							throw new IOException("simulated disk serializer error");
						}
					}
				})).isInstanceOf(IOException.class)
						.hasMessageContaining("simulated disk serializer error");
				assertThat(loadAuditResultsForAction(scopedDs, orgExport, "CUSTOMER_EXPORT"))
						.containsExactly("STARTED", "INTERRUPTED", "STARTED", "FAILED");

				// =========================================================================
				// P2-02 实库回归：MULTI_EXACT_MATCH 即使被请求强行勾选也绝不新增
				// =========================================================================
				UUID multiOrg = UUID.randomUUID();
				UUID multiUser = UUID.randomUUID();
				UUID multiMember = UUID.randomUUID();
				try (var conn = scopedDs.getConnection()) {
					conn.setAutoCommit(true);
					exec(conn, "INSERT INTO organization(id, slug, name, timezone) VALUES (?, 'org-multi', '多匹配冲突租户', 'Asia/Shanghai')", multiOrg);
					exec(conn, "INSERT INTO app_user(id, email, display_name, auth_provider, auth_subject) VALUES (?, 'multi@exp.local', '冲突管理员', 'LOCAL', 'umulti')", multiUser);
					exec(conn, "INSERT INTO organization_member(id, organization_id, user_id, role, status) VALUES (?, ?, ?, 'ADMIN', 'ACTIVE')", multiMember, multiOrg, multiUser);
					UUID c1 = UUID.randomUUID();
					UUID c2 = UUID.randomUUID();
					exec(conn, "INSERT INTO customer(id, organization_id, owner_member_id, name, stage, status, source) VALUES (?, ?, ?, '冲突公司甲', 'LEAD', 'ACTIVE', 'MANUAL')", c1, multiOrg, multiMember);
					exec(conn, "INSERT INTO customer(id, organization_id, owner_member_id, name, stage, status, source) VALUES (?, ?, ?, '冲突公司乙', 'LEAD', 'ACTIVE', 'MANUAL')", c2, multiOrg, multiMember);
					exec(conn, "INSERT INTO customer_contact(id, organization_id, customer_id, full_name, email, is_primary) VALUES (?, ?, ?, '联系人', 'dup@multi.local', true)", UUID.randomUUID(), multiOrg, c2);
				}
				var multiAdmin = principal(multiOrg, multiMember, "ADMIN", "冲突管理员");
				var multiPreview = importService.preview(multiAdmin, "multi.csv",
						"客户名称,联系人邮箱\n冲突公司甲,dup@multi.local\n".getBytes(StandardCharsets.UTF_8));
				assertThat(multiPreview.rows().get(0).status()).isEqualTo("SUSPECTED_DUPLICATE");
				assertThat(multiPreview.rows().get(0).duplicateKind()).isEqualTo("MULTI_EXACT_MATCH");
				var multiConfirm = importService.confirm(multiAdmin, new CustomerImportConfirmRequest(
						multiPreview.jobId(), "idem-multi", List.of(2), false, List.of()));
				assertThat(multiConfirm.importedCount()).isZero();
				assertThat(multiConfirm.skippedCount()).isEqualTo(1);
				assertThat(countCustomers(scopedDs, multiOrg)).isEqualTo(2L);

				// =========================================================================
				// P1-03 实库回归：销售目标严格乐观锁（空版本拒绝覆盖 + 双线程并发创建/更新）
				// =========================================================================
				var createdTarget = forecastService.upsertTarget(admin, new SalesTargetUpsertRequest(
						"TEAM", null, "MONTH", "2026-12", new BigDecimal("500000.00"), "CNY", null));
				assertThat(createdTarget.version()).isZero();
				assertThatThrownBy(() -> forecastService.upsertTarget(admin, new SalesTargetUpsertRequest(
						"TEAM", null, "MONTH", "2026-12", new BigDecimal("400000.00"), "CNY", null)))
						.isInstanceOf(OptimisticLockingFailureException.class);
				var updatedTarget = forecastService.upsertTarget(admin, new SalesTargetUpsertRequest(
						"TEAM", null, "MONTH", "2026-12", new BigDecimal("600000.00"), "CNY", 0L));
				assertThat(updatedTarget.version()).isEqualTo(1L);
				assertThatThrownBy(() -> forecastService.upsertTarget(admin, new SalesTargetUpsertRequest(
						"TEAM", null, "MONTH", "2026-12", new BigDecimal("700000.00"), "CNY", 0L)))
						.isInstanceOf(OptimisticLockingFailureException.class);

				// 双线程并发创建同一目标 -> 仅 1 成功，另 1 明确抛出 OptimisticLockingFailureException
				var targetPool = Executors.newFixedThreadPool(2);
				try {
					var ready = new CountDownLatch(2);
					var go = new CountDownLatch(1);
					var okCount = new AtomicInteger(0);
					var conflictCount = new AtomicInteger(0);
					Runnable createTask = () -> {
						ready.countDown();
						try {
							go.await();
							forecastService.upsertTarget(admin, new SalesTargetUpsertRequest(
									"OWNER", member2, "YEAR", "2026", new BigDecimal("880000.00"), "CNY", null));
							okCount.incrementAndGet();
						}
						catch (OptimisticLockingFailureException expected) {
							conflictCount.incrementAndGet();
						}
						catch (InterruptedException ie) {
							Thread.currentThread().interrupt();
						}
					};
					var tf1 = targetPool.submit(createTask);
					var tf2 = targetPool.submit(createTask);
					ready.await();
					go.countDown();
					tf1.get();
					tf2.get();
					assertThat(okCount.get()).isEqualTo(1);
					assertThat(conflictCount.get()).isEqualTo(1);

					// 双线程同版本 (version=1) 并发更新 TEAM / MONTH / 2026-12 -> 仅 1 成功（version->2），1 报 409 冲突
					var updReady = new CountDownLatch(2);
					var updGo = new CountDownLatch(1);
					var updOk = new AtomicInteger(0);
					var updConflict = new AtomicInteger(0);
					var updFutures = new ArrayList<Future<?>>();
					for (int idx = 0; idx < 2; idx++) {
						final BigDecimal nextAmt = idx == 0 ? new BigDecimal("710000.00") : new BigDecimal("720000.00");
						updFutures.add(targetPool.submit(() -> {
							updReady.countDown();
							try {
								updGo.await();
								var saved = forecastService.upsertTarget(admin, new SalesTargetUpsertRequest(
										"TEAM", null, "MONTH", "2026-12", nextAmt, "CNY", 1L));
								assertThat(saved.version()).isEqualTo(2L);
								updOk.incrementAndGet();
							}
							catch (OptimisticLockingFailureException expected) {
								updConflict.incrementAndGet();
							}
							catch (InterruptedException ie) {
								Thread.currentThread().interrupt();
							}
						}));
					}
					updReady.await();
					updGo.countDown();
					for (var uf : updFutures) {
						uf.get();
					}
					assertThat(updOk.get()).isEqualTo(1);
					assertThat(updConflict.get()).isEqualTo(1);
				}
				finally {
					targetPool.shutdownNow();
				}

				// =========================================================================
				// 回归保留：Forecast §5.6 + Analytics 多币种 + 防 300% 回复率 + 去重漏斗 + 下钻 + 跨租户隔离
				// =========================================================================
				var summary = forecastMapper.selectSummary(orgA, null, "CNY", LocalDate.of(2026, 10, 1), LocalDate.of(2026, 12, 31), start, end);
				assertThat(summary.wonAmount()).isEqualByComparingTo("200000");
				assertThat(summary.commitAmount()).isEqualByComparingTo("300000");
				assertThat(summary.bestCaseAmount()).isEqualByComparingTo("500000");
				assertThat(summary.weightedPipelineAmount()).isEqualByComparingTo("370000");
				assertThat(summary.excludedOtherCurrencyCount()).isEqualTo(1);

				var targetId = UUID.randomUUID();
				forecastMapper.insertTarget(targetId, orgA, "TEAM", null, "QUARTER", "2026-Q4",
						LocalDate.of(2026, 10, 1), LocalDate.of(2026, 12, 31), new BigDecimal("1000000.00"), "CNY", member1, mid);
				assertThat(forecastMapper.selectTargets(orgA, "QUARTER", "2026-Q4", "CNY")).hasSize(1);

				var salesMetrics = analyticsMapper.selectSalesMetrics(orgA, null, "CNY", LocalDate.of(2026, 10, 1), LocalDate.of(2026, 12, 31), LocalDate.of(2026, 12, 22), start, end);
				assertThat(salesMetrics.wonAmount()).isEqualByComparingTo("200000");
				assertThat(salesMetrics.excludedOtherCurrencyWonCount()).isEqualTo(1);

				var aiMetrics = analyticsMapper.selectAiMetrics(orgA, null, start, end);
				assertThat(aiMetrics.costCurrencyCount()).isEqualTo(2);
				assertThat(aiMetrics.modelCostAmount()).isNull();
				assertThat(analyticsMapper.selectModelCostByCurrency(orgA, null, start, end)).hasSize(2);

				var outreach = analyticsMapper.selectOutreachMetrics(orgA, null, start, end);
				assertThat(outreach.successfulOutreachCount()).isEqualTo(1);
				assertThat(outreach.repliedOutreachCount()).isEqualTo(1);
				assertThat(outreach.validReplyCount()).isEqualTo(3);

				var funnel = analyticsMapper.selectFunnelCounts(orgA, null, start, end);
				assertThat(funnel.opportunitiesIdentified()).isEqualTo(1);
				assertThat(funnel.suggestionsCreated()).isEqualTo(1);
				assertThat(funnel.approvalsApproved()).isEqualTo(1);
				assertThat(funnel.outreachSent()).isEqualTo(1);
				assertThat(funnel.customerReplied()).isEqualTo(1);

				var details = analyticsMapper.selectFunnelDetails(Page.of(1, 20), orgA, null, "APPROVED", start, end);
				assertThat(details.getRecords()).hasSize(1);
				assertThat(details.getRecords().get(0).approvalStatus()).isEqualTo("APPROVED");

				// 同一客户的新动作没有审批记录，不能让已有的通过、触达、回复阶段倒退。
				try (var conn = scopedDs.getConnection()) {
					exec(conn, """
							INSERT INTO action_request(id, organization_id, run_id, customer_id, requested_by_member_id,
							    action_type, risk_level, status, tool_name, tool_version, reason, payload, payload_hash,
							    requires_approval, policy_decision, idempotency_key, created_at)
							VALUES (?, ?, ?, ?, ?, 'ADD_NOTE', 'LOW', 'SUCCEEDED', 'note.add', '1', '备注', '{}',
							    repeat('c', 64), false, 'ALLOW', 'note-after-approval', ?)
							""", UUID.randomUUID(), orgA, run1, existingCustomerId, member1, Timestamp.from(mid.plusSeconds(60)));
					assertThat(analyticsMapper.selectFunnelCounts(orgA, null, start, end)).isEqualTo(funnel);
					exec(conn, "UPDATE mail_message SET action_request_id = NULL WHERE id = ?", outMail);
					var unsent = analyticsMapper.selectFunnelCounts(orgA, null, start, end);
					assertThat(unsent.approvalsApproved()).isEqualTo(1);
					assertThat(unsent.outreachSent()).isZero();
					assertThat(analyticsMapper.selectFunnelDetails(Page.of(1, 20), orgA, null, "APPROVED", start, end)
							.getRecords()).extracting(row -> row.actionRequestId()).containsExactly(action1);
					exec(conn, "UPDATE mail_message SET action_request_id = ? WHERE id = ?", action1, outMail);
				}

				assertThat(realImportMapper.selectJob(orgB, xlsxPreview.jobId())).isNull();

				// =========================================================================
				// 第四轮 P2 实库回归：预测导出三个工作表（汇总 / 团队成员 / 商机明细）共享同一 REPEATABLE_READ 快照
				// =========================================================================
				UUID orgSnapForecast = UUID.randomUUID();
				UUID userSnapForecast = UUID.randomUUID();
				UUID memberSnapForecast = UUID.randomUUID();
				UUID custSnapForecast = UUID.randomUUID();
				UUID oppWonSnap = UUID.randomUUID();
				UUID oppCommitSnap = UUID.randomUUID();
				try (var conn = scopedDs.getConnection()) {
					conn.setAutoCommit(true);
					exec(conn, "INSERT INTO organization(id, slug, name, timezone) VALUES (?, 'org-fc-snap', '预测快照租户', 'Asia/Shanghai')", orgSnapForecast);
					exec(conn, "INSERT INTO app_user(id, email, display_name, auth_provider, auth_subject) VALUES (?, 'fcsnap@exp.local', '快照销售', 'LOCAL', 'ufcsnap')", userSnapForecast);
					exec(conn, "INSERT INTO organization_member(id, organization_id, user_id, role, status) VALUES (?, ?, ?, 'ADMIN', 'ACTIVE')", memberSnapForecast, orgSnapForecast, userSnapForecast);
					exec(conn, "INSERT INTO customer(id, organization_id, owner_member_id, name, stage, status, source, created_at) VALUES (?, ?, ?, '快照客户', 'PROPOSAL', 'ACTIVE', 'CRM', ?)",
							custSnapForecast, orgSnapForecast, memberSnapForecast, Timestamp.from(mid));
					exec(conn, "INSERT INTO sales_target(id, organization_id, scope_type, owner_member_id, period_type, period_key, period_start, period_end, target_amount, currency, created_by_member_id, updated_by_member_id, created_at, updated_at, version) VALUES (?, ?, 'TEAM', NULL, 'QUARTER', '2026-Q4', DATE '2026-10-01', DATE '2026-12-31', 1000000.00, 'CNY', ?, ?, ?, ?, 0)",
							UUID.randomUUID(), orgSnapForecast, memberSnapForecast, memberSnapForecast, Timestamp.from(mid), Timestamp.from(mid));
					exec(conn, "INSERT INTO opportunity(id, organization_id, customer_id, owner_member_id, name, stage, status, amount, currency, probability, closed_at, created_at) VALUES (?, ?, ?, ?, '快照已赢单', 'WON', 'WON', 200000.00, 'CNY', 100, ?, ?)",
							oppWonSnap, orgSnapForecast, custSnapForecast, memberSnapForecast, Timestamp.from(mid), Timestamp.from(mid));
					exec(conn, "INSERT INTO opportunity(id, organization_id, customer_id, owner_member_id, name, stage, status, amount, currency, probability, expected_close_date, attributes, created_at) VALUES (?, ?, ?, ?, '快照承诺', 'NEGOTIATION', 'OPEN', 300000.00, 'CNY', 80, DATE '2026-12-20', '{\"forecastCategory\":\"COMMIT\"}'::jsonb, ?)",
							oppCommitSnap, orgSnapForecast, custSnapForecast, memberSnapForecast, Timestamp.from(mid));
					exec(conn, "INSERT INTO opportunity(id, organization_id, customer_id, owner_member_id, name, stage, status, amount, currency, probability, expected_close_date, attributes, created_at) VALUES (?, ?, ?, ?, '快照最佳', 'PROPOSAL', 'OPEN', 200000.00, 'CNY', 50, DATE '2026-12-21', '{\"forecastCategory\":\"BEST_CASE\"}'::jsonb, ?)",
							UUID.randomUUID(), orgSnapForecast, custSnapForecast, memberSnapForecast, Timestamp.from(mid));
					exec(conn, "INSERT INTO opportunity(id, organization_id, customer_id, owner_member_id, name, stage, status, amount, currency, probability, expected_close_date, attributes, created_at) VALUES (?, ?, ?, ?, '快照管道', 'DISCOVERY', 'OPEN', 100000.00, 'CNY', 30, DATE '2026-12-22', '{\"forecastCategory\":\"PIPELINE\"}'::jsonb, ?)",
							UUID.randomUUID(), orgSnapForecast, custSnapForecast, memberSnapForecast, Timestamp.from(mid));
				}

				var mutatedDuringExport = new AtomicBoolean(false);
				var mutatingForecastMapper = (ForecastMapper) Proxy.newProxyInstance(
						ForecastMapper.class.getClassLoader(),
						new Class<?>[] { ForecastMapper.class },
						(proxy, method, args) -> {
							Object result;
							try {
								result = method.invoke(forecastMapper, args);
							}
							catch (InvocationTargetException ex) {
								throw ex.getTargetException();
							}
							// 汇总与团队成员预测均已读取完毕、但商机明细尚未读取时，通过独立连接并发修改商机与目标
							if ("selectOwnerAggregates".equals(method.getName())
									&& mutatedDuringExport.compareAndSet(false, true)) {
								try (var c2 = scopedDs.getConnection()) {
									c2.setAutoCommit(true);
									exec(c2, "UPDATE opportunity SET amount = 888000.00 WHERE id = ?", oppWonSnap);
									exec(c2, "UPDATE opportunity SET amount = 999000.00 WHERE id = ?", oppCommitSnap);
									exec(c2, "UPDATE sales_target SET target_amount = 2000000.00, version = version + 1 WHERE organization_id = ? AND scope_type = 'TEAM'", orgSnapForecast);
									exec(c2, "INSERT INTO opportunity(id, organization_id, customer_id, owner_member_id, name, stage, status, amount, currency, probability, expected_close_date, attributes, created_at) VALUES (?, ?, ?, ?, '并发新增承诺', 'NEGOTIATION', 'OPEN', 777000.00, 'CNY', 90, DATE '2026-12-23', '{\"forecastCategory\":\"COMMIT\"}'::jsonb, ?)",
											UUID.randomUUID(), orgSnapForecast, custSnapForecast, memberSnapForecast, Timestamp.from(mid));
								}
							}
							return result;
						});

				var fcSnapService = new ForecastService(mutatingForecastMapper, auditLogService, fixedClock, txManager);
				var fcSnapAdmin = principal(orgSnapForecast, memberSnapForecast, "ADMIN", "快照销售");
				var fcSnapStream = fcSnapService.prepareForecastExport(
						fcSnapAdmin, ForecastPeriodType.QUARTER, "2026-Q4", null, null, null, "CNY", "ALL", "xlsx");
				var fcSnapOut = new ByteArrayOutputStream();
				fcSnapStream.body().writeTo(fcSnapOut);
				assertThat(mutatedDuringExport.get()).isTrue();

				var sheets1 = readAllXlsxSheets(fcSnapOut.toByteArray());
				assertThat(sheets1.keySet()).containsExactly("销售预测汇总", "团队成员预测", "商机明细");
				var sumMap1 = toSummaryMap(sheets1.get("销售预测汇总"));
				assertThat(sumMap1.get("预计导出商机数")).isEqualTo("4");
				assertThat(sumMap1.get("销售目标")).isEqualTo("1000000.00");
				assertThat(sumMap1.get("已赢单金额")).isEqualTo("200000.00");
				assertThat(sumMap1.get("承诺金额 (COMMIT)")).isEqualTo("300000.00");
				assertThat(sumMap1.get("最佳情况 (BEST_CASE+COMMIT)")).isEqualTo("500000.00");
				assertThat(sumMap1.get("加权销售管道")).isEqualTo("370000.00");

				var ownerRow1 = sheets1.get("团队成员预测").get(1);
				assertThat(ownerRow1.get(2)).isEqualTo("200000.00");
				assertThat(ownerRow1.get(3)).isEqualTo("300000.00");
				assertThat(ownerRow1.get(4)).isEqualTo("500000.00");
				assertThat(ownerRow1.get(6)).isEqualTo("370000.00");
				assertThat(ownerRow1.get(10)).isEqualTo("4");

				var detailRows1 = sheets1.get("商机明细").subList(1, sheets1.get("商机明细").size());
				assertThat(detailRows1).hasSize(4);
				assertThat(sumColumnWhere(detailRows1, 4, "WON", 6)).isEqualByComparingTo("200000.00");
				assertThat(sumColumnWhere(detailRows1, 5, "COMMIT", 6)).isEqualByComparingTo("300000.00");
				assertThat(sumColumn(detailRows1, 9)).isEqualByComparingTo("370000.00");

				// 场景 2：prepareForecastExport 返回之后、writeTo 开始之前发生并发修改 -> 三个工作表仍一致看到同一最新快照
				var fcSnapStream2 = forecastService.prepareForecastExport(
						fcSnapAdmin, ForecastPeriodType.QUARTER, "2026-Q4", null, null, null, "CNY", "ALL", "xlsx");
				try (var c2 = scopedDs.getConnection()) {
					c2.setAutoCommit(true);
					exec(c2, "UPDATE opportunity SET amount = 666000.00 WHERE id = ?", oppCommitSnap);
					exec(c2, "INSERT INTO opportunity(id, organization_id, customer_id, owner_member_id, name, stage, status, amount, currency, probability, closed_at, created_at) VALUES (?, ?, ?, ?, '流前新增赢单', 'WON', 'WON', 111000.00, 'CNY', 100, ?, ?)",
							UUID.randomUUID(), orgSnapForecast, custSnapForecast, memberSnapForecast, Timestamp.from(mid), Timestamp.from(mid));
				}
				var fcSnapOut2 = new ByteArrayOutputStream();
				fcSnapStream2.body().writeTo(fcSnapOut2);
				var sheets2 = readAllXlsxSheets(fcSnapOut2.toByteArray());
				var sumMap2 = toSummaryMap(sheets2.get("销售预测汇总"));
				assertThat(sumMap2.get("预计导出商机数")).isEqualTo("6");
				assertThat(sumMap2.get("销售目标")).isEqualTo("2000000.00");
				assertThat(sumMap2.get("已赢单金额")).isEqualTo("999000.00");
				assertThat(sumMap2.get("承诺金额 (COMMIT)")).isEqualTo("1443000.00");
				var ownerRow2 = sheets2.get("团队成员预测").get(1);
				assertThat(ownerRow2.get(2)).isEqualTo("999000.00");
				assertThat(ownerRow2.get(3)).isEqualTo("1443000.00");
				assertThat(ownerRow2.get(10)).isEqualTo("6");
				var detailRows2 = sheets2.get("商机明细").subList(1, sheets2.get("商机明细").size());
				assertThat(detailRows2).hasSize(6);
				assertThat(sumColumnWhere(detailRows2, 4, "WON", 6)).isEqualByComparingTo("999000.00");
				assertThat(sumColumnWhere(detailRows2, 5, "COMMIT", 6)).isEqualByComparingTo("1443000.00");
				assertThat(sumColumn(detailRows2, 9)).isEqualByComparingTo(sumMap2.get("加权销售管道"));

				// =========================================================================
				// 第七轮 P1-1 & P1-3 实库回归：
				// 1) 无联系人姓名仅填邮箱/电话的新建客户与已有客户补充联系方式绝不静默丢失，且二次导入可按邮箱/电话精确查重；
				// 2) 国际电话（+86-13800138001 / +1 (415) 555-0199）在 XLSX/CSV 导出后重新预览 0 虚假字段差异。
				// =========================================================================
				UUID orgR7 = UUID.randomUUID();
				UUID userR7 = UUID.randomUUID();
				UUID memberR7 = UUID.randomUUID();
				UUID existingNoContactId = UUID.randomUUID();
				try (var conn = scopedDs.getConnection()) {
					conn.setAutoCommit(true);
					exec(conn, "INSERT INTO organization(id, slug, name, timezone) VALUES (?, 'org-r7', '第七轮验收租户', 'Asia/Shanghai')", orgR7);
					exec(conn, "INSERT INTO app_user(id, email, display_name, auth_provider, auth_subject) VALUES (?, 'r7@exp.local', '验收管理员', 'LOCAL', 'ur7')", userR7);
					exec(conn, "INSERT INTO organization_member(id, organization_id, user_id, role, status) VALUES (?, ?, ?, 'ADMIN', 'ACTIVE')", memberR7, orgR7, userR7);
					// 已有客户无主联系人记录
					exec(conn, "INSERT INTO customer(id, organization_id, owner_member_id, name, stage, status, source, created_at, updated_at, version) VALUES (?, ?, ?, 'GammaNoContact', 'QUALIFIED', 'ACTIVE', 'MANUAL', ?, ?, 1)",
							existingNoContactId, orgR7, memberR7, Timestamp.from(mid), Timestamp.from(mid));
				}
				var r7Admin = principal(orgR7, memberR7, "ADMIN", "验收管理员");

				// 1. 新建 AlphaTest（无姓名，仅邮箱+国际电话）和 BravoTest（有姓名+邮箱+带括号国际电话），并给无联系人的 GammaNoContact 仅补充邮箱与电话
				String r7Csv = "客户名称,联系人姓名,联系人邮箱,联系人电话\n"
						+ "AlphaTest,,alpha@r7.local,+86-13800138001\n"
						+ "BravoTest,李明,bravo@r7.local,+1 (415) 555-0199\n"
						+ "GammaNoContact,,gamma@r7.local,+86-13900139002\n";
				var r7Preview = importService.preview(r7Admin, "r7_contacts.csv", r7Csv.getBytes(StandardCharsets.UTF_8));
				assertThat(r7Preview.validRows()).isEqualTo(2);
				assertThat(r7Preview.exactDuplicateRows()).isEqualTo(1);
				var gammaPreviewRow = r7Preview.rows().stream().filter(r -> "GammaNoContact".equals(r.customerName())).findFirst().orElseThrow();
				assertThat(gammaPreviewRow.fieldDiffs()).extracting(d -> d.field() + ":" + d.afterValue())
						.containsExactlyInAnyOrder("primaryContactEmail:gamma@r7.local", "primaryContactPhone:+86-13900139002");

				var r7Confirm = importService.confirm(r7Admin, new CustomerImportConfirmRequest(
						r7Preview.jobId(), "idem-r7-1", List.of(), true, List.of(gammaPreviewRow.lineNumber())));
				assertThat(r7Confirm.importedCount()).isEqualTo(2);
				assertThat(r7Confirm.updatedCount()).isEqualTo(1);
				assertThat(r7Confirm.failedCount()).isZero();

				// 实库复核：AlphaTest 与 GammaNoContact 邮箱与电话全部真实持久化，绝非 NULL
				var r7Existing = realImportMapper.selectExistingCustomersForDuplicateCheck(orgR7);
				var alphaRow = r7Existing.stream().filter(r -> "AlphaTest".equals(r.name())).findFirst().orElseThrow();
				assertThat(alphaRow.primaryContactName()).isNull();
				assertThat(alphaRow.primaryContactEmail()).isEqualTo("alpha@r7.local");
				assertThat(alphaRow.primaryContactPhone()).isEqualTo("+86-13800138001");
				var bravoRow = r7Existing.stream().filter(r -> "BravoTest".equals(r.name())).findFirst().orElseThrow();
				assertThat(bravoRow.primaryContactName()).isEqualTo("李明");
				assertThat(bravoRow.primaryContactEmail()).isEqualTo("bravo@r7.local");
				assertThat(bravoRow.primaryContactPhone()).isEqualTo("+1 (415) 555-0199");
				var gammaCustomer = customerService.findCustomer(r7Admin, existingNoContactId);
				assertThat(gammaCustomer.primaryContact()).isNotNull();
				assertThat(gammaCustomer.primaryContact().name()).isNull();
				assertThat(gammaCustomer.primaryContact().email()).isEqualTo("gamma@r7.local");
				assertThat(gammaCustomer.primaryContact().phone()).isEqualTo("+86-13900139002");

				// 2. 二次导入：使用不同公司名称但相同邮箱/电话 -> 必须全部精准识别为重复（3/3 命中）
				String r7DupCsv = "客户名称,联系人姓名,联系人邮箱,联系人电话\n"
						+ "DifferentName1,,alpha@r7.local,\n"
						+ "DifferentName2,,,+86 13800138001\n"
						+ "DifferentName3,,bravo@r7.local,\n"
						+ "DifferentName4,,,+86-13900139002\n";
				var r7DupPreview = importService.preview(r7Admin, "r7_dups.csv", r7DupCsv.getBytes(StandardCharsets.UTF_8));
				assertThat(r7DupPreview.validRows()).isZero();
				assertThat(r7DupPreview.exactDuplicateRows()).isEqualTo(4);

				// 3. 导出为 XLSX 与 CSV 后直接重新预览 -> 国际电话保持原值，绝不产生虚假字段差异
				for (String fmt : List.of("xlsx", "csv")) {
					var expStream = importService.prepareCustomerExport(r7Admin, "", null, CustomerStatus.ACTIVE, fmt);
					var expOut = new ByteArrayOutputStream();
					expStream.body().writeTo(expOut);
					var rePreview = importService.preview(r7Admin, expStream.filename(), expOut.toByteArray());
					assertThat(rePreview.totalRows()).isEqualTo(3);
					assertThat(rePreview.exactDuplicateRows()).isEqualTo(3);
					assertThat(rePreview.errorRows()).isZero();
					for (var row : rePreview.rows()) {
						assertThat(row.fieldDiffs())
								.as("Real PG %s export roundtrip for %s must have zero fieldDiffs", fmt, row.customerName())
								.isEmpty();
					}
				}

				// =========================================================================
				// 第八轮 P1-01 / P1-02 / P2-01 实库回归：
				// 1) P1-01：双任务交错确认（先 B 新建后 A 更新 / 先 A 更新后 B 新建 / 并发双线程确认 / 电话与名称冲突）绝不绕过多客户重复检查；
				// 2) P1-02：批量导入空姓名保留原姓名，手动编辑清空姓名时清空 full_name 并保留邮箱与电话；
				// 3) P2-01：带秒数与亚秒数的 nextFollowUpAt 在 XLSX/CSV 导出->预览->确认全链路无精度丢失，无差异跳过不改库。
				// =========================================================================
				UUID orgR8 = UUID.randomUUID();
				UUID userR8 = UUID.randomUUID();
				UUID memberR8 = UUID.randomUUID();
				try (var conn = scopedDs.getConnection()) {
					conn.setAutoCommit(true);
					exec(conn, "INSERT INTO organization(id, slug, name, timezone) VALUES (?, 'org-r8', '第八轮验收租户', 'Asia/Shanghai')", orgR8);
					exec(conn, "INSERT INTO app_user(id, email, display_name, auth_provider, auth_subject) VALUES (?, 'r8@exp.local', '八轮管理员', 'LOCAL', 'ur8')", userR8);
					exec(conn, "INSERT INTO organization_member(id, organization_id, user_id, role, status) VALUES (?, ?, ?, 'ADMIN', 'ACTIVE')", memberR8, orgR8, userR8);
				}
				var r8Admin = principal(orgR8, memberR8, "ADMIN", "八轮管理员");

				// --- P1-01 (1): 先确认 B 创建 shared@r8.local，再确认 A 将已有客户更新为 shared@r8.local -> A 必须 409 阻止并提示重新预检 ---
				var r8CustA = customerService.createCustomer(r8Admin, new CustomerUpsertRequest(
						"R8AlphaCo", null, "制造", null,
						CustomerStage.QUALIFIED, CustomerStatus.ACTIVE, CustomerSource.MANUAL,
						memberR8, 80, new BigDecimal("100000"), null, null,
						"张经理", "alpha-old@r8.local", "+86-13800130001"));
				var jobAPreview = importService.preview(r8Admin, "r8_job_a.csv",
						"客户名称,联系人邮箱\nR8AlphaCo,shared@r8.local\n".getBytes(StandardCharsets.UTF_8));
				var jobBPreview = importService.preview(r8Admin, "r8_job_b.csv",
						"客户名称,联系人邮箱\nR8BetaCo,shared@r8.local\n".getBytes(StandardCharsets.UTF_8));
				assertThat(jobAPreview.exactDuplicateRows()).isEqualTo(1);
				assertThat(jobBPreview.validRows()).isEqualTo(1);

				var jobBResult = importService.confirm(r8Admin, new CustomerImportConfirmRequest(
						jobBPreview.jobId(), "idem-r8-b1", List.of(), false, List.of()));
				assertThat(jobBResult.importedCount()).isEqualTo(1);

				assertThatThrownBy(() -> importService.confirm(r8Admin, new CustomerImportConfirmRequest(
						jobAPreview.jobId(), "idem-r8-a1", List.of(), true, List.of(2))))
						.isInstanceOf(ResponseStatusException.class)
						.hasMessageContaining("409 CONFLICT")
						.hasMessageContaining("R8BetaCo")
						.hasMessageContaining("请重新预检");
				assertThat(countCustomersByContactEmail(scopedDs, orgR8, "shared@r8.local")).isEqualTo(1L);
				assertThat(customerService.findCustomer(r8Admin, r8CustA.id()).primaryContact().email()).isEqualTo("alpha-old@r8.local");
				// P2-02 实库断言：冲突回滚后的任务统计口径互斥，skipped=0、failed=totalRows(1)
				var failedConflictJobA = realImportMapper.selectJob(orgR8, jobAPreview.jobId());
				assertThat(failedConflictJobA.status()).isEqualTo("FAILED");
				assertThat(failedConflictJobA.importedCount()).isZero();
				assertThat(failedConflictJobA.updatedCount()).isZero();
				assertThat(failedConflictJobA.skippedCount()).isZero();
				assertThat(failedConflictJobA.failedCount()).isEqualTo(failedConflictJobA.totalRows());
				// 重新预检任务 A 文件 -> 必须识别为多客户精确匹配冲突（MULTI_EXACT_MATCH）
				var jobARePreview = importService.preview(r8Admin, "r8_job_a_recheck.csv",
						"客户名称,联系人邮箱\nR8AlphaCo,shared@r8.local\n".getBytes(StandardCharsets.UTF_8));
				assertThat(jobARePreview.suspectedDuplicateRows()).isEqualTo(1);
				assertThat(jobARePreview.rows().get(0).duplicateKind()).isEqualTo("MULTI_EXACT_MATCH");

				// --- P1-01 (2): 反向交错——先确认更新将已有客户改为 shared-rev@r8.local，再确认新建该邮箱客户 -> 新建被拦截，仅保留 1 条 ---
				var r8CustC = customerService.createCustomer(r8Admin, new CustomerUpsertRequest(
						"R8GammaCo", null, "能源", null,
						CustomerStage.LEAD, CustomerStatus.ACTIVE, CustomerSource.MANUAL,
						memberR8, null, null, null, null,
						"王总", "gamma-old@r8.local", null));
				var revUpdatePreview = importService.preview(r8Admin, "r8_rev_u.csv",
						"客户名称,联系人邮箱\nR8GammaCo,shared-rev@r8.local\n".getBytes(StandardCharsets.UTF_8));
				var revCreatePreview = importService.preview(r8Admin, "r8_rev_c.csv",
						"客户名称,联系人邮箱\nR8DeltaCo,shared-rev@r8.local\n".getBytes(StandardCharsets.UTF_8));
				var revUpdateRes = importService.confirm(r8Admin, new CustomerImportConfirmRequest(
						revUpdatePreview.jobId(), "idem-r8-rev-u", List.of(), true, List.of(2)));
				assertThat(revUpdateRes.updatedCount()).isEqualTo(1);
				var revCreateRes = importService.confirm(r8Admin, new CustomerImportConfirmRequest(
						revCreatePreview.jobId(), "idem-r8-rev-c", List.of(), false, List.of()));
				assertThat(revCreateRes.importedCount()).isZero();
				assertThat(revCreateRes.skippedCount()).isEqualTo(1);
				assertThat(countCustomersByContactEmail(scopedDs, orgR8, "shared-rev@r8.local")).isEqualTo(1L);
				assertThat(customerService.findCustomer(r8Admin, r8CustC.id()).primaryContact().email()).isEqualTo("shared-rev@r8.local");

				// --- P1-01 (3): 电话冲突与名称冲突在更新前同样被拦截 ---
				var r8CustPhoneTarget = customerService.createCustomer(r8Admin, new CustomerUpsertRequest(
						"R8PhoneExisting", null, null, null,
						CustomerStage.LEAD, CustomerStatus.ACTIVE, CustomerSource.MANUAL,
						memberR8, null, null, null, null,
						"周总", "phone-existing@r8.local", "021-88880001"));
				var phoneUpdatePreview = importService.preview(r8Admin, "r8_phone_u.csv",
						"客户名称,联系人电话\nR8PhoneExisting,+86-13800139999\n".getBytes(StandardCharsets.UTF_8));
				customerService.createCustomer(r8Admin, new CustomerUpsertRequest(
						"R8PhoneRival", null, null, null,
						CustomerStage.LEAD, CustomerStatus.ACTIVE, CustomerSource.MANUAL,
						memberR8, null, null, null, null,
						"吴总", "phone-rival@r8.local", "+86 13800139999"));
				assertThatThrownBy(() -> importService.confirm(r8Admin, new CustomerImportConfirmRequest(
						phoneUpdatePreview.jobId(), "idem-r8-phone-u", List.of(), true, List.of(2))))
						.isInstanceOf(ResponseStatusException.class)
						.hasMessageContaining("409 CONFLICT")
						.hasMessageContaining("R8PhoneRival")
						.hasMessageContaining("请重新预检");
				assertThat(customerService.findCustomer(r8Admin, r8CustPhoneTarget.id()).primaryContact().phone())
						.isEqualTo("021-88880001");

				// --- P1-01 (4): 双线程真实并发交错确认（更新 vs 新建竞争同一邮箱）-> 最终库中该邮箱客户数恒为 1 ---
				customerService.createCustomer(r8Admin, new CustomerUpsertRequest(
						"R8RaceUpdateCo", null, null, null,
						CustomerStage.LEAD, CustomerStatus.ACTIVE, CustomerSource.MANUAL,
						memberR8, null, null, null, null,
						"赵总", "race-old@r8.local", null));
				var raceU = importService.preview(r8Admin, "r8_race_u.csv",
						"客户名称,联系人邮箱\nR8RaceUpdateCo,race-shared@r8.local\n".getBytes(StandardCharsets.UTF_8));
				var raceC = importService.preview(r8Admin, "r8_race_c.csv",
						"客户名称,联系人邮箱\nR8RaceCreateCo,race-shared@r8.local\n".getBytes(StandardCharsets.UTF_8));
				var r8Pool = Executors.newFixedThreadPool(2);
				try {
					var readyR8 = new CountDownLatch(2);
					var goR8 = new CountDownLatch(1);
					Future<String> fu = r8Pool.submit(() -> {
						readyR8.countDown();
						goR8.await();
						try {
							var res = importService.confirm(r8Admin, new CustomerImportConfirmRequest(
									raceU.jobId(), "idem-r8-race-u", List.of(), true, List.of(2)));
							return "UPDATED:" + res.updatedCount();
						}
						catch (ResponseStatusException conflict) {
							return "CONFLICT";
						}
					});
					Future<String> fc = r8Pool.submit(() -> {
						readyR8.countDown();
						goR8.await();
						var res = importService.confirm(r8Admin, new CustomerImportConfirmRequest(
								raceC.jobId(), "idem-r8-race-c", List.of(), false, List.of()));
						return "IMPORTED:" + res.importedCount();
					});
					readyR8.await();
					goR8.countDown();
					String outcomeU = fu.get();
					String outcomeC = fc.get();
					assertThat(countCustomersByContactEmail(scopedDs, orgR8, "race-shared@r8.local")).isEqualTo(1L);
					assertThat(("UPDATED:1".equals(outcomeU) && "IMPORTED:0".equals(outcomeC))
							|| ("CONFLICT".equals(outcomeU) && "IMPORTED:1".equals(outcomeC)))
							.as("Concurrent update vs create outcomes must be mutually exclusive: u=%s, c=%s", outcomeU, outcomeC)
							.isTrue();
				}
				finally {
					r8Pool.shutdownNow();
				}

				// --- P1-02: 批量导入空姓名保留原姓名 vs 手动编辑明确清空姓名同时保留邮箱和电话 ---
				var r8Bravo = customerService.createCustomer(r8Admin, new CustomerUpsertRequest(
						"R8BravoContact", null, "SaaS", null,
						CustomerStage.PROPOSAL, CustomerStatus.ACTIVE, CustomerSource.MANUAL,
						memberR8, 75, new BigDecimal("88000"), null, null,
						"Li", "b@r8-edit.local", "+86-13800138000"));
				// 1) 批量导入留空联系人姓名、仅补官网 -> 必须保留旧姓名 "Li"
				var keepNamePreview = importService.preview(r8Admin, "r8_keep_name.csv",
						"客户名称,企业官网,联系人姓名,联系人邮箱,联系人电话\nR8BravoContact,https://bravo.r8.local,,,\n".getBytes(StandardCharsets.UTF_8));
				assertThat(keepNamePreview.rows().get(0).fieldDiffs()).extracting(d -> d.field()).containsExactly("website");
				var keepNameRes = importService.confirm(r8Admin, new CustomerImportConfirmRequest(
						keepNamePreview.jobId(), "idem-r8-keep-name", List.of(), true, List.of(2)));
				assertThat(keepNameRes.updatedCount()).isEqualTo(1);
				var afterImportKeep = customerService.findCustomer(r8Admin, r8Bravo.id());
				assertThat(afterImportKeep.website()).isEqualTo("https://bravo.r8.local");
				assertThat(afterImportKeep.primaryContact().name()).isEqualTo("Li");
				assertThat(afterImportKeep.primaryContact().email()).isEqualTo("b@r8-edit.local");
				assertThat(afterImportKeep.primaryContact().phone()).isEqualTo("+86-13800138000");

				// 2) 手动编辑清空姓名（primaryContactName=null），保留邮箱与电话 -> 真实 DB 持久化清空，重新读取仍为空，邮箱电话完好
				var afterManualClear = customerService.updateCustomer(r8Admin, r8Bravo.id(), new CustomerUpsertRequest(
						afterImportKeep.name(), afterImportKeep.website(), afterImportKeep.industry(), afterImportKeep.employeeRange(),
						afterImportKeep.stage(), afterImportKeep.status(), afterImportKeep.source(),
						afterImportKeep.ownerMemberId(), afterImportKeep.score(), afterImportKeep.estimatedValue(),
						afterImportKeep.nextAction(), afterImportKeep.nextFollowUpAt(),
						null, "b@r8-edit.local", "+86-13800138000"));
				assertThat(afterManualClear.primaryContact()).isNotNull();
				assertThat(afterManualClear.primaryContact().name()).isNull();
				assertThat(afterManualClear.primaryContact().email()).isEqualTo("b@r8-edit.local");
				assertThat(afterManualClear.primaryContact().phone()).isEqualTo("+86-13800138000");
				var reloadedBravo = customerService.findCustomer(r8Admin, r8Bravo.id());
				assertThat(reloadedBravo.primaryContact().name()).isNull();
				assertThat(reloadedBravo.primaryContact().email()).isEqualTo("b@r8-edit.local");
				assertThat(reloadedBravo.primaryContact().phone()).isEqualTo("+86-13800138000");

				// --- P2-01: 带秒数（2026-12-30T05:23:45Z）与亚秒数（.123456Z）跟进时间导出->预览->确认->真实 DB 回查 ---
				UUID orgR8Time = UUID.randomUUID();
				UUID userR8Time = UUID.randomUUID();
				UUID memberR8Time = UUID.randomUUID();
				try (var conn = scopedDs.getConnection()) {
					conn.setAutoCommit(true);
					exec(conn, "INSERT INTO organization(id, slug, name, timezone) VALUES (?, 'org-r8-time', '八轮时间精度租户', 'Asia/Shanghai')", orgR8Time);
					exec(conn, "INSERT INTO app_user(id, email, display_name, auth_provider, auth_subject) VALUES (?, 'r8time@exp.local', '时间管理员', 'LOCAL', 'ur8t')", userR8Time);
					exec(conn, "INSERT INTO organization_member(id, organization_id, user_id, role, status) VALUES (?, ?, ?, 'ADMIN', 'ACTIVE')", memberR8Time, orgR8Time, userR8Time);
				}
				var r8TimeAdmin = principal(orgR8Time, memberR8Time, "ADMIN", "时间管理员");
				var exactSecFollowUp = Instant.parse("2026-12-30T05:23:45Z");
				var exactMicroFollowUp = Instant.parse("2026-12-30T05:23:45.123456Z");
				var timeSecCust = customerService.createCustomer(r8TimeAdmin, new CustomerUpsertRequest(
						"TimeSecCo", "https://timesec.local", "工业", "50-200",
						CustomerStage.QUALIFIED, CustomerStatus.ACTIVE, CustomerSource.MANUAL,
						memberR8Time, 85, new BigDecimal("120000"), "电话回访", exactSecFollowUp,
						"陈总", "sec@time.local", "+86-13800138011"));
				var timeMicroCust = customerService.createCustomer(r8TimeAdmin, new CustomerUpsertRequest(
						"TimeMicroCo", null, "软件", null,
						CustomerStage.LEAD, CustomerStatus.ACTIVE, CustomerSource.MANUAL,
						memberR8Time, null, null, null, exactMicroFollowUp,
						null, "micro@time.local", null));

				long secVersionBefore = timeSecCust.version();
				long microVersionBefore = timeMicroCust.version();
				for (String fmt : List.of("xlsx", "csv")) {
					var expStream = importService.prepareCustomerExport(r8TimeAdmin, "", null, CustomerStatus.ACTIVE, fmt);
					var expOut = new ByteArrayOutputStream();
					expStream.body().writeTo(expOut);
					var rePreview = importService.preview(r8TimeAdmin, expStream.filename(), expOut.toByteArray());
					assertThat(rePreview.totalRows()).isEqualTo(2);
					assertThat(rePreview.exactDuplicateRows()).isEqualTo(2);
					assertThat(rePreview.errorRows()).isZero();
					var rowLines = new ArrayList<Integer>();
					for (var row : rePreview.rows()) {
						assertThat(row.fieldDiffs())
								.as("Real PG %s time precision roundtrip for %s must have 0 diffs", fmt, row.customerName())
								.isEmpty();
						rowLines.add(row.lineNumber());
					}
					// 即使调用方强制勾选这两条无差异记录执行更新，后端也必须跳过，不得修改版本号或截断秒数
					var noopConfirm = importService.confirm(r8TimeAdmin, new CustomerImportConfirmRequest(
							rePreview.jobId(), "idem-r8-time-noop-" + fmt, List.of(), true, rowLines));
					assertThat(noopConfirm.updatedCount()).isZero();
					assertThat(noopConfirm.skippedCount()).isEqualTo(2);
					var noopReport = importService.exportJobErrors(r8TimeAdmin, rePreview.jobId(), fmt);
					var noopRows = SpreadsheetCodec.readTable(noopReport.filename(), noopReport.bytes(), 10, 4000).rows();
					assertThat(noopRows).hasSize(2).allSatisfy(row -> assertThat(row.cells().get(4)).contains("无实际字段差异"));
				}
				var reloadedSecCust = customerService.findCustomer(r8TimeAdmin, timeSecCust.id());
				assertThat(reloadedSecCust.nextFollowUpAt()).isEqualTo(exactSecFollowUp);
				assertThat(reloadedSecCust.version()).isEqualTo(secVersionBefore);
				var reloadedMicroCust = customerService.findCustomer(r8TimeAdmin, timeMicroCust.id());
				assertThat(reloadedMicroCust.nextFollowUpAt()).isEqualTo(exactMicroFollowUp);
				assertThat(reloadedMicroCust.version()).isEqualTo(microVersionBefore);

				// 若 CSV 显式传入截断到分钟的值（13:23 -> 05:23:00Z），预览必须真实展示 45 秒差异并在勾选后精准落库
				var truncPreview = importService.preview(r8TimeAdmin, "r8_trunc_time.csv",
						"客户名称,下次跟进时间\nTimeSecCo,2026-12-30 13:23\n".getBytes(StandardCharsets.UTF_8));
				assertThat(truncPreview.rows().get(0).fieldDiffs()).hasSize(1);
				assertThat(truncPreview.rows().get(0).fieldDiffs().get(0).beforeValue()).isEqualTo("2026-12-30 13:23:45");
				assertThat(truncPreview.rows().get(0).fieldDiffs().get(0).afterValue()).isEqualTo("2026-12-30 13:23:00");
				var truncConfirm = importService.confirm(r8TimeAdmin, new CustomerImportConfirmRequest(
						truncPreview.jobId(), "idem-r8-time-trunc", List.of(), true, List.of(2)));
				assertThat(truncConfirm.updatedCount()).isEqualTo(1);
				var mixed = importService.preview(r8TimeAdmin, "mixed.csv",
						"客户名称,企业官网,客户评分\nTimeSecCo,https://changed.example.com,\nInvalidTest,,1000\n".getBytes(StandardCharsets.UTF_8));
				var mixedResult = importService.confirm(r8TimeAdmin, new CustomerImportConfirmRequest(
						mixed.jobId(), "mixed-report", List.of(), true, List.of(2)));
				assertThat(mixedResult.updatedCount()).isOne();
				assertThat(mixedResult.skippedCount()).isOne();
				for (var format : List.of("xlsx", "csv")) {
					var report = importService.exportJobErrors(r8TimeAdmin, mixed.jobId(), format);
					var errorRows = SpreadsheetCodec.readTable(report.filename(), report.bytes(), 10, 4000).rows();
					assertThat(errorRows).extracting(row -> row.cells().get(0)).containsExactly("3");
				}
				assertThat(customerService.findCustomer(r8TimeAdmin, timeSecCust.id()).nextFollowUpAt())
						.isEqualTo(Instant.parse("2026-12-30T05:23:00Z"));

				// 仅注册草稿工具，验证审批前不执行，批准后只写一条备注，不创建外发邮件。
				var draftId = UUID.randomUUID();
				var decisionId = UUID.randomUUID();
				try (var conn = scopedDs.getConnection()) {
					exec(conn, """
							INSERT INTO action_request(id, organization_id, run_id, customer_id, requested_by_member_id,
							    action_type, risk_level, status, tool_name, tool_version, reason, payload, preview, payload_hash,
							    requires_approval, policy_decision, idempotency_key)
							VALUES (?, ?, ?, ?, ?, 'GENERATE_EMAIL_DRAFT', 'LOW', 'AWAITING_APPROVAL', 'email.draft.generate',
							    'v1', '草稿', '{"subject":"报价草稿","body":"草稿内容"}', '{"subject":"报价草稿","body":"草稿内容"}',
							    repeat('d', 64), true, 'REQUIRE_APPROVAL', 'draft-only')
							""", draftId, orgA, run1, existingCustomerId, member1);
					exec(conn, """
							INSERT INTO approval(id, organization_id, action_request_id, requested_by_member_id, request_reason, content_hash)
							VALUES (?, ?, ?, ?, '生成草稿', repeat('d', 64))
							""", decisionId, orgA, draftId, member1);
				}
				var approvals = sqlSessionTemplate.getMapper(ApprovalMapper.class);
				var tools = sqlSessionTemplate.getMapper(ToolExecutionMapper.class);
				var registry = new ToolRegistry(List.of(new GenerateEmailDraftTool()));
				registry.register();
				var draftExecutor = new ToolExecutionService(registry, tools, approvals, fixedClock, orgA);
				var decisions = new ApprovalService(approvals, tools, draftExecutor, new TransactionTemplate(txManager), fixedClock, orgA);
				draftExecutor.execute(orgA, draftId);
				var pending = decisions.findApproval(admin, decisionId);
				assertThat(pending.actionStatus()).isEqualTo("AWAITING_APPROVAL");
				assertThat(pending.preview()).containsEntry("body", "草稿内容");
				var approvedDraft = decisions.approve(admin, decisionId, new ApprovalDecisionRequest(pending.version(), null));
				assertThat(approvedDraft.actionStatus()).isEqualTo("SUCCEEDED");
				draftExecutor.execute(orgA, draftId);
				try (var conn = scopedDs.getConnection(); var stmt = conn.prepareStatement("""
						SELECT (SELECT count(*) FROM interaction WHERE customer_id = ? AND type = 'NOTE'
						    AND direction = 'NONE' AND subject = '报价草稿' AND body_text = '草稿内容'),
						    (SELECT count(*) FROM mail_message WHERE action_request_id = ?)
						""")) {
					stmt.setObject(1, existingCustomerId);
					stmt.setObject(2, draftId);
					try (var rs = stmt.executeQuery()) {
						assertThat(rs.next()).isTrue();
						assertThat(rs.getInt(1)).isOne();
						assertThat(rs.getInt(2)).isZero();
					}
				}
			}
			finally {
				try (var conn = adminDs.getConnection(); var st = conn.createStatement()) {
					st.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
				}
			}
		}
	}

	@Test
	void verifiesRealFlywayChecksumEmptyInitAndV39ToV40Upgrade() throws Exception {
		var url = System.getenv("V212_TEST_DB_URL");
		var user = System.getenv().getOrDefault("V212_TEST_DB_USER", "postgres");
		var pass = System.getenv().getOrDefault("V212_TEST_DB_PASSWORD", "");
		var upgradeSchema = "v212_fw_upg_" + UUID.randomUUID().toString().replace("-", "");
		var freshSchema = "v212_fw_new_" + UUID.randomUUID().toString().replace("-", "");

		var adminConfig = new HikariConfig();
		adminConfig.setDriverClassName("org.postgresql.Driver");
		adminConfig.setJdbcUrl(url);
		adminConfig.setUsername(user);
		adminConfig.setPassword(pass);
		adminConfig.setMaximumPoolSize(2);

		var sep = url.contains("?") ? "&" : "?";
		var upgradeConfig = new HikariConfig();
		upgradeConfig.setDriverClassName("org.postgresql.Driver");
		upgradeConfig.setJdbcUrl(url + sep + "currentSchema=" + upgradeSchema + ",public");
		upgradeConfig.setUsername(user);
		upgradeConfig.setPassword(pass);
		upgradeConfig.setMaximumPoolSize(4);

		var freshConfig = new HikariConfig();
		freshConfig.setDriverClassName("org.postgresql.Driver");
		freshConfig.setJdbcUrl(url + sep + "currentSchema=" + freshSchema + ",public");
		freshConfig.setUsername(user);
		freshConfig.setPassword(pass);
		freshConfig.setMaximumPoolSize(4);

		try (var adminDs = new HikariDataSource(adminConfig)) {
			boolean requirePgVector = "true".equalsIgnoreCase(System.getenv("V212_REQUIRE_PGVECTOR"));
			// 在创建双测试 schema 前确保并校验 vector 扩展安装于 public，保证 freshSchema 与 upgradeSchema 均可见且互不影响
			boolean hasPgVector = ensureExtensionInPublicSchemaIfAvailable(adminDs, "vector", requirePgVector);

			try (var conn = adminDs.getConnection(); var st = conn.createStatement()) {
				st.execute("CREATE SCHEMA " + upgradeSchema);
				st.execute("CREATE SCHEMA " + freshSchema);
			}

			try (var upgradeDs = new HikariDataSource(upgradeConfig);
					var freshDs = new HikariDataSource(freshConfig)) {
				boolean requireBaselineDir = "true".equalsIgnoreCase(System.getenv("V212_REQUIRE_BASELINE_UPGRADE"));
				String baselineDirRaw = System.getenv("V212_BASELINE_MIGRATIONS_DIR");
				Path baselineDir = (baselineDirRaw == null || baselineDirRaw.isBlank()) ? null : Path.of(baselineDirRaw).toAbsolutePath();
				if (requireBaselineDir) {
					assertThat(baselineDir)
							.as("V212_REQUIRE_BASELINE_UPGRADE=true 要求提供上一部署基线迁移目录 V212_BASELINE_MIGRATIONS_DIR")
							.isNotNull();
				}
				if (baselineDir != null) {
					assertThat(Files.isDirectory(baselineDir))
							.as("Baseline migrations directory %s must exist", baselineDir)
							.isTrue();
					assertThat(Files.isRegularFile(baselineDir.resolve("V39__forecast_targets_and_customer_imports.sql")))
							.as("Baseline directory must contain original V39 migration")
							.isTrue();
					assertThat(Files.exists(baselineDir.resolve("V40__export_consistency.sql")))
							.as("Baseline directory must not contain V40 migration")
							.isFalse();
				}

				// 1. 真实 Flyway 解析完整 classpath:db/migration（V1..V40），确认 V39 校验和精确等于生产值 1875891402
				var inspectFlyway = Flyway.configure()
						.dataSource(freshDs)
						.defaultSchema(freshSchema)
						.schemas(freshSchema, "public")
						.locations("classpath:db/migration")
						.validateMigrationNaming(true)
						.load();
				var allInfos = inspectFlyway.info().all();
				assertThat(allInfos).hasSize(40);
				var v39Info = java.util.Arrays.stream(allInfos)
						.filter(info -> info.getVersion() != null && "39".equals(info.getVersion().getVersion()))
						.findFirst()
						.orElseThrow();
				assertThat(v39Info.getChecksum()).isEqualTo(EXPECTED_ORIGINAL_V39_CHECKSUM);

				// 2. 空库初始化验证：具备 pgvector 时直接由真实 Flyway 从零迁移至 V40；缺少时真实 Flyway 从零迁移至 V20 并严格校验
				if (hasPgVector) {
					var freshFlyway = Flyway.configure()
							.dataSource(freshDs)
							.defaultSchema(freshSchema)
							.schemas(freshSchema, "public")
							.locations("classpath:db/migration")
							.validateMigrationNaming(true)
							.validateOnMigrate(true)
							.load();
					var freshResult = freshFlyway.migrate();
					assertThat(freshResult.migrationsExecuted).isEqualTo(40);
					freshFlyway.validate();
					assertThat(loadFlywayChecksum(freshDs, "39")).isEqualTo(EXPECTED_ORIGINAL_V39_CHECKSUM);
					assertThat(loadFlywaySuccess(freshDs, "40")).isTrue();
					assertV40SchemaApplied(freshDs, freshSchema);
				}
				else {
					var freshFlyway = Flyway.configure()
							.dataSource(freshDs)
							.defaultSchema(freshSchema)
							.schemas(freshSchema, "public")
							.locations("classpath:db/migration")
							.validateMigrationNaming(true)
							.target("20")
							.load();
					var freshResult = freshFlyway.migrate();
					assertThat(freshResult.migrationsExecuted).isEqualTo(20);
					freshFlyway.validate();
					LOGGER.info("Local test PostgreSQL lacks pgvector; verified real Flyway fresh empty-db migration for V1..V20 (full V1..V40 DDL verified in main test).");
				}

				// 3. 模拟生产 686d425 已部署状态（V1..V39），再用真实 Flyway 升级至 V40（禁止关闭校验、禁止 repair）
				String baselineLocation = baselineDir != null ? "filesystem:" + baselineDir : "classpath:db/migration";
				if (hasPgVector && baselineDir != null) {
					// 在支持 pgvector 的隔离环境中，直接从空库运行 686d425 完整 V1..V39 历史迁移链
					var deployBaseline = Flyway.configure()
							.dataSource(upgradeDs)
							.defaultSchema(upgradeSchema)
							.schemas(upgradeSchema, "public")
							.locations(baselineLocation)
							.validateMigrationNaming(true)
							.validateOnMigrate(true)
							.load();
					var baselineResult = deployBaseline.migrate();
					assertThat(baselineResult.migrationsExecuted).isEqualTo(39);
					assertThat(baselineResult.targetSchemaVersion).isEqualTo("39");
					deployBaseline.validate();
				}
				else {
					runMigrationsUpTo(upgradeDs, upgradeSchema, 38, hasPgVector);
					var baselineToV39 = Flyway.configure()
							.dataSource(upgradeDs)
							.defaultSchema(upgradeSchema)
							.schemas(upgradeSchema, "public")
							.locations(baselineLocation)
							.validateMigrationNaming(true)
							.baselineVersion("38")
							.baselineOnMigrate(true)
							.target("39")
							.load();
					var v39Apply = baselineToV39.migrate();
					assertThat(v39Apply.migrationsExecuted).isEqualTo(1);
				}
				assertThat(loadFlywayChecksum(upgradeDs, "39")).isEqualTo(EXPECTED_ORIGINAL_V39_CHECKSUM);
				assertThat(indexExists(upgradeDs, upgradeSchema, "ix_customer_org_updated_id")).isFalse();
				assertThat(loadConstraintDef(upgradeDs, upgradeSchema, "ck_audit_result")).doesNotContain("STARTED");

				// 反例校验：如果本地 V39 被篡改，真实 Flyway validate 必须直接失败
				var tamperedDir = java.nio.file.Files.createTempDirectory("v212-tampered-v39-");
				try {
					try (var origInput = getClass().getResourceAsStream("/db/migration/V39__forecast_targets_and_customer_imports.sql")) {
						assertThat(origInput).isNotNull();
						var tamperedSql = new String(origInput.readAllBytes(), StandardCharsets.UTF_8)
								+ "\n-- tampered checksum check\n";
						java.nio.file.Files.writeString(
								tamperedDir.resolve("V39__forecast_targets_and_customer_imports.sql"),
								tamperedSql,
								StandardCharsets.UTF_8);
					}
					var tamperedFlyway = Flyway.configure()
							.dataSource(upgradeDs)
							.defaultSchema(upgradeSchema)
							.schemas(upgradeSchema, "public")
							.locations("filesystem:" + tamperedDir.toAbsolutePath())
							.validateMigrationNaming(true)
							.ignoreMigrationPatterns("*:missing")
							.load();
					assertThatThrownBy(tamperedFlyway::validate)
							.isInstanceOf(FlywayException.class)
							.hasMessageContaining("checksum");
				}
				finally {
					try (var walk = java.nio.file.Files.walk(tamperedDir)) {
						walk.sorted(java.util.Comparator.reverseOrder())
								.forEach(p -> p.toFile().delete());
					}
				}

				// 正向升级：使用默认开启校验（validateOnMigrate=true）的真实 Flyway 从原始 V39（1875891402）无 repair 升级至 V40
				var upgradeToV40 = Flyway.configure()
						.dataSource(upgradeDs)
						.defaultSchema(upgradeSchema)
						.schemas(upgradeSchema, "public")
						.locations("classpath:db/migration")
						.validateMigrationNaming(true)
						.validateOnMigrate(true)
						.load();
				var v40Result = upgradeToV40.migrate();
				assertThat(v40Result.migrationsExecuted).isEqualTo(1);
				assertThat(v40Result.targetSchemaVersion).isEqualTo("40");
				upgradeToV40.validate();
				assertThat(loadFlywayChecksum(upgradeDs, "39")).isEqualTo(EXPECTED_ORIGINAL_V39_CHECKSUM);
				assertThat(loadFlywaySuccess(upgradeDs, "40")).isTrue();
				assertV40SchemaApplied(upgradeDs, upgradeSchema);
				if (hasPgVector) {
					assertThat(loadInstalledExtensionSchema(adminDs, "vector")).isEqualTo("public");
				}
			}
			finally {
				try (var conn = adminDs.getConnection(); var st = conn.createStatement()) {
					st.execute("DROP SCHEMA IF EXISTS " + upgradeSchema + " CASCADE");
					st.execute("DROP SCHEMA IF EXISTS " + freshSchema + " CASCADE");
				}
			}
		}
	}

	@Test
	void verifiesDualSchemaExtensionVisibilityInPublicSchemaWithRealFlyway() throws Exception {
		var url = System.getenv("V212_TEST_DB_URL");
		var user = System.getenv().getOrDefault("V212_TEST_DB_USER", "postgres");
		var pass = System.getenv().getOrDefault("V212_TEST_DB_PASSWORD", "");
		var schemaA = "v212_ext_a_" + UUID.randomUUID().toString().replace("-", "");
		var schemaB = "v212_ext_b_" + UUID.randomUUID().toString().replace("-", "");

		var adminConfig = new HikariConfig();
		adminConfig.setDriverClassName("org.postgresql.Driver");
		adminConfig.setJdbcUrl(url);
		adminConfig.setUsername(user);
		adminConfig.setPassword(pass);
		adminConfig.setMaximumPoolSize(2);

		var sep = url.contains("?") ? "&" : "?";
		var configA = new HikariConfig();
		configA.setDriverClassName("org.postgresql.Driver");
		configA.setJdbcUrl(url + sep + "currentSchema=" + schemaA + ",public");
		configA.setUsername(user);
		configA.setPassword(pass);
		configA.setMaximumPoolSize(2);

		var configB = new HikariConfig();
		configB.setDriverClassName("org.postgresql.Driver");
		configB.setJdbcUrl(url + sep + "currentSchema=" + schemaB + ",public");
		configB.setUsername(user);
		configB.setPassword(pass);
		configB.setMaximumPoolSize(2);

		var migrationDir = Files.createTempDirectory("v212-ext-vis-");
		try (var adminDs = new HikariDataSource(adminConfig)) {
			// 优先验证真实 vector 扩展；若本地无 pgvector 则用内置 hstore 复现完全相同的双 schema 扩展可见性机制
			boolean hasVector = hasExtensionAvailable(adminDs, "vector");
			String extName = hasVector ? "vector" : "hstore";
			String columnType = hasVector ? "vector(3)" : "hstore";
			String sampleLiteral = hasVector ? "'[1,2,3]'::vector" : "'k=>v'::hstore";
			assertThat(hasExtensionAvailable(adminDs, extName))
					.as("PostgreSQL test instance must provide extension %s", extName)
					.isTrue();

			boolean existedBefore = loadInstalledExtensionSchema(adminDs, extName) != null;
			// 在创建双 schema 前将扩展安装并校验在 public schema
			ensureExtensionInPublicSchemaIfAvailable(adminDs, extName, true);

			Files.writeString(
					migrationDir.resolve("V1__ext_visibility_check.sql"),
					"CREATE EXTENSION IF NOT EXISTS " + extName + ";\n"
							+ "CREATE TABLE ext_probe (id integer PRIMARY KEY, payload " + columnType + " NOT NULL);\n",
					StandardCharsets.UTF_8);

			try {
				try (var conn = adminDs.getConnection(); var st = conn.createStatement()) {
					st.execute("CREATE SCHEMA " + schemaA);
					st.execute("CREATE SCHEMA " + schemaB);
				}
				try (var dsA = new HikariDataSource(configA); var dsB = new HikariDataSource(configB)) {
					var flywayA = Flyway.configure()
							.dataSource(dsA)
							.defaultSchema(schemaA)
							.schemas(schemaA, "public")
							.locations("filesystem:" + migrationDir.toAbsolutePath())
							.validateOnMigrate(true)
							.load();
					assertThat(flywayA.migrate().migrationsExecuted).isEqualTo(1);
					flywayA.validate();

					var flywayB = Flyway.configure()
							.dataSource(dsB)
							.defaultSchema(schemaB)
							.schemas(schemaB, "public")
							.locations("filesystem:" + migrationDir.toAbsolutePath())
							.validateOnMigrate(true)
							.load();
					assertThat(flywayB.migrate().migrationsExecuted).isEqualTo(1);
					flywayB.validate();

					try (var connB = dsB.getConnection(); var st = connB.createStatement()) {
						st.execute("SET search_path TO " + schemaB + ", public");
						st.executeUpdate("INSERT INTO ext_probe(id, payload) VALUES (1, " + sampleLiteral + ")");
					}
				}
			}
			finally {
				try (var conn = adminDs.getConnection(); var st = conn.createStatement()) {
					st.execute("DROP SCHEMA IF EXISTS " + schemaA + " CASCADE");
					st.execute("DROP SCHEMA IF EXISTS " + schemaB + " CASCADE");
				}
				// 确认清理测试 schema 绝不级联破坏 public 中的共享扩展
				assertThat(loadInstalledExtensionSchema(adminDs, extName)).isEqualTo("public");
				if (!existedBefore && !"vector".equals(extName)) {
					try (var conn = adminDs.getConnection(); var st = conn.createStatement()) {
						st.execute("DROP EXTENSION IF EXISTS " + extName);
					}
				}
			}
		}
		finally {
			try (var walk = Files.walk(migrationDir)) {
				walk.sorted(java.util.Comparator.reverseOrder())
						.forEach(p -> p.toFile().delete());
			}
		}
	}

	private void runFullProductionMigrations(HikariDataSource ds, String schema) throws Exception {
		boolean hasPgVector = hasPgVectorExtension(ds);
		boolean requirePgVector = "true".equalsIgnoreCase(System.getenv("V212_REQUIRE_PGVECTOR"));
		if (requirePgVector) {
			assertThat(hasPgVector)
					.as("V212_REQUIRE_PGVECTOR=true 要求隔离 PostgreSQL 必须安装 pgvector 扩展，禁止静默降级")
					.isTrue();
		}
		var executed = runMigrationsUpTo(ds, schema, PRODUCTION_MIGRATIONS.size(), hasPgVector);
		assertThat(executed).hasSize(40);
		LOGGER.info("Successfully applied all {} production migrations (pgvector={}) in schema {}", executed.size(), hasPgVector, schema);
	}

	private List<String> runMigrationsUpTo(HikariDataSource ds, String schema, int maxVersionInclusive, boolean hasPgVector) throws Exception {
		try (var conn = ds.getConnection()) {
			conn.setAutoCommit(true);
			try (var st = conn.createStatement()) {
				st.execute("SET search_path TO " + schema + ", public");
				var executed = new ArrayList<String>();
				for (int i = 0; i < Math.min(maxVersionInclusive, PRODUCTION_MIGRATIONS.size()); i++) {
					var migration = PRODUCTION_MIGRATIONS.get(i);
					if ("V21__knowledge_pgvector.sql".equals(migration) && !hasPgVector) {
						LOGGER.info("Local test PostgreSQL lacks pgvector extension; applying V21 non-vector compatibility DDL.");
						st.execute(V21_NON_VECTOR_FALLBACK_DDL);
						executed.add(migration + " (non-vector compat)");
						continue;
					}
					try (var input = getClass().getResourceAsStream("/db/migration/" + migration)) {
						assertThat(input).as("Migration resource %s", migration).isNotNull();
						st.execute(new String(input.readAllBytes(), StandardCharsets.UTF_8));
						executed.add(migration);
					}
				}
				return executed;
			}
		}
	}

	private static boolean hasPgVectorExtension(HikariDataSource ds) throws Exception {
		return hasExtensionAvailable(ds, "vector");
	}

	private static boolean hasExtensionAvailable(HikariDataSource ds, String extName) throws Exception {
		try (var conn = ds.getConnection();
				var ps = conn.prepareStatement("SELECT EXISTS (SELECT 1 FROM pg_available_extensions WHERE name = ?)")) {
			ps.setString(1, extName);
			try (var rs = ps.executeQuery()) {
				return rs.next() && rs.getBoolean(1);
			}
		}
	}

	private static String loadInstalledExtensionSchema(HikariDataSource ds, String extName) throws Exception {
		try (var conn = ds.getConnection();
				var ps = conn.prepareStatement("""
						SELECT n.nspname
						FROM pg_extension e
						JOIN pg_namespace n ON n.oid = e.extnamespace
						WHERE e.extname = ?
						""")) {
			ps.setString(1, extName);
			try (var rs = ps.executeQuery()) {
				return rs.next() ? rs.getString(1) : null;
			}
		}
	}

	private static boolean ensureExtensionInPublicSchemaIfAvailable(
			HikariDataSource adminDs,
			String extName,
			boolean required) throws Exception {
		boolean available = hasExtensionAvailable(adminDs, extName);
		if (!available) {
			if (required) {
				assertThat(available)
						.as("隔离 PostgreSQL 必须提供 %s 扩展（禁止静默降级）", extName)
						.isTrue();
			}
			return false;
		}
		String installedSchema = loadInstalledExtensionSchema(adminDs, extName);
		if (installedSchema == null) {
			try (var conn = adminDs.getConnection(); var st = conn.createStatement()) {
				st.execute("CREATE EXTENSION IF NOT EXISTS " + extName + " WITH SCHEMA public");
			}
			installedSchema = loadInstalledExtensionSchema(adminDs, extName);
		}
		assertThat(installedSchema)
				.as("Extension %s must be installed in public schema before creating isolated test schemas", extName)
				.isEqualTo("public");
		return true;
	}

	private static Integer loadFlywayChecksum(HikariDataSource ds, String version) throws Exception {
		try (var conn = ds.getConnection();
				var ps = conn.prepareStatement("SELECT checksum FROM flyway_schema_history WHERE version = ?")) {
			ps.setString(1, version);
			try (var rs = ps.executeQuery()) {
				assertThat(rs.next()).as("flyway_schema_history row for version %s", version).isTrue();
				return rs.getInt(1);
			}
		}
	}

	private static boolean loadFlywaySuccess(HikariDataSource ds, String version) throws Exception {
		try (var conn = ds.getConnection();
				var ps = conn.prepareStatement("SELECT success FROM flyway_schema_history WHERE version = ?")) {
			ps.setString(1, version);
			try (var rs = ps.executeQuery()) {
				assertThat(rs.next()).as("flyway_schema_history row for version %s", version).isTrue();
				return rs.getBoolean(1);
			}
		}
	}

	private static boolean indexExists(HikariDataSource ds, String schema, String indexName) throws Exception {
		try (var conn = ds.getConnection();
				var ps = conn.prepareStatement("SELECT EXISTS (SELECT 1 FROM pg_indexes WHERE schemaname = ? AND indexname = ?)")) {
			ps.setString(1, schema);
			ps.setString(2, indexName);
			try (var rs = ps.executeQuery()) {
				return rs.next() && rs.getBoolean(1);
			}
		}
	}

	private static String loadConstraintDef(HikariDataSource ds, String schema, String constraintName) throws Exception {
		try (var conn = ds.getConnection();
				var ps = conn.prepareStatement("""
						SELECT pg_get_constraintdef(c.oid)
						FROM pg_constraint c
						JOIN pg_namespace n ON n.oid = c.connamespace
						WHERE n.nspname = ? AND c.conname = ?
						""")) {
			ps.setString(1, schema);
			ps.setString(2, constraintName);
			try (var rs = ps.executeQuery()) {
				assertThat(rs.next()).as("Constraint %s in schema %s", constraintName, schema).isTrue();
				return rs.getString(1);
			}
		}
	}

	private static void assertV40SchemaApplied(HikariDataSource ds, String schema) throws Exception {
		assertThat(indexExists(ds, schema, "ix_customer_org_updated_id")).isTrue();
		var constraintDef = loadConstraintDef(ds, schema, "ck_audit_result");
		assertThat(constraintDef).contains("STARTED", "SUCCEEDED", "FAILED", "INTERRUPTED", "DENIED");
	}

	private static Map<String, List<List<String>>> readAllXlsxSheets(byte[] bytes) throws Exception {
		var entries = new LinkedHashMap<String, byte[]>();
		try (var zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
			var entry = zip.getNextEntry();
			while (entry != null) {
				entries.put(entry.getName(), zip.readAllBytes());
				entry = zip.getNextEntry();
			}
		}
		var dbf = DocumentBuilderFactory.newInstance();
		dbf.setNamespaceAware(true);
		dbf.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
		var builder = dbf.newDocumentBuilder();

		var wbDoc = builder.parse(new ByteArrayInputStream(entries.get("xl/workbook.xml")));
		var sheetNodes = wbDoc.getElementsByTagName("sheet");
		var result = new LinkedHashMap<String, List<List<String>>>();
		for (int i = 0; i < sheetNodes.getLength(); i++) {
			var sheetEl = (Element) sheetNodes.item(i);
			var name = sheetEl.getAttribute("name");
			var sheetXml = entries.get("xl/worksheets/sheet" + (i + 1) + ".xml");
			assertThat(sheetXml).as("Sheet XML for %s", name).isNotNull();
			var doc = builder.parse(new ByteArrayInputStream(sheetXml));
			var rowNodes = doc.getElementsByTagName("row");
			var rows = new ArrayList<List<String>>();
			for (int r = 0; r < rowNodes.getLength(); r++) {
				var rowEl = (Element) rowNodes.item(r);
				var cellNodes = rowEl.getElementsByTagName("c");
				var row = new ArrayList<String>();
				for (int c = 0; c < cellNodes.getLength(); c++) {
					var cellEl = (Element) cellNodes.item(c);
					var textNodes = cellEl.getElementsByTagName("t");
					row.add(textNodes.getLength() > 0 ? textNodes.item(0).getTextContent() : "");
				}
				rows.add(row);
			}
			result.put(name, rows);
		}
		return result;
	}

	private static Map<String, String> toSummaryMap(List<List<String>> summaryRows) {
		var map = new LinkedHashMap<String, String>();
		for (int i = 1; i < summaryRows.size(); i++) {
			var row = summaryRows.get(i);
			if (row.size() >= 2) {
				map.put(row.get(0), row.get(1));
			}
		}
		return map;
	}

	private static BigDecimal sumColumn(List<List<String>> rows, int colIndex) {
		return rows.stream()
				.map(r -> new BigDecimal(r.get(colIndex)))
				.reduce(BigDecimal.ZERO, BigDecimal::add);
	}

	private static BigDecimal sumColumnWhere(List<List<String>> rows, int matchCol, String expected, int sumCol) {
		return rows.stream()
				.filter(r -> expected.equals(r.get(matchCol)))
				.map(r -> new BigDecimal(r.get(sumCol)))
				.reduce(BigDecimal.ZERO, BigDecimal::add);
	}

	private static long countCustomers(HikariDataSource ds, UUID orgId) throws Exception {
		try (var conn = ds.getConnection();
				var ps = conn.prepareStatement("SELECT count(*) FROM customer WHERE organization_id = ? AND deleted_at IS NULL")) {
			ps.setObject(1, orgId);
			try (var rs = ps.executeQuery()) {
				rs.next();
				return rs.getLong(1);
			}
		}
	}

	private static long countCustomersByContactEmail(HikariDataSource ds, UUID orgId, String email) throws Exception {
		try (var conn = ds.getConnection();
				var ps = conn.prepareStatement("""
						SELECT count(DISTINCT c.id)
						FROM customer c
						JOIN customer_contact cc
						  ON cc.organization_id = c.organization_id
						 AND cc.customer_id = c.id
						 AND cc.is_primary = true
						 AND cc.deleted_at IS NULL
						WHERE c.organization_id = ?
						  AND c.deleted_at IS NULL
						  AND lower(cc.email::text) = lower(?)
						""")) {
			ps.setObject(1, orgId);
			ps.setString(2, email);
			try (var rs = ps.executeQuery()) {
				rs.next();
				return rs.getLong(1);
			}
		}
	}

	private static HashSet<String> loadCustomerNames(HikariDataSource ds, UUID orgId) throws Exception {
		var names = new HashSet<String>();
		try (var conn = ds.getConnection();
				var ps = conn.prepareStatement("SELECT name FROM customer WHERE organization_id = ? AND deleted_at IS NULL")) {
			ps.setObject(1, orgId);
			try (var rs = ps.executeQuery()) {
				while (rs.next()) {
					names.add(rs.getString(1));
				}
			}
		}
		return names;
	}

	private static HashSet<String> loadOpportunityNames(HikariDataSource ds, UUID orgId) throws Exception {
		var names = new HashSet<String>();
		try (var conn = ds.getConnection();
				var ps = conn.prepareStatement("SELECT name FROM opportunity WHERE organization_id = ? AND deleted_at IS NULL")) {
			ps.setObject(1, orgId);
			try (var rs = ps.executeQuery()) {
				while (rs.next()) {
					names.add(rs.getString(1));
				}
			}
		}
		return names;
	}

	private static List<String> loadAuditResultsForAction(HikariDataSource ds, UUID orgId, String action) throws Exception {
		var results = new ArrayList<String>();
		try (var conn = ds.getConnection();
				var ps = conn.prepareStatement("SELECT result FROM audit_event WHERE organization_id = ? AND action = ? ORDER BY id ASC")) {
			ps.setObject(1, orgId);
			ps.setString(2, action);
			try (var rs = ps.executeQuery()) {
				while (rs.next()) {
					results.add(rs.getString(1));
				}
			}
		}
		return results;
	}

	private static void parseXml(MybatisConfiguration cfg, String resource) throws Exception {
		try (var input = V212PostgresIntegrationTests.class.getResourceAsStream(resource)) {
			assertThat(input).as("Mapper XML %s", resource).isNotNull();
			new XMLMapperBuilder(input, cfg, resource, cfg.getSqlFragments()).parse();
		}
	}

	private static void exec(Connection conn, String sql, Object... args) throws Exception {
		try (PreparedStatement ps = conn.prepareStatement(sql)) {
			for (int i = 0; i < args.length; i++) {
				ps.setObject(i + 1, args[i]);
			}
			ps.executeUpdate();
		}
	}

	private static AuthPrincipal principal(UUID orgId, UUID memberId, String role, String name) {
		return new AuthPrincipal(
				UUID.randomUUID(), UUID.randomUUID(), orgId, memberId,
				role.toLowerCase() + "@example.com", name, "测试组织", role,
				Instant.parse("2026-12-31T00:00:00Z"));
	}
}
