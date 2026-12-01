package com.yourcompany.salesagent.lead.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.HashMap;
import java.util.UUID;

import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.type.JdbcType;
import org.junit.jupiter.api.Test;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.yourcompany.salesagent.customer.domain.CustomerSource;
import com.yourcompany.salesagent.lead.domain.LeadStatus;
import com.yourcompany.salesagent.shared.persistence.UuidTypeHandler;

class LeadMapperXmlTests {

	@Test
	void castsNullableJsonbBuildObjectParametersExplicitlyForPostgres() throws Exception {
		var configuration = new MybatisConfiguration();
		configuration.getTypeHandlerRegistry().register(UUID.class, JdbcType.OTHER, UuidTypeHandler.class);
		configuration.getTypeHandlerRegistry().register(UUID.class, UuidTypeHandler.class);
		configuration.addMapper(LeadMapper.class);
		try (var input = getClass().getResourceAsStream("/mapper/lead/LeadMapper.xml")) {
			new XMLMapperBuilder(input, configuration, "mapper/lead/LeadMapper.xml", configuration.getSqlFragments()).parse();
		}

		var params = new HashMap<String, Object>();
		params.put("id", UUID.randomUUID());
		params.put("leadId", UUID.randomUUID());
		params.put("organizationId", UUID.randomUUID());
		params.put("ownerMemberId", null);
		params.put("company", "星辰智造科技有限公司");
		params.put("industry", "智能制造");
		params.put("source", CustomerSource.IMPORT);
		params.put("status", LeadStatus.NEW);
		params.put("score", null);
		params.put("nextAction", null);
		params.put("nextFollowUpAt", null);
		params.put("now", Instant.now());

		var insertSql = configuration.getMappedStatement(LeadMapper.class.getName() + ".insertLead")
				.getBoundSql(params).getSql();
		assertThat(insertSql).contains("CAST(? AS text)", "CAST(? AS integer)");

		var updateSql = configuration.getMappedStatement(LeadMapper.class.getName() + ".updateLead")
				.getBoundSql(params).getSql();
		assertThat(updateSql).contains("CAST(? AS text)", "CAST(? AS integer)");
	}
}
