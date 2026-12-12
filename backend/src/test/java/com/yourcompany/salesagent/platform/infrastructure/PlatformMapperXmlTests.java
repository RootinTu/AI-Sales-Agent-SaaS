package com.yourcompany.salesagent.platform.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.type.JdbcType;
import org.junit.jupiter.api.Test;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.yourcompany.salesagent.shared.persistence.UuidTypeHandler;

class PlatformMapperXmlTests {

	@Test
	void parsesMapperXmlAndUsesRealModelCallTable() throws Exception {
		var configuration = new MybatisConfiguration();
		configuration.getTypeHandlerRegistry().register(UUID.class, JdbcType.OTHER, UuidTypeHandler.class);
		configuration.getTypeHandlerRegistry().register(UUID.class, UuidTypeHandler.class);
		configuration.addMapper(PlatformMapper.class);
		try (var input = getClass().getResourceAsStream("/mapper/platform/PlatformMapper.xml")) {
			assertThat(input).isNotNull();
			assertThatCode(() -> new XMLMapperBuilder(
					input,
					configuration,
					"mapper/platform/PlatformMapper.xml",
					configuration.getSqlFragments()).parse())
					.doesNotThrowAnyException();
		}
		try (var raw = getClass().getResourceAsStream("/mapper/platform/PlatformMapper.xml")) {
			String xml = new String(raw.readAllBytes(), StandardCharsets.UTF_8);
			assertThat(xml).contains("FROM model_call");
			assertThat(xml).doesNotContain("model_call_log");
			assertThat(xml).doesNotContain("total_tokens");
		}
	}
}
