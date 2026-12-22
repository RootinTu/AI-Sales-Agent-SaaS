package com.yourcompany.salesagent.analytics.infrastructure;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.apache.ibatis.annotations.Param;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;

public interface AnalyticsMapper {

	String selectOrganizationTimezone(@Param("organizationId") UUID organizationId);

	int countActiveMember(
			@Param("organizationId") UUID organizationId,
			@Param("memberId") UUID memberId);

	List<String> selectAvailableCurrencies(
			@Param("organizationId") UUID organizationId,
			@Param("ownerId") UUID ownerId);

	AnalyticsSalesRow selectSalesMetrics(
			@Param("organizationId") UUID organizationId,
			@Param("ownerId") UUID ownerId,
			@Param("currency") String currency,
			@Param("startDate") LocalDate startDate,
			@Param("endDate") LocalDate endDate,
			@Param("today") LocalDate today,
			@Param("startInstant") Instant startInstant,
			@Param("endInstant") Instant endInstant);

	AnalyticsAiRow selectAiMetrics(
			@Param("organizationId") UUID organizationId,
			@Param("ownerId") UUID ownerId,
			@Param("startInstant") Instant startInstant,
			@Param("endInstant") Instant endInstant);

	List<AnalyticsCurrencyCostRow> selectModelCostByCurrency(
			@Param("organizationId") UUID organizationId,
			@Param("ownerId") UUID ownerId,
			@Param("startInstant") Instant startInstant,
			@Param("endInstant") Instant endInstant);

	AnalyticsOutreachRow selectOutreachMetrics(
			@Param("organizationId") UUID organizationId,
			@Param("ownerId") UUID ownerId,
			@Param("startInstant") Instant startInstant,
			@Param("endInstant") Instant endInstant);

	AnalyticsFunnelCountsRow selectFunnelCounts(
			@Param("organizationId") UUID organizationId,
			@Param("ownerId") UUID ownerId,
			@Param("startInstant") Instant startInstant,
			@Param("endInstant") Instant endInstant);

	IPage<AnalyticsFunnelDetailRow> selectFunnelDetails(
			Page<AnalyticsFunnelDetailRow> page,
			@Param("organizationId") UUID organizationId,
			@Param("ownerId") UUID ownerId,
			@Param("stage") String stage,
			@Param("startInstant") Instant startInstant,
			@Param("endInstant") Instant endInstant);

	List<AnalyticsTrendRow> selectDailyTrends(
			@Param("organizationId") UUID organizationId,
			@Param("ownerId") UUID ownerId,
			@Param("currency") String currency,
			@Param("startDate") LocalDate startDate,
			@Param("endDate") LocalDate endDate,
			@Param("startInstant") Instant startInstant,
			@Param("endInstant") Instant endInstant,
			@Param("timezone") String timezone);

	List<AnalyticsModelUsageRow> selectModelUsageBreakdown(
			@Param("organizationId") UUID organizationId,
			@Param("ownerId") UUID ownerId,
			@Param("startInstant") Instant startInstant,
			@Param("endInstant") Instant endInstant);
}
