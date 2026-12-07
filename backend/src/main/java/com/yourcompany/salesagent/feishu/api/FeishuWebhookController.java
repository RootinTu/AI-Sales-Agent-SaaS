package com.yourcompany.salesagent.feishu.api;

import java.util.Map;
import java.util.UUID;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.yourcompany.salesagent.feishu.application.FeishuEventService;

/**
 * 飞书 / Lark 开放平台事件订阅公开回调端点（/api/public/**）。
 */
@RestController
@RequestMapping("/api/public/feishu/webhook")
public class FeishuWebhookController {

	private final FeishuEventService eventService;

	public FeishuWebhookController(FeishuEventService eventService) {
		this.eventService = eventService;
	}

	@PostMapping("/{organizationId}")
	public ResponseEntity<Map<String, Object>> receive(
			@PathVariable UUID organizationId,
			@RequestHeader(name = "X-Lark-Request-Timestamp", required = false) String timestamp,
			@RequestHeader(name = "X-Lark-Request-Nonce", required = false) String nonce,
			@RequestHeader(name = "X-Lark-Signature", required = false) String signature,
			@RequestBody String rawBody) {
		return ResponseEntity.ok(eventService.handleCallback(organizationId, timestamp, nonce, signature, rawBody));
	}
}
