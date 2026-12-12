package com.yourcompany.salesagent.shared.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import jakarta.servlet.FilterChain;

class ApiRateLimitFilterTests {

	@Test
	void enforcesLoginRateLimitPerClientIpAndResetsNextWindow() throws Exception {
		var now = new AtomicReference<>(Instant.parse("2026-12-12T06:00:10Z"));
		var mutableClock = new Clock() {
			@Override
			public ZoneOffset getZone() { return ZoneOffset.UTC; }
			@Override
			public Clock withZone(java.time.ZoneId zone) { return this; }
			@Override
			public Instant instant() { return now.get(); }
		};

		var props = new RateLimitProperties();
		props.setEnabled(true);
		props.setLoginPerMinute(2);
		var limiter = new InMemoryRateLimiter(mutableClock);
		var filter = new ApiRateLimitFilter(limiter, props);
		var chain = mock(FilterChain.class);

		for (int i = 0; i < 2; i++) {
			var req = new MockHttpServletRequest("POST", "/api/public/auth/login");
			req.addHeader("X-Forwarded-For", "203.0.113.10");
			var res = new MockHttpServletResponse();
			filter.doFilter(req, res, chain);
			assertThat(res.getStatus()).isEqualTo(200);
		}

		// 第 3 次请求触发 429 限流
		var blockedReq = new MockHttpServletRequest("POST", "/api/public/auth/login");
		blockedReq.addHeader("X-Forwarded-For", "203.0.113.10");
		var blockedRes = new MockHttpServletResponse();
		filter.doFilter(blockedReq, blockedRes, chain);
		assertThat(blockedRes.getStatus()).isEqualTo(429);
		assertThat(blockedRes.getHeader("Retry-After")).isNotBlank();
		assertThat(blockedRes.getContentAsString()).contains("登录尝试过于频繁");

		// 不同 IP 不受影响
		var otherIpReq = new MockHttpServletRequest("POST", "/api/public/auth/login");
		otherIpReq.addHeader("X-Forwarded-For", "198.51.100.7");
		var otherIpRes = new MockHttpServletResponse();
		filter.doFilter(otherIpReq, otherIpRes, chain);
		assertThat(otherIpRes.getStatus()).isEqualTo(200);

		// 进入下一分钟窗口后原 IP 自动恢复
		now.set(Instant.parse("2026-12-12T06:01:05Z"));
		var nextWindowReq = new MockHttpServletRequest("POST", "/api/public/auth/login");
		nextWindowReq.addHeader("X-Forwarded-For", "203.0.113.10");
		var nextWindowRes = new MockHttpServletResponse();
		filter.doFilter(nextWindowReq, nextWindowRes, chain);
		assertThat(nextWindowRes.getStatus()).isEqualTo(200);
		verify(chain, times(4)).doFilter(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
	}
}
