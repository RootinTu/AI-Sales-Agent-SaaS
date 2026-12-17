package com.yourcompany.salesagent.shared.desktop;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import com.yourcompany.salesagent.shared.desktop.DesktopReleaseProperties.MirrorNode;

import tools.jackson.databind.ObjectMapper;

class DesktopReleaseServiceTests {

	private static final String SAMPLE_MANIFEST = """
			{
			  "version": "2.1.0",
			  "notes": "AI Sales Agent 2.1.0。\\n\\n- 支持桌面端原生 Word 引擎。\\n- 支持本机三层风控。",
			  "pub_date": "2026-12-17T01:57:42.02Z",
			  "platforms": {
			    "windows-x86_64": {
			      "signature": "sig-placeholder",
			      "url": "https://github.com/RootinTu/AI-Sales-Agent-SaaS/releases/download/desktop-v2.1.0/AI.Sales.Agent_2.1.0_x64-setup.exe"
			    }
			  }
			}
			""";

	private final ObjectMapper objectMapper = new ObjectMapper();

	private DesktopReleaseProperties defaultProps() {
		var props = new DesktopReleaseProperties();
		props.setCacheTtl(Duration.ofMinutes(10));
		props.setFailureBackoff(Duration.ofSeconds(60));
		return props;
	}

	@Test
	void parsesLiveManifestAndCachesWithinTtl() {
		var currentTime = new AtomicReference<>(Instant.parse("2026-12-17T02:00:00Z"));
		Clock clock = new MutableClock(currentTime);
		var calls = new AtomicInteger(0);
		var service = new DesktopReleaseService(defaultProps(), objectMapper, url -> {
			calls.incrementAndGet();
			return SAMPLE_MANIFEST;
		}, clock);

		var first = service.getLatestRelease();
		assertThat(first.version()).isEqualTo("2.1.0");
		assertThat(first.tag()).isEqualTo("desktop-v2.1.0");
		assertThat(first.installerName()).isEqualTo("AI.Sales.Agent_2.1.0_x64-setup.exe");
		assertThat(first.source()).isEqualTo("live");
		assertThat(first.channels()).hasSize(5);
		assertThat(first.channels().get(0).recommended()).isTrue();
		assertThat(first.channels().get(0).mirrored()).isTrue();
		assertThat(first.channels().get(0).url()).startsWith("https://gh-proxy.com/https://github.com/");
		assertThat(first.channels().get(4).id()).isEqualTo("github-direct");
		assertThat(first.channels().get(4).mirrored()).isFalse();

		currentTime.set(Instant.parse("2026-12-17T02:05:00Z"));
		var second = service.getLatestRelease();
		assertThat(second.source()).isEqualTo("cache");
		assertThat(calls.get()).isEqualTo(1);
	}

	@Test
	void failsOverToMirrorWhenDirectManifestRequestFails() {
		Clock clock = Clock.fixed(Instant.parse("2026-12-17T02:00:00Z"), ZoneOffset.UTC);
		var props = defaultProps();
		props.setMirrors(List.of(new MirrorNode("gh-proxy", "国内加速节点 1", "https://gh-proxy.com/")));

		var service = new DesktopReleaseService(props, objectMapper, url -> {
			if (url.startsWith("https://github.com/")) {
				throw new IOException("direct timeout");
			}
			return SAMPLE_MANIFEST;
		}, clock);

		var res = service.getLatestRelease();
		assertThat(res.source()).isEqualTo("live");
		assertThat(res.version()).isEqualTo("2.1.0");
		assertThat(res.channels()).hasSize(2);
	}

	@Test
	void returnsStaleCacheAndRespectsBackoffWhenRefreshFailsAfterLiveSuccess() {
		var currentTime = new AtomicReference<>(Instant.parse("2026-12-17T02:00:00Z"));
		Clock clock = new MutableClock(currentTime);
		var calls = new AtomicInteger(0);
		var shouldFail = new AtomicReference<>(false);
		var service = new DesktopReleaseService(defaultProps(), objectMapper, url -> {
			calls.incrementAndGet();
			if (Boolean.TRUE.equals(shouldFail.get())) {
				throw new IOException("upstream down");
			}
			return SAMPLE_MANIFEST;
		}, clock);

		assertThat(service.getLatestRelease().source()).isEqualTo("live");
		int callsAfterInitial = calls.get();

		shouldFail.set(true);
		currentTime.set(Instant.parse("2026-12-17T02:15:00Z"));
		var stale = service.getLatestRelease();
		assertThat(stale.source()).isEqualTo("stale-cache");
		assertThat(stale.version()).isEqualTo("2.1.0");
		int callsAfterFailure = calls.get();
		assertThat(callsAfterFailure).isGreaterThan(callsAfterInitial);

		// 退避窗口内不重复探测上游
		currentTime.set(Instant.parse("2026-12-17T02:15:30Z"));
		var backoffHit = service.getLatestRelease();
		assertThat(backoffHit.source()).isEqualTo("stale-cache");
		assertThat(calls.get()).isEqualTo(callsAfterFailure);
	}

	@Test
	void returnsStaticFallbackWhenDisabledOrColdStartFails() {
		Clock clock = Clock.fixed(Instant.parse("2026-12-17T02:00:00Z"), ZoneOffset.UTC);

		var disabledProps = defaultProps();
		disabledProps.setEnabled(false);
		disabledProps.setFallbackVersion("2.1.0");
		var disabledService = new DesktopReleaseService(disabledProps, objectMapper, url -> {
			throw new AssertionError("禁用时不应请求网络");
		}, clock);
		var disabledRes = disabledService.getLatestRelease();
		assertThat(disabledRes.source()).isEqualTo("fallback");
		assertThat(disabledRes.version()).isEqualTo("2.1.0");
		assertThat(disabledRes.channels()).hasSize(5);

		var coldFailService = new DesktopReleaseService(defaultProps(), objectMapper, url -> {
			throw new IOException("network unavailable");
		}, clock);
		var fallbackRes = coldFailService.getLatestRelease();
		assertThat(fallbackRes.source()).isEqualTo("fallback");
		assertThat(fallbackRes.githubDownloadUrl()).endsWith("AI.Sales.Agent_2.1.0_x64-setup.exe");
	}

	private static final class MutableClock extends Clock {
		private final AtomicReference<Instant> current;

		MutableClock(AtomicReference<Instant> current) {
			this.current = current;
		}

		@Override
		public java.time.ZoneId getZone() {
			return ZoneOffset.UTC;
		}

		@Override
		public Clock withZone(java.time.ZoneId zone) {
			return this;
		}

		@Override
		public Instant instant() {
			return current.get();
		}
	}
}
