package com.yourcompany.salesagent.telegram.application;

import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.yourcompany.salesagent.telegram.config.TelegramProperties;
import com.yourcompany.salesagent.telegram.infrastructure.TelegramMapper;

/**
 * 定时后台轮询开启了 getUpdates 模式的组织账号。
 */
@Component
public class TelegramPollingScheduler {

	private final TelegramProperties properties;
	private final TelegramMapper mapper;
	private final TelegramUpdateService updateService;
	private final ConcurrentHashMap<UUID, AtomicBoolean> runningLocks = new ConcurrentHashMap<>();

	public TelegramPollingScheduler(
			TelegramProperties properties,
			TelegramMapper mapper,
			TelegramUpdateService updateService) {
		this.properties = properties;
		this.mapper = mapper;
		this.updateService = updateService;
	}

	@Scheduled(fixedDelayString = "${app.telegram.polling-interval-ms:15000}", initialDelay = 20000)
	public void pollEnabledAccounts() {
		if (!properties.pollingEnabled()) {
			return;
		}
		var accounts = mapper.selectPollingAccounts();
		for (var account : accounts) {
			var lockKey = account.getUserId() != null ? account.getUserId() : account.getMemberId();
			var lock = runningLocks.computeIfAbsent(lockKey, ignored -> new AtomicBoolean(false));
			if (!lock.compareAndSet(false, true)) {
				continue;
			}
			try {
				updateService.pollOrganization(account);
			}
			finally {
				lock.set(false);
			}
		}
	}
}
