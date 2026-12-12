package com.yourcompany.salesagent.platform.infrastructure;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;

@Mapper
public interface PlatformMapper {

	Boolean isPlatformAdmin(@Param("userId") UUID userId);

	PlatformOverviewRow selectOverview(
			@Param("since30d") Instant since30d,
			@Param("soonThreshold") Instant soonThreshold,
			@Param("now") Instant now);

	IPage<PlatformTenantRow> selectTenants(
			Page<PlatformTenantRow> page,
			@Param("keyword") String keyword,
			@Param("planCode") String planCode,
			@Param("status") String status,
			@Param("since30d") Instant since30d);

	PlatformTenantRow selectTenantById(
			@Param("organizationId") UUID organizationId,
			@Param("since30d") Instant since30d);

	int updateTenantSubscription(
			@Param("organizationId") UUID organizationId,
			@Param("planCode") String planCode,
			@Param("planExpiresAt") Instant planExpiresAt,
			@Param("maxMembers") int maxMembers,
			@Param("status") String status,
			@Param("now") Instant now);

	IPage<LicenseCodeRow> selectLicenseCodes(
			Page<LicenseCodeRow> page,
			@Param("status") String status,
			@Param("keyword") String keyword);

	int insertLicenseCode(LicenseCodeRow row);

	int revokeLicenseCode(@Param("id") UUID id);

	LicenseCodeRow lockActiveLicenseCode(@Param("code") String code);

	int markLicenseCodeRedeemed(
			@Param("id") UUID id,
			@Param("organizationId") UUID organizationId,
			@Param("userId") UUID userId,
			@Param("now") Instant now);

	List<PlatformPlanRow> selectPlans();

	PlatformPlanRow selectPlanByCode(@Param("code") String code);

	int countTenantsByPlan(@Param("code") String code);

	int countLicenseCodesByPlan(@Param("code") String code);

	int insertPlan(PlatformPlanRow row);

	int updatePlan(PlatformPlanRow row);

	int deletePlan(@Param("code") String code);

	record PlatformOverviewRow(
			long totalTenants,
			long activeSvipTenants,
			long suspendedTenants,
			long expiringSoonTenants,
			long totalUsers,
			long totalAiTokens30d,
			long totalAiCalls30d,
			long activeLicenseCodes) {
	}

	record PlatformTenantRow(
			UUID id,
			String slug,
			String name,
			String planCode,
			Instant planExpiresAt,
			int maxMembers,
			String status,
			long totalMembers,
			long activeMembers,
			long aiTokens30d,
			long aiCalls30d,
			Instant createdAt,
			Instant updatedAt) {
	}
}
