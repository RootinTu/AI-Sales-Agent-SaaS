package com.yourcompany.salesagent.feishu.api;

import java.util.List;
import java.util.UUID;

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

import com.yourcompany.salesagent.auth.security.AuthPrincipal;
import com.yourcompany.salesagent.feishu.application.FeishuService;
import com.yourcompany.salesagent.shared.api.PageResponse;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

@RestController
@Validated
@PreAuthorize("isAuthenticated()")
@RequestMapping("/api/v1/feishu")
public class FeishuController {

	private final FeishuService service;

	public FeishuController(FeishuService service) {
		this.service = service;
	}

	@GetMapping("/account")
	public FeishuAccountResponse account(Authentication auth) {
		return service.getAccount(authorizedActor(auth));
	}

	@PutMapping("/account")
	public FeishuAccountResponse saveAccount(
			Authentication auth,
			@Valid @RequestBody FeishuAccountRequest request) {
		return service.saveAccount(authorizedActor(auth), request);
	}

	@PostMapping("/account/test")
	public FeishuAccountTestResponse testAccount(Authentication auth) {
		return service.testAccount(authorizedActor(auth));
	}

	@GetMapping("/conversations")
	public PageResponse<FeishuConversationResponse> conversations(
			Authentication auth,
			@RequestParam(defaultValue = "PENDING") String filter,
			@RequestParam(required = false) String query,
			@RequestParam(defaultValue = "0") @Min(0) int page,
			@RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
		return PageResponse.from(service.findConversations(authorizedActor(auth), filter, query, page, size));
	}

	@GetMapping("/conversations/{id}/messages")
	public List<FeishuMessageResponse> messages(Authentication auth, @PathVariable UUID id) {
		return service.getMessages(authorizedActor(auth), id);
	}

	@PostMapping("/conversations/{id}/link")
	public FeishuConversationResponse link(
			Authentication auth,
			@PathVariable UUID id,
			@Valid @RequestBody FeishuLinkRequest request) {
		return service.linkCustomer(authorizedActor(auth), id, request);
	}

	@PostMapping("/conversations/{id}/create-lead")
	public FeishuConversationResponse createLead(
			Authentication auth,
			@PathVariable UUID id,
			@Valid @RequestBody FeishuCreateLeadRequest request) {
		return service.createLeadFromConversation(authorizedActor(auth), id, request);
	}

	@PostMapping("/conversations/{id}/analyze")
	public FeishuAnalysisResponse analyze(Authentication auth, @PathVariable UUID id) {
		return service.analyzeConversation(authorizedActor(auth), id);
	}

	@PostMapping("/conversations/{id}/draft-reply")
	public FeishuDraftResponse draftReply(
			Authentication auth,
			@PathVariable UUID id,
			@Valid @RequestBody FeishuDraftRequest request) {
		return service.draftReply(authorizedActor(auth), id, request);
	}

	@PostMapping("/conversations/{id}/send")
	public FeishuMessageResponse send(
			Authentication auth,
			@PathVariable UUID id,
			@Valid @RequestBody FeishuSendRequest request) {
		return service.sendMessage(authorizedActor(auth), id, request);
	}

	private AuthPrincipal authorizedActor(Authentication auth) {
		var principal = (AuthPrincipal) auth.getPrincipal();
		service.requireCustomerServiceAccess(principal);
		return principal;
	}
}
