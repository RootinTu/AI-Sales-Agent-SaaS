package com.yourcompany.salesagent.wecom.infrastructure;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.apache.ibatis.annotations.Param;

public interface WeComBotMapper {

	WeComBotConfigRow selectConfig(@Param("organizationId") UUID organizationId);

	List<WeComBotConfigRow> selectEnabledConfigs();

	long countOtherOrganizationBotId(
			@Param("organizationId") UUID organizationId,
			@Param("botId") String botId);

	int insertConfig(WeComBotConfigRow row);

	int updateConfig(WeComBotConfigRow row);

	int updateConnectionState(
			@Param("organizationId") UUID organizationId,
			@Param("lastConnectedAt") Instant lastConnectedAt,
			@Param("lastError") String lastError,
			@Param("updatedAt") Instant updatedAt);

	int touchLastMessageAt(
			@Param("organizationId") UUID organizationId,
			@Param("lastMessageAt") Instant lastMessageAt);

	WeComMemberBindingRow selectMemberByWeComUserId(
			@Param("organizationId") UUID organizationId,
			@Param("wecomUserId") String wecomUserId);

	int insertImportLogIfAbsent(
			@Param("id") UUID id,
			@Param("organizationId") UUID organizationId,
			@Param("memberId") UUID memberId,
			@Param("wecomUserId") String wecomUserId,
			@Param("wecomMsgId") String wecomMsgId,
			@Param("importType") String importType,
			@Param("filename") String filename,
			@Param("status") String status,
			@Param("summary") String summary,
			@Param("createdAt") Instant createdAt);

	int updateImportLog(
			@Param("organizationId") UUID organizationId,
			@Param("id") UUID id,
			@Param("importType") String importType,
			@Param("filename") String filename,
			@Param("status") String status,
			@Param("summary") String summary);

	List<WeComImportLogRow> selectRecentImportLogs(
			@Param("organizationId") UUID organizationId,
			@Param("limit") int limit);
}
