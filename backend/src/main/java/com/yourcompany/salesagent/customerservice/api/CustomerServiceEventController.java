package com.yourcompany.salesagent.customerservice.api;

import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import com.yourcompany.salesagent.auth.security.AuthPrincipal;
import com.yourcompany.salesagent.customerservice.application.CustomerServiceEventHub;
import com.yourcompany.salesagent.telegram.application.TelegramService;

import jakarta.servlet.http.HttpServletResponse;

/**
 * 智能客服实时消息推送 SSE 订阅接口（同时覆盖 Telegram 与飞书个人通道）。
 */
@RestController
@PreAuthorize("isAuthenticated()")
@RequestMapping("/api/v1/customer-service")
public class CustomerServiceEventController {

	private final CustomerServiceEventHub eventHub;
	private final TelegramService telegramService;

	public CustomerServiceEventController(CustomerServiceEventHub eventHub, TelegramService telegramService) {
		this.eventHub = eventHub;
		this.telegramService = telegramService;
	}

	@GetMapping(value = "/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
	public SseEmitter streamEvents(Authentication auth, HttpServletResponse response) {
		var principal = (AuthPrincipal) auth.getPrincipal();
		telegramService.requireCustomerServiceAccess(principal);
		response.setHeader("Cache-Control", "no-cache");
		response.setHeader("X-Accel-Buffering", "no");
		var userId = principal.userId() != null ? principal.userId() : principal.memberId();
		return eventHub.subscribe(userId);
	}
}
