package com.yourcompany.salesagent.forecast.api;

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
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import com.yourcompany.salesagent.auth.security.AuthPrincipal;
import com.yourcompany.salesagent.forecast.application.ForecastService;
import com.yourcompany.salesagent.shared.api.PageResponse;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

@Validated
@RestController
@PreAuthorize("isAuthenticated()")
@RequestMapping("/api/v1/forecast")
public class ForecastController {

	private final ForecastService forecastService;

	public ForecastController(ForecastService forecastService) {
		this.forecastService = forecastService;
	}

	@GetMapping("/summary")
	public ForecastSummaryResponse summary(
			Authentication authentication,
			@RequestParam(defaultValue = "QUARTER") ForecastPeriodType periodType,
			@RequestParam(required = false) String periodKey,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startDate,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate,
			@RequestParam(required = false) UUID ownerId,
			@RequestParam(defaultValue = "CNY") String currency) {
		return forecastService.getSummary(
				principal(authentication), periodType, periodKey, startDate, endDate, ownerId, currency);
	}

	@GetMapping("/owners")
	public List<ForecastOwnerRowResponse> owners(
			Authentication authentication,
			@RequestParam(defaultValue = "QUARTER") ForecastPeriodType periodType,
			@RequestParam(required = false) String periodKey,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startDate,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate,
			@RequestParam(required = false) UUID ownerId,
			@RequestParam(defaultValue = "CNY") String currency) {
		return forecastService.getOwners(
				principal(authentication), periodType, periodKey, startDate, endDate, ownerId, currency);
	}

	@GetMapping("/opportunities")
	public PageResponse<ForecastOpportunityResponse> opportunities(
			Authentication authentication,
			@RequestParam(defaultValue = "QUARTER") ForecastPeriodType periodType,
			@RequestParam(required = false) String periodKey,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startDate,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate,
			@RequestParam(required = false) UUID ownerId,
			@RequestParam(defaultValue = "CNY") String currency,
			@RequestParam(defaultValue = "ALL") String bucket,
			@RequestParam(defaultValue = "0") @Min(0) int page,
			@RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
		return PageResponse.from(forecastService.getOpportunities(
				principal(authentication), periodType, periodKey, startDate, endDate, ownerId, currency, bucket, page, size));
	}

	@GetMapping("/targets")
	public List<SalesTargetResponse> listTargets(
			Authentication authentication,
			@RequestParam(defaultValue = "QUARTER") ForecastPeriodType periodType,
			@RequestParam(required = false) String periodKey,
			@RequestParam(defaultValue = "CNY") String currency) {
		return forecastService.listTargets(principal(authentication), periodType, periodKey, currency);
	}

	@PutMapping("/targets")
	@PreAuthorize("hasAnyRole('OWNER', 'ADMIN', 'MANAGER')")
	public SalesTargetResponse upsertTarget(
			Authentication authentication,
			@Valid @RequestBody SalesTargetUpsertRequest request) {
		return forecastService.upsertTarget(principal(authentication), request);
	}

	@GetMapping("/export")
	public ResponseEntity<StreamingResponseBody> export(
			Authentication authentication,
			@RequestParam(defaultValue = "QUARTER") ForecastPeriodType periodType,
			@RequestParam(required = false) String periodKey,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startDate,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate,
			@RequestParam(required = false) UUID ownerId,
			@RequestParam(defaultValue = "CNY") String currency,
			@RequestParam(defaultValue = "ALL") String bucket,
			@RequestParam(defaultValue = "xlsx") String format) {
		var streaming = forecastService.prepareForecastExport(
				principal(authentication), periodType, periodKey, startDate, endDate, ownerId, currency, bucket, format);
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
