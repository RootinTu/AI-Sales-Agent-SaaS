package com.yourcompany.salesagent.telegram.api;

import java.util.List;
import java.util.UUID;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.yourcompany.salesagent.auth.security.AuthPrincipal;
import com.yourcompany.salesagent.shared.api.PageResponse;
import com.yourcompany.salesagent.telegram.application.TelegramService;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

@RestController
@Validated
@PreAuthorize("isAuthenticated()")
@RequestMapping("/api/v1/telegram")
public class TelegramController {

	private final TelegramService service;

	public TelegramController(TelegramService service) {
		this.service = service;
	}

	@GetMapping("/account")
	public TelegramAccountResponse account(Authentication auth) {
		return service.getAccount(actor(auth));
	}

	@PutMapping("/account")
	public TelegramAccountResponse saveAccount(
			Authentication auth, @Valid @RequestBody TelegramAccountRequest request) {
		return service.saveAccount(actor(auth), request);
	}

	@PostMapping("/account/test")
	public TelegramAccountTestResponse testAccount(Authentication auth) {
		return service.testAccount(actor(auth));
	}

	@PostMapping("/account/webhook")
	public TelegramAccountResponse bindWebhook(
			Authentication auth, @Valid @RequestBody TelegramWebhookSetupRequest request) {
		return service.bindWebhook(actor(auth), request.webhookUrl());
	}

	@DeleteMapping("/account/webhook")
	public TelegramAccountResponse unbindWebhook(Authentication auth) {
		return service.unbindWebhook(actor(auth));
	}

	@PostMapping("/sync")
	public TelegramSyncResponse sync(Authentication auth) {
		return service.syncUpdates(actor(auth));
	}

	@GetMapping("/conversations")
	public PageResponse<TelegramConversationResponse> conversations(
			Authentication auth,
			@RequestParam(defaultValue = "PENDING") String filter,
			@RequestParam(required = false) String query,
			@RequestParam(defaultValue = "0") @Min(0) int page,
			@RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
		return PageResponse.from(service.findConversations(actor(auth), filter, query, page, size));
	}

	@GetMapping("/conversations/{id}/messages")
	public List<TelegramMessageResponse> messages(Authentication auth, @PathVariable UUID id) {
		return service.getMessages(actor(auth), id);
	}

	@PostMapping("/conversations/{id}/link")
	public TelegramConversationResponse link(
			Authentication auth, @PathVariable UUID id, @Valid @RequestBody TelegramLinkRequest request) {
		return service.linkCustomer(actor(auth), id, request);
	}

	@PostMapping("/conversations/{id}/create-lead")
	public TelegramConversationResponse createLead(
			Authentication auth, @PathVariable UUID id, @Valid @RequestBody TelegramCreateLeadRequest request) {
		return service.createLeadFromConversation(actor(auth), id, request);
	}

	@PostMapping("/conversations/{id}/analyze")
	public TelegramAnalysisResponse analyze(Authentication auth, @PathVariable UUID id) {
		return service.analyzeConversation(actor(auth), id);
	}

	@PostMapping("/conversations/{id}/draft-reply")
	public TelegramDraftResponse draftReply(
			Authentication auth, @PathVariable UUID id, @Valid @RequestBody TelegramDraftRequest request) {
		return service.draftReply(actor(auth), id, request);
	}

	@PostMapping("/conversations/{id}/send")
	public TelegramMessageResponse send(
			Authentication auth, @PathVariable UUID id, @Valid @RequestBody TelegramSendRequest request) {
		return service.sendMessage(actor(auth), id, request);
	}

	private static AuthPrincipal actor(Authentication auth) {
		return (AuthPrincipal) auth.getPrincipal();
	}
}
