package com.yourcompany.salesagent.admin.api;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.yourcompany.salesagent.admin.application.AdminService;
import com.yourcompany.salesagent.admin.domain.MemberRole;
import com.yourcompany.salesagent.admin.domain.MemberStatus;
import com.yourcompany.salesagent.auth.security.AuthPrincipal;
import com.yourcompany.salesagent.platform.api.RedeemLicenseRequest;
import com.yourcompany.salesagent.platform.api.RedeemLicenseResponse;
import com.yourcompany.salesagent.platform.application.PlatformOpsService;
import com.yourcompany.salesagent.shared.api.PageResponse;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

@Validated
@RestController
@RequestMapping("/api/v1/admin")
@PreAuthorize("hasAnyRole('OWNER', 'ADMIN')")
public class AdminController {

	private final AdminService adminService;
	private final PlatformOpsService platformOpsService;

	public AdminController(AdminService adminService, ObjectProvider<PlatformOpsService> platformOpsServiceProvider) {
		this.adminService = adminService;
		this.platformOpsService = platformOpsServiceProvider.getIfAvailable();
	}

	@GetMapping("/members")
	public PageResponse<AdminMemberResponse> findMembers(
			Authentication authentication,
			@RequestParam(defaultValue = "") String keyword,
			@RequestParam(required = false) MemberRole role,
			@RequestParam(required = false) MemberStatus status,
			@RequestParam(defaultValue = "0") @Min(0) int page,
			@RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
		return PageResponse.from(adminService.findMembers(
				principal(authentication), keyword, role, status, page, size));
	}

	@GetMapping("/members/directory")
	public List<AdminDirectoryCandidateResponse> findDirectoryCandidates(
			Authentication authentication,
			@RequestParam(defaultValue = "") String keyword) {
		return adminService.findDirectoryCandidates(principal(authentication), keyword);
	}

	@PostMapping("/members")
	public ResponseEntity<AdminMemberResponse> createMember(
			Authentication authentication,
			@Valid @RequestBody AdminMemberCreateRequest request) {
		var member = adminService.createMember(principal(authentication), request);
		return ResponseEntity.created(URI.create("/api/v1/admin/members/" + member.id())).body(member);
	}

	@PutMapping("/members/{memberId}")
	public AdminMemberResponse updateMember(
			Authentication authentication,
			@PathVariable UUID memberId,
			@Valid @RequestBody AdminMemberUpdateRequest request) {
		return adminService.updateMember(principal(authentication), memberId, request);
	}

	@PutMapping("/members/{memberId}/password")
	public ResponseEntity<Void> resetMemberPassword(
			Authentication authentication,
			@PathVariable UUID memberId,
			@Valid @RequestBody AdminMemberPasswordResetRequest request) {
		adminService.resetMemberPassword(principal(authentication), memberId, request);
		return ResponseEntity.noContent().build();
	}

	@PostMapping("/members/{memberId}/revoke-sessions")
	public Map<String, Integer> revokeMemberSessions(
			Authentication authentication,
			@PathVariable UUID memberId) {
		int revoked = adminService.revokeMemberSessions(principal(authentication), memberId);
		return Map.of("revokedSessions", revoked);
	}

	@PutMapping("/members/{memberId}/token-quota")
	public AdminMemberResponse updateMemberTokenQuota(
			Authentication authentication,
			@PathVariable UUID memberId,
			@Valid @RequestBody MemberTokenQuotaRequest request) {
		return adminService.updateMemberTokenQuota(principal(authentication), memberId, request);
	}

	@PutMapping("/members/{memberId}/wecom-binding")
	public AdminMemberResponse updateMemberWeComBinding(
			Authentication authentication,
			@PathVariable UUID memberId,
			@Valid @RequestBody AdminMemberWeComBindingRequest request) {
		return adminService.updateMemberWeComBinding(principal(authentication), memberId, request);
	}

	@GetMapping("/token-budget")
	public TeamTokenBudgetResponse getTeamTokenBudget(Authentication authentication) {
		return adminService.getTeamTokenBudget(principal(authentication));
	}

	@PutMapping("/token-budget")
	public TeamTokenBudgetResponse updateTeamTokenBudget(
			Authentication authentication,
			@Valid @RequestBody TeamTokenBudgetRequest request) {
		return adminService.updateTeamTokenBudget(principal(authentication), request);
	}

	@GetMapping("/team")
	public AdminTeamResponse getTeam(Authentication authentication) {
		return adminService.getTeam(principal(authentication));
	}

	@PostMapping("/teams")
	public ResponseEntity<AdminTeamResponse> createTeam(
			Authentication authentication,
			@Valid @RequestBody AdminTeamCreateRequest request) {
		var team = adminService.createTeam(principal(authentication), request);
		return ResponseEntity.created(URI.create("/api/v1/admin/teams/" + team.id())).body(team);
	}

	@PutMapping("/team")
	public AdminTeamResponse updateTeam(
			Authentication authentication,
			@Valid @RequestBody AdminTeamUpdateRequest request) {
		return adminService.updateTeam(principal(authentication), request);
	}

	@PostMapping("/team/redeem-license")
	public RedeemLicenseResponse redeemLicense(
			Authentication authentication,
			@Valid @RequestBody RedeemLicenseRequest request) {
		return platformOpsService.redeemLicenseCode(principal(authentication), request.code());
	}

	private static AuthPrincipal principal(Authentication authentication) {
		return (AuthPrincipal) authentication.getPrincipal();
	}
}
