package com.yourcompany.salesagent.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import java.io.ByteArrayOutputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicReference;

import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.type.JdbcType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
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
import com.yourcompany.salesagent.audit.application.AuditLogService;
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
import com.yourcompany.salesagent.forecast.application.ForecastService;
import com.yourcompany.salesagent.forecast.infrastructure.ForecastMapper;
import com.yourcompany.salesagent.shared.persistence.JsonbMapTypeHandler;
import com.yourcompany.salesagent.shared.persistence.UuidTypeHandler;
import com.yourcompany.salesagent.shared.spreadsheet.SpreadsheetCodec;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;

/**
 * 隔离 PostgreSQL 真实迁移与全链路验收集成测试（需显式提供 V212_TEST_DB_URL）：
 * - 在独立临时 schema 中按生产 Flyway 顺序执行完整 V1..V39 迁移链（含 V11__uploaded_files.sql，
 *   并在本地未安装 pgvector 扩展时兼容执行 V21 非向量 DDL 且显式记录日志）；
 * - 使用真实 Spring DataSourceTransactionManager + MyBatis-Plus（含 OptimisticLockerInnerInterceptor）
 *   + CustomerService + CustomerImportService + ForecastService + AnalyticsMapper；
 * - 逐项验证 Codex 二次复审全部 13 项真实数据库回归验收项 + 租约回收 + 并发咨询锁 + 预测/效果分析多币种漏斗；
 * - 测试结束后彻底 DROP SCHEMA CASCADE 清理，绝不触碰任何现有业务数据。
 */
@EnabledIfEnvironmentVariable(named = "V212_TEST_DB_URL", matches = ".+")
class V212PostgresIntegrationTests {

	private static final Logger LOGGER = LoggerFactory.getLogger(V212PostgresIntegrationTests.class);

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
			"V39__forecast_targets_and_customer_imports.sql"
	);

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
			try (var conn = adminDs.getConnection(); var st = conn.createStatement()) {
				st.execute("CREATE SCHEMA " + schema);
			}

			try (var scopedDs = new HikariDataSource(scopedConfig)) {
				// 0. 按生产 Flyway 顺序执行完整 V1..V39 迁移链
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
				parseXml(cfg, "/mapper/customer/CustomerMapper.xml");
				parseXml(cfg, "/mapper/customer/CustomerImportMapper.xml");
				parseXml(cfg, "/mapper/forecast/ForecastMapper.xml");
				parseXml(cfg, "/mapper/analytics/AnalyticsMapper.xml");

				var sessionFactory = new MybatisSqlSessionFactoryBuilder().build(cfg);
				var sqlSessionTemplate = new SqlSessionTemplate(sessionFactory);

				var customerMapper = sqlSessionTemplate.getMapper(CustomerMapper.class);
				var contactMapper = sqlSessionTemplate.getMapper(CustomerContactMapper.class);
				var realImportMapper = sqlSessionTemplate.getMapper(CustomerImportMapper.class);
				var forecastMapper = sqlSessionTemplate.getMapper(ForecastMapper.class);
				var analyticsMapper = sqlSessionTemplate.getMapper(AnalyticsMapper.class);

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
				var auditLogService = mock(AuditLogService.class);
				var customerService = new CustomerService(customerMapper, contactMapper, fixedClock);
				var importService = new CustomerImportService(
						importMapper, customerService, auditLogService, txManager, fixedClock, 10 * 1024 * 1024L, 5000);
				var forecastService = new ForecastService(forecastMapper, auditLogService, fixedClock);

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
				// 核心断言：真实 PostgreSQL 中客户表行数完全不变，零部分写入！
				assertThat(countCustomers(scopedDs, orgA)).isEqualTo(countBeforeRollback);
				var rolledBackJob = realImportMapper.selectJob(orgA, rollbackPreview.jobId());
				assertThat(rolledBackJob.status()).isEqualTo("FAILED");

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
					// 租约已过期的 PROCESSING 任务应回收为 FAILED（而非直接物理删除）
					exec(conn, "INSERT INTO customer_import_job(id, organization_id, created_by_member_id, filename, file_sha256, status, created_at, expires_at, lease_expires_at) VALUES (?, ?, ?, 'stale.csv', repeat('2', 64), 'PROCESSING', ?, ?, ?)",
							staleProcId, orgA, member1, Timestamp.from(fixedNow.minusSeconds(7200)), Timestamp.from(fixedNow.plusSeconds(3600)), Timestamp.from(fixedNow.minusSeconds(60)));
					// 过期 PREVIEWED 任务应被清理
					exec(conn, "INSERT INTO customer_import_job(id, organization_id, created_by_member_id, filename, file_sha256, status, created_at, expires_at) VALUES (?, ?, ?, 'old.csv', repeat('3', 64), 'PREVIEWED', ?, ?)",
							expiredPreviewId, orgA, member1, Timestamp.from(fixedNow.minusSeconds(7200)), Timestamp.from(fixedNow.minusSeconds(60)));
				}
				importService.purgeExpiredJobs();
				assertThat(realImportMapper.selectJob(orgA, activeProcId)).isNotNull();
				assertThat(realImportMapper.selectJob(orgA, activeProcId).status()).isEqualTo("PROCESSING");
				assertThat(realImportMapper.selectJob(orgA, staleProcId)).isNotNull();
				assertThat(realImportMapper.selectJob(orgA, staleProcId).status()).isEqualTo("FAILED");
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
						exportAdmin, ForecastPeriodType.QUARTER, "2026-Q4", null, null, null, "CNY", "csv");
				assertThat(streamingExport.truncated()).isFalse();
				assertThat(streamingExport.totalRows()).isEqualTo(5050);
				var exportOut = new ByteArrayOutputStream();
				streamingExport.body().writeTo(exportOut);
				var parsedExport = SpreadsheetCodec.readTable(streamingExport.filename(), exportOut.toByteArray(), 6000, 4000);
				assertThat(parsedExport.rows()).hasSize(5050);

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

				assertThat(realImportMapper.selectJob(orgB, xlsxPreview.jobId())).isNull();
			}
			finally {
				try (var conn = adminDs.getConnection(); var st = conn.createStatement()) {
					st.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
				}
			}
		}
	}

	private void runFullProductionMigrations(HikariDataSource ds, String schema) throws Exception {
		try (var conn = ds.getConnection()) {
			conn.setAutoCommit(true);
			boolean hasPgVector = false;
			try (var ps = conn.prepareStatement("SELECT EXISTS (SELECT 1 FROM pg_available_extensions WHERE name = 'vector')");
					var rs = ps.executeQuery()) {
				if (rs.next()) {
					hasPgVector = rs.getBoolean(1);
				}
			}
			try (var st = conn.createStatement()) {
				st.execute("SET search_path TO " + schema + ", public");
				var executed = new ArrayList<String>();
				for (var migration : PRODUCTION_MIGRATIONS) {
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
				assertThat(executed).hasSize(39);
				LOGGER.info("Successfully applied all {} production migrations (pgvector={}) in schema {}", executed.size(), hasPgVector, schema);
			}
		}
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
