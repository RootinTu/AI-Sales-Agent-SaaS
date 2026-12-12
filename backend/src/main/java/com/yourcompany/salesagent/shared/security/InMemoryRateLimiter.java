package com.yourcompany.salesagent.shared.security;

import java.time.Clock;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import org.springframework.stereotype.Component;

/**
 * 单机内存固定窗口限流器，带容量上限与过期自动清理，防止公网登录撞库、卡密爆破与高频刷接口。
 */
@Component
public class InMemoryRateLimiter {

	private static final int CLEANUP_THRESHOLD = 2_000;
	private static final int HARD_KEY_LIMIT = 50_000;

	private final Clock clock;
	private final ConcurrentHashMap<String, Bucket> buckets = new ConcurrentHashMap<>();

	public InMemoryRateLimiter(Clock clock) {
		this.clock = clock;
	}

	public Decision tryConsume(String key, int maxRequests, long windowSeconds) {
		if (maxRequests <= 0 || windowSeconds <= 0) {
			return new Decision(true, Integer.MAX_VALUE, 0L);
		}
		long nowEpochSec = clock.instant().getEpochSecond();
		long currentWindow = nowEpochSec / windowSeconds;
		long retryAfter = Math.max(1L, ((currentWindow + 1) * windowSeconds) - nowEpochSec);

		if (buckets.size() > CLEANUP_THRESHOLD) {
			evictExpired(currentWindow);
		}
		if (buckets.size() >= HARD_KEY_LIMIT && !buckets.containsKey(key)) {
			return new Decision(false, 0, retryAfter);
		}

		var bucket = buckets.compute(key, (k, existing) -> {
			if (existing == null || existing.windowIndex != currentWindow) {
				return new Bucket(currentWindow, new AtomicInteger(1));
			}
			existing.count.incrementAndGet();
			return existing;
		});

		int current = bucket.count.get();
		if (current > maxRequests) {
			return new Decision(false, 0, retryAfter);
		}
		return new Decision(true, Math.max(0, maxRequests - current), 0L);
	}

	private void evictExpired(long currentWindow) {
		buckets.entrySet().removeIf(entry -> entry.getValue().windowIndex < currentWindow);
	}

	private record Bucket(long windowIndex, AtomicInteger count) {
	}

	public record Decision(boolean allowed, int remaining, long retryAfterSeconds) {
	}
}
