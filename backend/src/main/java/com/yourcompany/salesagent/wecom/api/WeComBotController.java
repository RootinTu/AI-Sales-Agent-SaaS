package com.yourcompany.salesagent.wecom.api;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.yourcompany.salesagent.auth.security.AuthPrincipal;
import com.yourcompany.salesagent.wecom.application.WeComBotService;

@Validated
@RestController
@RequestMapping("/api/v1/wecom/bot")
public class WeComBotController {

	private final WeComBotService service;

	public WeComBotController(WeComBotService service) {
		this.service = service;
	}

	@GetMapping
	public WeComBotConfigResponse getConfig(Authentication authentication) {
		return service.getConfig(principal(authentication).organizationId());
	}

	@PutMapping
	@PreAuthorize("hasAnyRole('OWNER', 'ADMIN')")
	public WeComBotConfigResponse saveConfig(
			Authentication authentication,
			@Valid @RequestBody WeComBotConfigRequest request) {
		return service.saveConfig(principal(authentication).organizationId(), request);
	}

	@PostMapping("/reconnect")
	@PreAuthorize("hasAnyRole('OWNER', 'ADMIN')")
	public WeComBotConfigResponse reconnect(Authentication authentication) {
		return service.reconnect(principal(authentication).organizationId());
	}

	@GetMapping("/imports")
	public List<WeComImportLogResponse> recentImports(
			Authentication authentication,
			@RequestParam(defaultValue = "20") @Min(1) @Max(50) int limit) {
		return service.recentImports(principal(authentication).organizationId(), limit);
	}

	private static AuthPrincipal principal(Authentication authentication) {
		return (AuthPrincipal) authentication.getPrincipal();
	}
}
