package com.yourcompany.salesagent.auth.api;

import java.util.List;

import jakarta.validation.Valid;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.yourcompany.salesagent.auth.application.AuthService;
import com.yourcompany.salesagent.auth.security.AuthPrincipal;
import com.yourcompany.salesagent.platform.application.PlatformAccessService;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

	private final AuthService authService;
	private final PlatformAccessService platformAccessService;

	public AuthController(AuthService authService) {
		this(authService, null);
	}

	@Autowired
	public AuthController(AuthService authService, ObjectProvider<PlatformAccessService> platformAccessServiceProvider) {
		this.authService = authService;
		this.platformAccessService = platformAccessServiceProvider.getIfAvailable();
	}

	@GetMapping("/session")
	AuthSessionResponse session(Authentication authentication) {
		var principal = (AuthPrincipal) authentication.getPrincipal();
		var isPlatformAdmin = platformAccessService != null && platformAccessService.isPlatformAdmin(principal);
		return AuthSessionResponse.from(principal, isPlatformAdmin);
	}

	@GetMapping("/workspaces")
	List<AuthWorkspaceResponse> workspaces(Authentication authentication) {
		return authService.listWorkspaces((AuthPrincipal) authentication.getPrincipal());
	}

	@PostMapping("/switch-workspace")
	AuthTokenResponse switchWorkspace(
			Authentication authentication,
			@Valid @RequestBody SwitchWorkspaceRequest request) {
		var principal = (AuthPrincipal) authentication.getPrincipal();
		var pair = authService.switchWorkspace(principal, request.organizationId());
		var isPlatformAdmin = platformAccessService != null && platformAccessService.isPlatformAdmin(pair.principal());
		return AuthTokenResponse.from(pair, isPlatformAdmin);
	}

	@PostMapping("/logout")
	ResponseEntity<Void> logout(Authentication authentication) {
		var principal = (AuthPrincipal) authentication.getPrincipal();
		authService.logout(principal.sessionId());
		return ResponseEntity.noContent().build();
	}
}
