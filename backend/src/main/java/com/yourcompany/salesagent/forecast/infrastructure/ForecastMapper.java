package com.yourcompany.salesagent.forecast.infrastructure;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.apache.ibatis.annotations.Param;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;

public interface ForecastMapper {

	String selectOrganizationTimezone(@Param("organizationId") UUID organizationId);

	int countActiveMember(
			@Param("organizationId") UUID organizationId,
			@Param("memberId") UUID memberId);

	List<String> selectAvailableCurrencies(
			@Param("organizationId") UUID organizationId,
			@Param("ownerId") UUID ownerId);

	ForecastAggregateRow selectSummary(
			@Param("organizationId") UUID organizationId,
			@Param("ownerId") UUID ownerId,
			@Param("currency") String currency,
			@Param("startDate") LocalDate startDate,
			@Param("endDate") LocalDate endDate,
			@Param("startInstant") Instant startInstant,
			@Param("endInstant") Instant endInstant);

	List<ForecastOwnerAggregateRow> selectOwnerAggregates(
			@Param("organizationId") UUID organizationId,
			@Param("ownerId") UUID ownerId,
			@Param("currency") String currency,
			@Param("startDate") LocalDate startDate,
			@Param("endDate") LocalDate endDate,
			@Param("startInstant") Instant startInstant,
			@Param("endInstant") Instant endInstant);

	IPage<ForecastOpportunityRow> selectOpportunities(
			Page<ForecastOpportunityRow> page,
			@Param("organizationId") UUID organizationId,
			@Param("ownerId") UUID ownerId,
			@Param("currency") String currency,
			@Param("bucket") String bucket,
			@Param("startDate") LocalDate startDate,
			@Param("endDate") LocalDate endDate,
			@Param("startInstant") Instant startInstant,
			@Param("endInstant") Instant endInstant);

	List<ForecastOpportunityRow> selectOpportunitiesForExport(
			@Param("organizationId") UUID organizationId,
			@Param("ownerId") UUID ownerId,
			@Param("currency") String currency,
			@Param("bucket") String bucket,
			@Param("startDate") LocalDate startDate,
			@Param("endDate") LocalDate endDate,
			@Param("startInstant") Instant startInstant,
			@Param("endInstant") Instant endInstant,
			@Param("limit") int limit,
			@Param("offset") int offset);

	long countOpportunitiesForExport(
			@Param("organizationId") UUID organizationId,
			@Param("ownerId") UUID ownerId,
			@Param("currency") String currency,
			@Param("bucket") String bucket,
			@Param("startDate") LocalDate startDate,
			@Param("endDate") LocalDate endDate,
			@Param("startInstant") Instant startInstant,
			@Param("endInstant") Instant endInstant);

	List<SalesTargetRow> selectTargets(
			@Param("organizationId") UUID organizationId,
			@Param("periodType") String periodType,
			@Param("periodKey") String periodKey,
			@Param("currency") String currency);

	SalesTargetRow selectTargetByUniqueKey(
			@Param("organizationId") UUID organizationId,
			@Param("scopeType") String scopeType,
			@Param("ownerMemberId") UUID ownerMemberId,
			@Param("periodType") String periodType,
			@Param("periodKey") String periodKey,
			@Param("currency") String currency);

	int insertTarget(
			@Param("id") UUID id,
			@Param("organizationId") UUID organizationId,
			@Param("scopeType") String scopeType,
			@Param("ownerMemberId") UUID ownerMemberId,
			@Param("periodType") String periodType,
			@Param("periodKey") String periodKey,
			@Param("periodStart") LocalDate periodStart,
			@Param("periodEnd") LocalDate periodEnd,
			@Param("targetAmount") BigDecimal targetAmount,
			@Param("currency") String currency,
			@Param("actorMemberId") UUID actorMemberId,
			@Param("now") Instant now);

	int updateTarget(
			@Param("organizationId") UUID organizationId,
			@Param("id") UUID id,
			@Param("targetAmount") BigDecimal targetAmount,
			@Param("actorMemberId") UUID actorMemberId,
			@Param("expectedVersion") long expectedVersion,
			@Param("now") Instant now);
}
