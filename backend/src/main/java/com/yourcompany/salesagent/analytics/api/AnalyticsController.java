package com.yourcompany.salesagent.analytics.api;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import com.yourcompany.salesagent.analytics.application.AnalyticsService;
import com.yourcompany.salesagent.auth.security.AuthPrincipal;
import com.yourcompany.salesagent.shared.api.PageResponse;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

@Validated
@RestController
@PreAuthorize("isAuthenticated()")
@RequestMapping("/api/v1/analytics")
public class AnalyticsController {

	private final AnalyticsService analyticsService;

	public AnalyticsController(AnalyticsService analyticsService) {
		this.analyticsService = analyticsService;
	}

	@GetMapping("/overview")
	public AnalyticsOverviewResponse overview(
			Authentication authentication,
			@RequestParam(defaultValue = "LAST_30_DAYS") AnalyticsRangePreset preset,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startDate,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate,
			@RequestParam(required = false) UUID ownerId,
			@RequestParam(defaultValue = "CNY") String currency) {
		return analyticsService.getOverview(principal(authentication), preset, startDate, endDate, ownerId, currency);
	}

	@GetMapping("/trends")
	public List<AnalyticsTrendPointResponse> trends(
			Authentication authentication,
			@RequestParam(defaultValue = "LAST_30_DAYS") AnalyticsRangePreset preset,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startDate,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate,
			@RequestParam(required = false) UUID ownerId,
			@RequestParam(defaultValue = "CNY") String currency) {
		return analyticsService.getTrends(principal(authentication), preset, startDate, endDate, ownerId, currency);
	}

	@GetMapping("/funnel")
	public AnalyticsFunnelResponse funnel(
			Authentication authentication,
			@RequestParam(defaultValue = "LAST_30_DAYS") AnalyticsRangePreset preset,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startDate,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate,
			@RequestParam(required = false) UUID ownerId) {
		return analyticsService.getFunnel(principal(authentication), preset, startDate, endDate, ownerId);
	}

	@GetMapping("/funnel/details")
	public PageResponse<AnalyticsFunnelDetailResponse> funnelDetails(
			Authentication authentication,
			@RequestParam(defaultValue = "IDENTIFIED") String stage,
			@RequestParam(defaultValue = "LAST_30_DAYS") AnalyticsRangePreset preset,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startDate,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate,
			@RequestParam(required = false) UUID ownerId,
			@RequestParam(defaultValue = "0") @Min(0) int page,
			@RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
		return PageResponse.from(analyticsService.getFunnelDetails(
				principal(authentication), stage, preset, startDate, endDate, ownerId, page, size));
	}

	@GetMapping("/agent-usage")
	public AnalyticsAgentUsageResponse agentUsage(
			Authentication authentication,
			@RequestParam(defaultValue = "LAST_30_DAYS") AnalyticsRangePreset preset,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startDate,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate,
			@RequestParam(required = false) UUID ownerId) {
		return analyticsService.getAgentUsage(principal(authentication), preset, startDate, endDate, ownerId);
	}

	@GetMapping("/export")
	public ResponseEntity<StreamingResponseBody> export(
			Authentication authentication,
			@RequestParam(defaultValue = "LAST_30_DAYS") AnalyticsRangePreset preset,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startDate,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate,
			@RequestParam(required = false) UUID ownerId,
			@RequestParam(defaultValue = "CNY") String currency,
			@RequestParam(defaultValue = "xlsx") String format) {
		var streaming = analyticsService.prepareAnalyticsExport(
				principal(authentication), preset, startDate, endDate, ownerId, currency, format);
		var encoded = URLEncoder.encode(streaming.filename(), StandardCharsets.UTF_8).replace("+", "%20");
		var encodedScope = URLEncoder.encode(streaming.contentScope(), StandardCharsets.UTF_8).replace("+", "%20");
		return ResponseEntity.ok()
				.contentType(MediaType.parseMediaType(streaming.mediaType()))
				.header(HttpHeaders.CONTENT_DISPOSITION,
						ContentDisposition.attachment().filename(streaming.filename(), StandardCharsets.UTF_8).build().toString())
				.header("X-Export-Filename", encoded)
				.header("X-Export-Total-Rows", String.valueOf(streaming.totalRows()))
				.header("X-Export-Truncated", String.valueOf(streaming.truncated()))
				.header("X-Export-Scope", encodedScope)
				.body(streaming.body());
	}

	private static AuthPrincipal principal(Authentication authentication) {
		return (AuthPrincipal) authentication.getPrincipal();
	}
}
