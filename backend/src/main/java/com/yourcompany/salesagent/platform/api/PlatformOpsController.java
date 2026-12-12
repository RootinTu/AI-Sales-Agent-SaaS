package com.yourcompany.salesagent.platform.api;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.yourcompany.salesagent.auth.security.AuthPrincipal;
import com.yourcompany.salesagent.platform.application.PlatformOpsService;
import com.yourcompany.salesagent.shared.api.PageResponse;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

@Validated
@RestController
@PreAuthorize("isAuthenticated()")
@RequestMapping("/api/v1/platform")
public class PlatformOpsController {

	private final PlatformOpsService service;

	public PlatformOpsController(PlatformOpsService service) {
		this.service = service;
	}

	@GetMapping("/overview")
	public PlatformOverviewResponse overview(Authentication authentication) {
		return service.getOverview(principal(authentication));
	}

	@GetMapping("/plans")
	public List<PlatformPlanResponse> plans(Authentication authentication) {
		return service.listPlans(principal(authentication));
	}

	@PostMapping("/plans")
	@ResponseStatus(HttpStatus.CREATED)
	public PlatformPlanResponse createPlan(
			Authentication authentication,
			@Valid @RequestBody PlatformPlanRequest request) {
		return service.createPlan(principal(authentication), request);
	}

	@PutMapping("/plans/{code}")
	public PlatformPlanResponse updatePlan(
			Authentication authentication,
			@PathVariable String code,
			@Valid @RequestBody PlatformPlanRequest request) {
		return service.updatePlan(principal(authentication), code, request);
	}

	@DeleteMapping("/plans/{code}")
	public ResponseEntity<Void> deletePlan(
			Authentication authentication,
			@PathVariable String code) {
		service.deletePlan(principal(authentication), code);
		return ResponseEntity.noContent().build();
	}

	@GetMapping("/tenants")
	public PageResponse<PlatformTenantResponse> tenants(
			Authentication authentication,
			@RequestParam(defaultValue = "") String keyword,
			@RequestParam(defaultValue = "") String planCode,
			@RequestParam(defaultValue = "") String status,
			@RequestParam(defaultValue = "0") @Min(0) int page,
			@RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
		return PageResponse.from(service.findTenants(principal(authentication), keyword, planCode, status, page, size));
	}

	@PatchMapping("/tenants/{organizationId}/subscription")
	public PlatformTenantResponse updateSubscription(
			Authentication authentication,
			@PathVariable UUID organizationId,
			@Valid @RequestBody UpdateTenantSubscriptionRequest request) {
		return service.updateTenantSubscription(principal(authentication), organizationId, request);
	}

	@GetMapping("/license-codes")
	public PageResponse<LicenseCodeResponse> licenseCodes(
			Authentication authentication,
			@RequestParam(defaultValue = "") String status,
			@RequestParam(defaultValue = "") String keyword,
			@RequestParam(defaultValue = "0") @Min(0) int page,
			@RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
		return PageResponse.from(service.findLicenseCodes(principal(authentication), status, keyword, page, size));
	}

	@PostMapping("/license-codes")
	public List<LicenseCodeResponse> generateLicenseCodes(
			Authentication authentication,
			@Valid @RequestBody GenerateLicenseCodesRequest request) {
		return service.generateLicenseCodes(principal(authentication), request);
	}

	@PostMapping("/license-codes/{id}/revoke")
	public ResponseEntity<Void> revokeLicenseCode(
			Authentication authentication,
			@PathVariable UUID id) {
		service.revokeLicenseCode(principal(authentication), id);
		return ResponseEntity.noContent().build();
	}

	private static AuthPrincipal principal(Authentication authentication) {
		return (AuthPrincipal) authentication.getPrincipal();
	}
}
