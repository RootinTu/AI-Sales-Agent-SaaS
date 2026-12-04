package com.yourcompany.salesagent.wecom.application;

import java.net.URI;
import java.time.Clock;
import java.util.List;
import java.util.UUID;

import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import com.yourcompany.salesagent.shared.security.SecretCipher;
import com.yourcompany.salesagent.wecom.api.WeComBotConfigRequest;
import com.yourcompany.salesagent.wecom.api.WeComBotConfigResponse;
import com.yourcompany.salesagent.wecom.api.WeComImportLogResponse;
import com.yourcompany.salesagent.wecom.config.WeComProperties;
import com.yourcompany.salesagent.wecom.infrastructure.WeComBotConfigRow;
import com.yourcompany.salesagent.wecom.infrastructure.WeComBotConnectionManager;
import com.yourcompany.salesagent.wecom.infrastructure.WeComBotMapper;

@Service
public class WeComBotService {

	private final WeComBotMapper mapper;
	private final SecretCipher secretCipher;
	private final WeComBotConnectionManager connectionManager;
	private final WeComProperties properties;
	private final Clock clock;

	public WeComBotService(
			WeComBotMapper mapper,
			SecretCipher secretCipher,
			WeComBotConnectionManager connectionManager,
			WeComProperties properties,
			Clock clock) {
		this.mapper = mapper;
		this.secretCipher = secretCipher;
		this.connectionManager = connectionManager;
		this.properties = properties;
		this.clock = clock;
	}

	@Transactional(readOnly = true)
	public WeComBotConfigResponse getConfig(UUID organizationId) {
		var row = mapper.selectConfig(organizationId);
		var logs = mapper.selectRecentImportLogs(organizationId, 15).stream()
				.map(WeComImportLogResponse::from)
				.toList();
		if (row == null) {
			return new WeComBotConfigResponse(
					"",
					false,
					properties.resolvedDefaultWsUrl(),
					false,
					true,
					true,
					"OTHER",
					"TEAM",
					"DISABLED",
					null,
					null,
					null,
					0L,
					logs);
		}
		return toResponse(row, logs);
	}

	public WeComBotConfigResponse saveConfig(UUID organizationId, WeComBotConfigRequest request) {
		var saved = persistConfig(organizationId, request);
		connectionManager.sync(saved);
		var logs = mapper.selectRecentImportLogs(organizationId, 15).stream()
				.map(WeComImportLogResponse::from)
				.toList();
		return toResponse(saved, logs);
	}

	public WeComBotConfigResponse reconnect(UUID organizationId) {
		var row = mapper.selectConfig(organizationId);
		if (row == null) {
			throw new WeComBotException("请先保存企业微信智能机器人配置");
		}
		if (!row.isEnabled()) {
			throw new WeComBotException("机器人长连接未开启，请先启用后再连接");
		}
		connectionManager.sync(row);
		var logs = mapper.selectRecentImportLogs(organizationId, 15).stream()
				.map(WeComImportLogResponse::from)
				.toList();
		return toResponse(row, logs);
	}

	@Transactional(readOnly = true)
	public List<WeComImportLogResponse> recentImports(UUID organizationId, int limit) {
		return mapper.selectRecentImportLogs(organizationId, Math.min(Math.max(limit, 1), 50)).stream()
				.map(WeComImportLogResponse::from)
				.toList();
	}

	@Transactional
	protected WeComBotConfigRow persistConfig(UUID organizationId, WeComBotConfigRequest request) {
		var botId = request.botId().strip();
		var wsUrl = validateWsUrl(request.wsUrl());
		if (mapper.countOtherOrganizationBotId(organizationId, botId) > 0) {
			throw new WeComBotException("该 Bot ID 已被其他工作区使用，一个企微机器人只能绑定一个工作区");
		}
		var existing = mapper.selectConfig(organizationId);
		var secretPlain = StringUtils.hasText(request.secret()) ? request.secret().strip() : null;
		String encryptedSecret;
		if (secretPlain != null) {
			encryptedSecret = secretCipher.encrypt(organizationId, secretPlain);
		}
		else if (existing != null && existing.getBotId().equals(botId) && StringUtils.hasText(existing.getEncryptedSecret())) {
			encryptedSecret = existing.getEncryptedSecret();
		}
		else {
			throw new WeComBotException(existing == null ? "首次保存必须输入企微智能机器人 Secret" : "更换 Bot ID 时必须重新输入对应的 Secret");
		}

		var now = clock.instant();
		var row = new WeComBotConfigRow();
		row.setOrganizationId(organizationId);
		row.setBotId(botId);
		row.setEncryptedSecret(encryptedSecret);
		row.setWsUrl(wsUrl);
		row.setEnabled(Boolean.TRUE.equals(request.enabled()));
		row.setAutoImportLeads(request.autoImportLeads() == null || request.autoImportLeads());
		row.setAutoImportKnowledge(request.autoImportKnowledge() == null || request.autoImportKnowledge());
		row.setDefaultKnowledgeCategory(StringUtils.hasText(request.defaultKnowledgeCategory()) ? request.defaultKnowledgeCategory() : "OTHER");
		row.setDefaultKnowledgeVisibility(StringUtils.hasText(request.defaultKnowledgeVisibility()) ? request.defaultKnowledgeVisibility() : "TEAM");
		row.setLastError(null);
		row.setUpdatedAt(now);

		if (existing == null) {
			row.setCreatedAt(now);
			row.setVersion(0L);
			mapper.insertConfig(row);
		}
		else {
			long expectedVersion = request.version() != null ? request.version() : existing.getVersion();
			row.setVersion(expectedVersion);
			if (mapper.updateConfig(row) != 1) {
				throw new OptimisticLockingFailureException("企微机器人配置已被其他管理员更新，请刷新后重试");
			}
		}
		return mapper.selectConfig(organizationId);
	}

	private String validateWsUrl(String rawUrl) {
		var candidate = StringUtils.hasText(rawUrl) ? rawUrl.strip() : properties.resolvedDefaultWsUrl();
		final URI uri;
		try {
			uri = URI.create(candidate);
		}
		catch (IllegalArgumentException exception) {
			throw new WeComBotException("长连接地址格式无效");
		}
		if (!"wss".equalsIgnoreCase(uri.getScheme()) || !StringUtils.hasText(uri.getHost())) {
			throw new WeComBotException("长连接地址必须使用安全的 wss:// 协议");
		}
		return candidate;
	}

	private WeComBotConfigResponse toResponse(WeComBotConfigRow row, List<WeComImportLogResponse> logs) {
		return new WeComBotConfigResponse(
				row.getBotId(),
				StringUtils.hasText(row.getEncryptedSecret()),
				row.getWsUrl(),
				row.isEnabled(),
				row.isAutoImportLeads(),
				row.isAutoImportKnowledge(),
				row.getDefaultKnowledgeCategory(),
				row.getDefaultKnowledgeVisibility(),
				connectionManager.connectionStatus(row.getOrganizationId(), row.isEnabled()),
				row.getLastConnectedAt(),
				row.getLastMessageAt(),
				row.getLastError(),
				row.getVersion(),
				logs);
	}
}
