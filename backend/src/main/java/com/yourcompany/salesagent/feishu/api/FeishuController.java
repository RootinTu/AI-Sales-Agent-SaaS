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
import org.springframework.web.bind.annotation.RequestHeader;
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

	private static final String CLIENT_HEADER = "X-Sales-Agent-Client";

	private final FeishuService service;

	public FeishuController(FeishuService service) {
		this.service = service;
	}

	@GetMapping("/account")
	public FeishuAccountResponse account(
			Authentication auth,
			@RequestHeader(value = CLIENT_HEADER, required = false) String clientHeader) {
		var principal = authorizedActor(auth, clientHeader);
		return service.getAccount(principal);
	}

	@PutMapping("/account")
	public FeishuAccountResponse saveAccount(
			Authentication auth,
			@RequestHeader(value = CLIENT_HEADER, required = false) String clientHeader,
			@Valid @RequestBody FeishuAccountRequest request) {
		var principal = authorizedActor(auth, clientHeader);
		return service.saveAccount(principal, request);
	}

	@PostMapping("/account/test")
	public FeishuAccountTestResponse testAccount(
			Authentication auth,
			@RequestHeader(value = CLIENT_HEADER, required = false) String clientHeader) {
		var principal = authorizedActor(auth, clientHeader);
		return service.testAccount(principal);
	}

	@GetMapping("/conversations")
	public PageResponse<FeishuConversationResponse> conversations(
			Authentication auth,
			@RequestHeader(value = CLIENT_HEADER, required = false) String clientHeader,
			@RequestParam(defaultValue = "PENDING") String filter,
			@RequestParam(required = false) String query,
			@RequestParam(defaultValue = "0") @Min(0) int page,
			@RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
		var principal = authorizedActor(auth, clientHeader);
		return PageResponse.from(service.findConversations(principal, filter, query, page, size));
	}

	@GetMapping("/conversations/{id}/messages")
	public List<FeishuMessageResponse> messages(
			Authentication auth,
			@RequestHeader(value = CLIENT_HEADER, required = false) String clientHeader,
			@PathVariable UUID id) {
		var principal = authorizedActor(auth, clientHeader);
		return service.getMessages(principal, id);
	}

	@PostMapping("/conversations/{id}/link")
	public FeishuConversationResponse link(
			Authentication auth,
			@RequestHeader(value = CLIENT_HEADER, required = false) String clientHeader,
			@PathVariable UUID id,
			@Valid @RequestBody FeishuLinkRequest request) {
		var principal = authorizedActor(auth, clientHeader);
		return service.linkCustomer(principal, id, request);
	}

	@PostMapping("/conversations/{id}/create-lead")
	public FeishuConversationResponse createLead(
			Authentication auth,
			@RequestHeader(value = CLIENT_HEADER, required = false) String clientHeader,
			@PathVariable UUID id,
			@Valid @RequestBody FeishuCreateLeadRequest request) {
		var principal = authorizedActor(auth, clientHeader);
		return service.createLeadFromConversation(principal, id, request);
	}

	@PostMapping("/conversations/{id}/analyze")
	public FeishuAnalysisResponse analyze(
			Authentication auth,
			@RequestHeader(value = CLIENT_HEADER, required = false) String clientHeader,
			@PathVariable UUID id) {
		var principal = authorizedActor(auth, clientHeader);
		return service.analyzeConversation(principal, id);
	}

	@PostMapping("/conversations/{id}/draft-reply")
	public FeishuDraftResponse draftReply(
			Authentication auth,
			@RequestHeader(value = CLIENT_HEADER, required = false) String clientHeader,
			@PathVariable UUID id,
			@Valid @RequestBody FeishuDraftRequest request) {
		var principal = authorizedActor(auth, clientHeader);
		return service.draftReply(principal, id, request);
	}

	@PostMapping("/conversations/{id}/send")
	public FeishuMessageResponse send(
			Authentication auth,
			@RequestHeader(value = CLIENT_HEADER, required = false) String clientHeader,
			@PathVariable UUID id,
			@Valid @RequestBody FeishuSendRequest request) {
		var principal = authorizedActor(auth, clientHeader);
		return service.sendMessage(principal, id, request);
	}

	private AuthPrincipal authorizedActor(Authentication auth, String clientHeader) {
		var principal = (AuthPrincipal) auth.getPrincipal();
		service.requireCustomerServiceAccess(principal, "DESKTOP".equalsIgnoreCase(clientHeader));
		return principal;
	}
}
