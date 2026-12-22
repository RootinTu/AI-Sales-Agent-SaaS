package com.yourcompany.salesagent.assistant.application;

import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.yourcompany.salesagent.assistant.infrastructure.AgentDesktopRunRow;

/**
 * LOCAL 模式专用的内存暂存桌面任务断点仓库。
 * 确保 LOCAL 模式下用户消息、历史对话和工具执行数据绝不落盘到 PostgreSQL 的 agent_desktop_run 表；
 * 仅在单次交互进行中暂存于内存，任务完成、中止或过期后立即清除，并受容量上限保护防止内存无限增长。
 */
@Component
public class LocalDesktopRunStore {

	public static final int DEFAULT_MAX_ENTRIES = 1000;

	private final ConcurrentHashMap<UUID, AgentDesktopRunRow> runs = new ConcurrentHashMap<>();
	private final int maxEntries;

	public LocalDesktopRunStore() {
		this(DEFAULT_MAX_ENTRIES);
	}

	@Autowired
	public LocalDesktopRunStore(
			@Value("${app.assistant.local-desktop-run-max-entries:1000}") int maxEntries) {
		this.maxEntries = Math.max(1, maxEntries);
	}

	public synchronized void putWaiting(AgentDesktopRunRow row, Instant now, Instant runningStaleBefore) {
		purgeExpired(now, runningStaleBefore);
		while (runs.size() >= maxEntries && !runs.containsKey(row.id())) {
			UUID evictId = selectEvictionCandidate();
			if (evictId == null) {
				break;
			}
			runs.remove(evictId);
		}
		runs.put(row.id(), row);
	}

	public int maxEntries() {
		return maxEntries;
	}

	private UUID selectEvictionCandidate() {
		return runs.values().stream()
				.min(Comparator
						.comparingInt((AgentDesktopRunRow r) -> "WAITING_CLIENT".equals(r.status()) ? 0 : 1)
						.thenComparing(r -> r.updatedAt() == null ? Instant.EPOCH : r.updatedAt()))
				.map(AgentDesktopRunRow::id)
				.orElse(null);
	}

	public boolean contains(UUID runId) {
		return runs.containsKey(runId);
	}

	public AgentDesktopRunRow findOwned(UUID organizationId, UUID memberId, UUID runId) {
		var row = runs.get(runId);
		if (row == null
				|| !Objects.equals(row.organizationId(), organizationId)
				|| !Objects.equals(row.memberId(), memberId)) {
			return null;
		}
		return row;
	}

	public boolean claim(
			UUID organizationId,
			UUID memberId,
			UUID runId,
			UUID callId,
			Instant now,
			Instant leaseExpiresAt) {
		var claimed = new AtomicBoolean(false);
		runs.computeIfPresent(runId, (id, existing) -> {
			if (!Objects.equals(existing.organizationId(), organizationId)
					|| !Objects.equals(existing.memberId(), memberId)
					|| !"WAITING_CLIENT".equals(existing.status())
					|| !Objects.equals(existing.pendingCallId(), callId)
					|| existing.expiresAt() == null
					|| !existing.expiresAt().isAfter(now)) {
				return existing;
			}
			claimed.set(true);
			return new AgentDesktopRunRow(
					existing.id(),
					existing.organizationId(),
					existing.memberId(),
					existing.userId(),
					existing.conversationId(),
					existing.storageMode(),
					existing.requestedModel(),
					existing.userMessage(),
					existing.snapshot(),
					existing.pendingCallId(),
					existing.pendingToolName(),
					"RUNNING",
					existing.createdAt(),
					now,
					leaseExpiresAt);
		});
		return claimed.get();
	}

	public void pause(
			UUID organizationId,
			UUID runId,
			Map<String, Object> snapshot,
			UUID pendingCallId,
			String pendingToolName,
			Instant updatedAt,
			Instant expiresAt) {
		runs.computeIfPresent(runId, (id, existing) -> {
			if (!Objects.equals(existing.organizationId(), organizationId)) {
				return existing;
			}
			return new AgentDesktopRunRow(
					existing.id(),
					existing.organizationId(),
					existing.memberId(),
					existing.userId(),
					existing.conversationId(),
					existing.storageMode(),
					existing.requestedModel(),
					existing.userMessage(),
					snapshot == null ? Map.of() : new LinkedHashMap<>(snapshot),
					pendingCallId,
					pendingToolName,
					"WAITING_CLIENT",
					existing.createdAt(),
					updatedAt,
					expiresAt);
		});
	}

	public void remove(UUID organizationId, UUID runId) {
		runs.computeIfPresent(runId, (id, existing) ->
				Objects.equals(existing.organizationId(), organizationId) ? null : existing);
	}

	public int purgeExpired(Instant now, Instant runningStaleBefore) {
		var removed = new AtomicInteger();
		runs.entrySet().removeIf(entry -> {
			var row = entry.getValue();
			boolean expired = isExpired(row, now, runningStaleBefore);
			if (expired) {
				removed.incrementAndGet();
			}
			return expired;
		});
		return removed.get();
	}

	public int size() {
		return runs.size();
	}

	private static boolean isExpired(AgentDesktopRunRow row, Instant now, Instant runningStaleBefore) {
		if ("RUNNING".equals(row.status())) {
			boolean leaseExpired = row.expiresAt() == null || !row.expiresAt().isAfter(now);
			boolean staleUpdated = row.updatedAt() != null && !row.updatedAt().isAfter(runningStaleBefore);
			return leaseExpired || staleUpdated;
		}
		return row.expiresAt() == null || !row.expiresAt().isAfter(now);
	}
}
