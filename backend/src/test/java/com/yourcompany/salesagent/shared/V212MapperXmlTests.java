package com.yourcompany.salesagent.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.mapping.ResultMap;
import org.apache.ibatis.type.JdbcType;
import org.junit.jupiter.api.Test;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.yourcompany.salesagent.analytics.infrastructure.AnalyticsMapper;
import com.yourcompany.salesagent.audit.infrastructure.AuditEventMapper;
import com.yourcompany.salesagent.customer.infrastructure.CustomerImportMapper;
import com.yourcompany.salesagent.forecast.infrastructure.ForecastMapper;
import com.yourcompany.salesagent.shared.persistence.JsonbMapTypeHandler;
import com.yourcompany.salesagent.shared.persistence.UuidTypeHandler;

class V212MapperXmlTests {

	@Test
	void parsesAndInstantiatesAllV212RecordResultMapsWithRealMyBatisObjectFactory() throws Exception {
		var configuration = new MybatisConfiguration();
		configuration.getTypeHandlerRegistry().register(UUID.class, JdbcType.OTHER, UuidTypeHandler.class);
		configuration.getTypeHandlerRegistry().register(UUID.class, UuidTypeHandler.class);
		configuration.getTypeHandlerRegistry().register(Map.class, JsonbMapTypeHandler.class);
		configuration.addMapper(ForecastMapper.class);
		configuration.addMapper(AnalyticsMapper.class);
		configuration.addMapper(CustomerImportMapper.class);
		configuration.addMapper(AuditEventMapper.class);

		parseXml(configuration, "/mapper/forecast/ForecastMapper.xml");
		parseXml(configuration, "/mapper/analytics/AnalyticsMapper.xml");
		parseXml(configuration, "/mapper/customer/CustomerImportMapper.xml");
		parseXml(configuration, "/mapper/audit/AuditEventMapper.xml");

		// 实际使用 MyBatis 3.5.19 的 ObjectFactory + ResultMap constructorResultMappings 构造全部 Record 对象，
		// 确保 int/_int、long/_long 与 Java Record 真实构造器签名 100% 匹配，绝不抛出 NoSuchMethodException！
		var uniqueResultMaps = new LinkedHashSet<ResultMap>();
		for (var name : configuration.getResultMapNames()) {
			if (name.contains("ForecastMapper.") || name.contains("AnalyticsMapper.") || name.contains("CustomerImportMapper.")) {
				var rm = configuration.getResultMap(name);
				if (!rm.getConstructorResultMappings().isEmpty()) {
					uniqueResultMaps.add(rm);
				}
			}
		}
		assertThat(uniqueResultMaps).hasSize(15);

		var objectFactory = configuration.getObjectFactory();
		for (var resultMap : uniqueResultMaps) {
			var argTypes = new ArrayList<Class<?>>();
			var argValues = new ArrayList<Object>();
			for (var mapping : resultMap.getConstructorResultMappings()) {
				Class<?> javaType = mapping.getJavaType();
				argTypes.add(javaType);
				argValues.add(sampleValueFor(javaType));
			}
			Object constructed = objectFactory.create(resultMap.getType(), argTypes, argValues);
			assertThat(constructed)
					.as("Constructing resultMap %s -> %s", resultMap.getId(), resultMap.getType().getSimpleName())
					.isInstanceOf(resultMap.getType());
		}

		// 校验关键 SQL 业务约束
		var forecastSummarySql = configuration.getMappedStatement(
				"com.yourcompany.salesagent.forecast.infrastructure.ForecastMapper.selectSummary")
				.getBoundSql(Map.of("organizationId", UUID.randomUUID(), "currency", "CNY")).getSql();
		assertThat(forecastSummarySql)
				.contains("COALESCE(o.closed_at, won_evt.won_at)")
				.doesNotContain("o.updated_at");

		var salesSql = configuration.getMappedStatement(
				"com.yourcompany.salesagent.analytics.infrastructure.AnalyticsMapper.selectSalesMetrics")
				.getBoundSql(Map.of("organizationId", UUID.randomUUID(), "currency", "CNY")).getSql();
		assertThat(salesSql)
				.contains("effective_currency = ?")
				.contains("excluded_other_currency_won_count");

		var aiSql = configuration.getMappedStatement(
				"com.yourcompany.salesagent.analytics.infrastructure.AnalyticsMapper.selectAiMetrics")
				.getBoundSql(Map.of("organizationId", UUID.randomUUID(), "ownerId", UUID.randomUUID())).getSql();
		assertThat(aiSql)
				.contains("mc.member_id = ?")
				.contains("cost_currency_count")
				.doesNotContain("mc.actor_member_id");

		var outreachSql = configuration.getMappedStatement(
				"com.yourcompany.salesagent.analytics.infrastructure.AnalyticsMapper.selectOutreachMetrics")
				.getBoundSql(Map.of("organizationId", UUID.randomUUID())).getSql();
		assertThat(outreachSql)
				.contains("f.status = 'COMPLETED'")
				.contains("replied_outreach_count")
				.doesNotContain("f.status = 'DONE'");

		var funnelSql = configuration.getMappedStatement(
				"com.yourcompany.salesagent.analytics.infrastructure.AnalyticsMapper.selectFunnelCounts")
				.getBoundSql(Map.of("organizationId", UUID.randomUUID())).getSql();
		assertThat(funnelSql)
				.contains("identified_targets")
				.doesNotContain("processed_count");

		var claimImportSql = configuration.getMappedStatement(
				"com.yourcompany.salesagent.customer.infrastructure.CustomerImportMapper.claimJobForConfirm")
				.getBoundSql(Map.of("organizationId", UUID.randomUUID(), "id", UUID.randomUUID())).getSql();
		assertThat(claimImportSql)
				.contains("status = 'PREVIEWED'")
				.contains("confirm_request_hash = ?")
				.contains("lease_expires_at = ?")
				.contains("version = version + 1");

		// Round-3 P0 回归：禁止直接查询不存在的 c.score / c.estimated_value / c.next_action，必须从 attributes JSONB 读取并携带 version
		var duplicateCheckSql = configuration.getMappedStatement(
				"com.yourcompany.salesagent.customer.infrastructure.CustomerImportMapper.selectExistingCustomersForDuplicateCheck")
				.getBoundSql(Map.of("organizationId", UUID.randomUUID())).getSql();
		assertThat(duplicateCheckSql)
				.contains("c.attributes ->> 'score'")
				.contains("c.attributes ->> 'estimatedValue'")
				.contains("c.attributes ->> 'nextAction'")
				.contains("c.version")
				.doesNotContain("c.score")
				.doesNotContain("c.estimated_value")
				.doesNotContain("c.next_action");

		// Round-3 P1 回归：deleteExpiredJobs 禁止删除 PROCESSING；finishJob 必须约束 status='PROCESSING'；含租约回收与组织咨询锁
		var deleteExpiredSql = configuration.getMappedStatement(
				"com.yourcompany.salesagent.customer.infrastructure.CustomerImportMapper.deleteExpiredJobs")
				.getBoundSql(Map.of("now", Instant.now())).getSql();
		assertThat(deleteExpiredSql).doesNotContain("PROCESSING");

		var finishJobSql = configuration.getMappedStatement(
				"com.yourcompany.salesagent.customer.infrastructure.CustomerImportMapper.finishJob")
				.getBoundSql(Map.of("organizationId", UUID.randomUUID(), "id", UUID.randomUUID())).getSql();
		assertThat(finishJobSql).contains("status = 'PROCESSING'");

		var reclaimSql = configuration.getMappedStatement(
				"com.yourcompany.salesagent.customer.infrastructure.CustomerImportMapper.reclaimExpiredProcessingJobs")
				.getBoundSql(Map.of("now", Instant.now())).getSql();
		assertThat(reclaimSql).contains("lease_expires_at");

		var lockSql = configuration.getMappedStatement(
				"com.yourcompany.salesagent.customer.infrastructure.CustomerImportMapper.lockOrganizationForImport")
				.getBoundSql(Map.of("organizationId", UUID.randomUUID())).getSql();
		assertThat(lockSql).contains("pg_advisory_xact_lock");

		var forecastExportLostSql = configuration.getMappedStatement(
				"com.yourcompany.salesagent.forecast.infrastructure.ForecastMapper.selectOpportunitiesForExport")
				.getBoundSql(Map.of(
						"organizationId", UUID.randomUUID(),
						"currency", "CNY",
						"bucket", "LOST",
						"limit", 500,
						"offset", 0)).getSql();
		assertThat(forecastExportLostSql).contains("status = 'LOST'");

		var forecastExportCommitSql = configuration.getMappedStatement(
				"com.yourcompany.salesagent.forecast.infrastructure.ForecastMapper.selectOpportunitiesForExport")
				.getBoundSql(Map.of(
						"organizationId", UUID.randomUUID(),
						"currency", "CNY",
						"bucket", "COMMIT",
						"limit", 500,
						"offset", 0)).getSql();
		assertThat(forecastExportCommitSql).contains("forecast_category = 'COMMIT'");
	}

	private static Object sampleValueFor(Class<?> type) {
		if (type == int.class || type == Integer.class) return 1;
		if (type == long.class || type == Long.class) return 1L;
		if (type == boolean.class || type == Boolean.class) return true;
		if (type == String.class) return "sample";
		if (type == UUID.class) return UUID.randomUUID();
		if (type == BigDecimal.class) return BigDecimal.TEN;
		if (type == Instant.class) return Instant.parse("2026-12-22T00:00:00Z");
		if (type == LocalDate.class) return LocalDate.of(2026, 12, 22);
		if (Map.class.isAssignableFrom(type)) return Map.of("k", "v");
		if (List.class.isAssignableFrom(type)) return List.of();
		return null;
	}

	private void parseXml(MybatisConfiguration configuration, String resource) throws Exception {
		try (var input = getClass().getResourceAsStream(resource)) {
			assertThat(input).as("Mapper XML resource %s", resource).isNotNull();
			assertThatCode(() -> new XMLMapperBuilder(input, configuration, resource, configuration.getSqlFragments()).parse())
					.doesNotThrowAnyException();
		}
	}
}
