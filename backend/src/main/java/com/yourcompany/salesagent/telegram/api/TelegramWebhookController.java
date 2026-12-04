package com.yourcompany.salesagent.telegram.api;

import java.util.Map;
import java.util.UUID;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.yourcompany.salesagent.telegram.application.TelegramUpdateService;

import tools.jackson.databind.JsonNode;

/**
 * Telegram Bot Webhook 公开接收端点（位于 /api/public/**，通过 Secret Token 校验身份）。
 */
@RestController
@RequestMapping("/api/public/telegram/webhook")
public class TelegramWebhookController {

	private final TelegramUpdateService updateService;

	public TelegramWebhookController(TelegramUpdateService updateService) {
		this.updateService = updateService;
	}

	@PostMapping("/{organizationId}")
	public ResponseEntity<Map<String, Object>> receive(
			@PathVariable UUID organizationId,
			@RequestHeader(name = "X-Telegram-Bot-Api-Secret-Token", required = false) String secretToken,
			@RequestBody JsonNode update) {
		updateService.handleWebhook(organizationId, secretToken, update);
		return ResponseEntity.ok(Map.of("ok", true));
	}
}
