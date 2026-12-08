package com.yourcompany.salesagent.ai.infrastructure;

import java.util.UUID;

import org.apache.ibatis.annotations.Param;

import com.yourcompany.salesagent.ai.domain.AiModelConfiguration;

public interface MemberAiModelConfigurationMapper {

	AiModelConfiguration selectByOrgAndMember(
			@Param("organizationId") UUID organizationId,
			@Param("memberId") UUID memberId);

	int insert(AiModelConfiguration configuration);

	int update(AiModelConfiguration configuration);
}
