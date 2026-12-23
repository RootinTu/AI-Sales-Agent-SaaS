package com.yourcompany.salesagent.shared;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.SQLException;
import java.util.UUID;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Assumptions;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;

/**
 * 统一的 PostgreSQL 隔离测试基础设施：
 * - 支持历史模块专属环境变量并统一回退至 V212_TEST_DB_URL / SALES_AGENT_TEST_DB_URL；
 * - 当设置 V212_REQUIRE_POSTGRES=true（数据库 CI 验收任务）时，缺失连接配置直接失败，严禁静默跳过；
 * - 在创建临时隔离 schema 之前确保并校验 pgvector（vector）扩展位于 public schema；
 * - 使用真实 Flyway（defaultSchema=临时 schema，schemas=[临时 schema, public]，validateOnMigrate=true，无 repair）
 *   执行完整生产迁移链，测试结束自动 DROP SCHEMA CASCADE 清理，绝不触碰任何既有业务数据。
 */
public final class PostgresTestDatabaseSupport {

	private PostgresTestDatabaseSupport() {
	}

	public record DbConfig(String url, String user, String password) {
	}

	public static DbConfig resolveOrSkip(String legacyUrlEnv, String legacyUserEnv, String legacyPasswordEnv) {
		boolean requirePostgres = "true".equalsIgnoreCase(System.getenv("V212_REQUIRE_POSTGRES"));
		String url = firstNonBlank(
				legacyUrlEnv == null ? null : System.getenv(legacyUrlEnv),
				System.getenv("V212_TEST_DB_URL"),
				System.getenv("SALES_AGENT_TEST_DB_URL"));
		if (url == null) {
			if (requirePostgres) {
				throw new IllegalStateException(
						"V212_REQUIRE_POSTGRES=true 但未提供数据库连接（"
								+ (legacyUrlEnv == null ? "V212_TEST_DB_URL" : legacyUrlEnv + " / V212_TEST_DB_URL")
								+ "），禁止静默跳过数据库集成测试");
			}
			Assumptions.assumeTrue(false, "未提供隔离 PostgreSQL 测试连接环境变量，跳过本地数据库集成测试");
		}
		String user = firstNonBlank(
				legacyUserEnv == null ? null : System.getenv(legacyUserEnv),
				System.getenv("V212_TEST_DB_USER"),
				System.getenv("SALES_AGENT_TEST_DB_USER"),
				"postgres");
		String password = firstNonNull(
				legacyPasswordEnv == null ? null : System.getenv(legacyPasswordEnv),
				System.getenv("V212_TEST_DB_PASSWORD"),
				System.getenv("SALES_AGENT_TEST_DB_PASSWORD"),
				"");
		return new DbConfig(url, user, password);
	}

	public static IsolatedSchema openIsolatedMigratedSchema(String prefix, DbConfig config) throws SQLException {
		boolean requirePgVector = "true".equalsIgnoreCase(System.getenv("V212_REQUIRE_PGVECTOR"));
		String schema = prefix + "_" + UUID.randomUUID().toString().replace("-", "");

		var adminConfig = new HikariConfig();
		adminConfig.setDriverClassName("org.postgresql.Driver");
		adminConfig.setJdbcUrl(config.url());
		adminConfig.setUsername(config.user());
		adminConfig.setPassword(config.password());
		adminConfig.setMaximumPoolSize(2);

		var sep = config.url().contains("?") ? "&" : "?";
		var scopedConfig = new HikariConfig();
		scopedConfig.setDriverClassName("org.postgresql.Driver");
		scopedConfig.setJdbcUrl(config.url() + sep + "currentSchema=" + schema + ",public");
		scopedConfig.setUsername(config.user());
		scopedConfig.setPassword(config.password());
		scopedConfig.setMaximumPoolSize(4);

		var adminDs = new HikariDataSource(adminConfig);
		HikariDataSource scopedDs = null;
		boolean schemaCreated = false;
		try {
			// 在创建隔离测试 schema 前确保 pgvector 位于 public，保证多 schema 迁移均可解析 vector 类型
			ensureExtensionInPublicSchemaIfAvailable(adminDs, "vector", requirePgVector);

			try (var conn = adminDs.getConnection(); var st = conn.createStatement()) {
				st.execute("CREATE SCHEMA " + schema);
				schemaCreated = true;
			}

			scopedDs = new HikariDataSource(scopedConfig);
			var flyway = Flyway.configure()
					.dataSource(scopedDs)
					.defaultSchema(schema)
					.schemas(schema, "public")
					.locations("classpath:db/migration")
					.validateMigrationNaming(true)
					.validateOnMigrate(true)
					.load();
			flyway.migrate();
			flyway.validate();
			return new IsolatedSchema(adminDs, scopedDs, schema);
		}
		catch (RuntimeException | SQLException ex) {
			if (scopedDs != null) {
				scopedDs.close();
			}
			if (schemaCreated) {
				try (var conn = adminDs.getConnection(); var st = conn.createStatement()) {
					st.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
				}
				catch (SQLException ignored) {
				}
			}
			adminDs.close();
			throw ex;
		}
	}

	public static boolean hasExtensionAvailable(HikariDataSource ds, String extName) throws SQLException {
		try (var conn = ds.getConnection();
				var ps = conn.prepareStatement("SELECT EXISTS (SELECT 1 FROM pg_available_extensions WHERE name = ?)")) {
			ps.setString(1, extName);
			try (var rs = ps.executeQuery()) {
				return rs.next() && rs.getBoolean(1);
			}
		}
	}

	public static String loadInstalledExtensionSchema(HikariDataSource ds, String extName) throws SQLException {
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

	public static boolean ensureExtensionInPublicSchemaIfAvailable(
			HikariDataSource adminDs,
			String extName,
			boolean required) throws SQLException {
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

	private static String firstNonBlank(String... values) {
		for (var value : values) {
			if (value != null && !value.isBlank()) {
				return value;
			}
		}
		return null;
	}

	private static String firstNonNull(String... values) {
		for (var value : values) {
			if (value != null) {
				return value;
			}
		}
		return "";
	}

	public static final class IsolatedSchema implements AutoCloseable {
		private final HikariDataSource adminDs;
		private final HikariDataSource scopedDs;
		private final String schema;

		private IsolatedSchema(HikariDataSource adminDs, HikariDataSource scopedDs, String schema) {
			this.adminDs = adminDs;
			this.scopedDs = scopedDs;
			this.schema = schema;
		}

		public HikariDataSource dataSource() {
			return scopedDs;
		}

		public String schema() {
			return schema;
		}

		@Override
		public void close() throws SQLException {
			try {
				scopedDs.close();
			}
			finally {
				try (var conn = adminDs.getConnection(); var st = conn.createStatement()) {
					st.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
				}
				finally {
					adminDs.close();
				}
			}
		}
	}
}
