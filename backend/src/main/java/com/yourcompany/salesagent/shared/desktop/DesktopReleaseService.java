package com.yourcompany.salesagent.shared.desktop;

import java.io.IOException;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import com.yourcompany.salesagent.shared.desktop.DesktopReleaseProperties.MirrorNode;
import com.yourcompany.salesagent.shared.desktop.DesktopReleaseResponse.DownloadChannel;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 从 GitHub Release 拉取并缓存桌面客户端 {@code latest.json} 清单，提供多通道下载地址与降级兜底。
 */
@Service
public class DesktopReleaseService {

	private static final Logger log = LoggerFactory.getLogger(DesktopReleaseService.class);
	private static final Pattern RELEASE_TAG_PATTERN = Pattern.compile("/releases/download/([^/]+)/");
	private static final String DEFAULT_NOTES = """
			AI Sales Agent 2.1.0。

			- 桌面端接入 open-computer-use@1.1.6（MIT）独立 Windows Sidecar 引擎，并在 Rust 侧实现原生 Word（.docx）读写与模板填充引擎。
			- 后端新增断点快照与无状态 Pause & Resume 接力协议，支持 13 项 desktop.* 工具与最大 20 步规划。
			- 新增本机三层风控：默认关闭总开关、应用白名单、高危黑名单、授权目录沙箱与置顶悬浮急停条。
			""".strip();

	private final DesktopReleaseProperties properties;
	private final ObjectMapper objectMapper;
	private final ManifestFetcher fetcher;
	private final Clock clock;
	private final Object refreshLock = new Object();
	private final AtomicInteger preferredManifestSourceIndex = new AtomicInteger(0);

	private volatile CacheSnapshot cache;
	private volatile DesktopReleaseResponse lastLiveResponse;

	@Autowired
	public DesktopReleaseService(DesktopReleaseProperties properties, ObjectMapper objectMapper) {
		this(properties, objectMapper, defaultFetcher(properties.getRequestTimeout()), Clock.systemUTC());
	}

	DesktopReleaseService(
			DesktopReleaseProperties properties,
			ObjectMapper objectMapper,
			ManifestFetcher fetcher,
			Clock clock) {
		this.properties = properties;
		this.objectMapper = objectMapper;
		this.fetcher = fetcher;
		this.clock = clock;
	}

	/**
	 * 获取桌面端最新发布信息；命中有效缓存时直接返回，上游异常时优先降级到历史缓存或静态兜底版本。
	 */
	public DesktopReleaseResponse getLatestRelease() {
		var now = clock.instant();
		if (!properties.isEnabled()) {
			return buildFallback(now);
		}
		var snapshot = cache;
		if (snapshot != null && now.isBefore(snapshot.expiresAt())) {
			return fromCacheSnapshot(snapshot);
		}

		synchronized (refreshLock) {
			now = clock.instant();
			snapshot = cache;
			if (snapshot != null && now.isBefore(snapshot.expiresAt())) {
				return fromCacheSnapshot(snapshot);
			}

			var live = fetchFromCandidates(now);
			if (live != null) {
				lastLiveResponse = live;
				cache = new CacheSnapshot(live, now.plus(resolvePositiveDuration(properties.getCacheTtl(), Duration.ofMinutes(10))), true);
				return live;
			}

			var previous = lastLiveResponse;
			var backoffExpiresAt = now.plus(resolvePositiveDuration(properties.getFailureBackoff(), Duration.ofSeconds(60)));
			if (previous != null) {
				var stale = withSourceAndCheckedAt(previous, "stale-cache", now);
				cache = new CacheSnapshot(stale, backoffExpiresAt, false);
				return stale;
			}

			var fallback = buildFallback(now);
			cache = new CacheSnapshot(fallback, backoffExpiresAt, false);
			return fallback;
		}
	}

	private DesktopReleaseResponse fromCacheSnapshot(CacheSnapshot snapshot) {
		if (snapshot.live()) {
			return withSourceAndCheckedAt(snapshot.response(), "cache", snapshot.response().checkedAt());
		}
		return snapshot.response();
	}

	private DesktopReleaseResponse fetchFromCandidates(Instant now) {
		var candidates = buildManifestCandidates();
		if (candidates.isEmpty()) {
			return null;
		}
		int total = candidates.size();
		int startIdx = Math.floorMod(preferredManifestSourceIndex.get(), total);
		for (int offset = 0; offset < total; offset++) {
			int idx = (startIdx + offset) % total;
			String candidateUrl = candidates.get(idx);
			try {
				String body = fetcher.fetch(candidateUrl);
				DesktopReleaseResponse parsed = parseManifest(body, now);
				preferredManifestSourceIndex.set(idx);
				return parsed;
			}
			catch (Exception ex) {
				log.debug("拉取桌面端发布清单失败 ({}): {}", candidateUrl, ex.getMessage());
			}
		}
		return null;
	}

	private List<String> buildManifestCandidates() {
		var manifestUrl = trimOrEmpty(properties.getManifestUrl());
		if (!StringUtils.hasText(manifestUrl)) {
			return List.of();
		}
		var ordered = new LinkedHashSet<String>();
		ordered.add(manifestUrl);
		if (properties.getMirrors() != null) {
			for (MirrorNode mirror : properties.getMirrors()) {
				String prefix = normalizeMirrorPrefix(mirror == null ? null : mirror.getPrefix());
				if (StringUtils.hasText(prefix)) {
					ordered.add(prefix + manifestUrl);
				}
			}
		}
		return new ArrayList<>(ordered);
	}

	private DesktopReleaseResponse parseManifest(String rawJson, Instant checkedAt) throws IOException {
		if (!StringUtils.hasText(rawJson)) {
			throw new IOException("发布清单为空");
		}
		JsonNode root;
		try {
			root = objectMapper.readTree(rawJson);
		}
		catch (RuntimeException ex) {
			throw new IOException("发布清单 JSON 解析失败", ex);
		}
		if (root == null || !root.isObject()) {
			throw new IOException("发布清单根节点格式非法");
		}
		String version = trimOrEmpty(root.path("version").asString(null));
		if (!StringUtils.hasText(version)) {
			throw new IOException("发布清单缺少 version 字段");
		}
		String publishedAt = trimOrNull(root.path("pub_date").asString(null));
		String notes = trimOrNull(root.path("notes").asString(null));
		String githubDownloadUrl = extractPlatformDownloadUrl(root.path("platforms"));
		if (!isValidHttpsUrl(githubDownloadUrl)) {
			throw new IOException("发布清单缺少有效的安装包下载地址");
		}

		String tag = extractTag(githubDownloadUrl, version);
		String installerName = extractInstallerName(githubDownloadUrl, version);
		String releasePageUrl = buildReleasePageUrl(tag);
		List<DownloadChannel> channels = buildDownloadChannels(githubDownloadUrl);

		return new DesktopReleaseResponse(
				version,
				tag,
				publishedAt,
				StringUtils.hasText(notes) ? notes : DEFAULT_NOTES,
				installerName,
				githubDownloadUrl,
				releasePageUrl,
				trimOrEmpty(properties.getManifestUrl()),
				channels,
				"live",
				checkedAt);
	}

	private String extractPlatformDownloadUrl(JsonNode platformsNode) {
		if (platformsNode == null || !platformsNode.isObject()) {
			return null;
		}
		for (String key : List.of("windows-x86_64", "windows-x86_64-nsis")) {
			String url = trimOrNull(platformsNode.path(key).path("url").asString(null));
			if (isValidHttpsUrl(url)) {
				return url;
			}
		}
		for (var entry : platformsNode.properties()) {
			String url = trimOrNull(entry.getValue().path("url").asString(null));
			if (isValidHttpsUrl(url)) {
				return url;
			}
		}
		return null;
	}

	private DesktopReleaseResponse buildFallback(Instant checkedAt) {
		String version = StringUtils.hasText(properties.getFallbackVersion())
				? properties.getFallbackVersion().trim()
				: "2.1.0";
		String tag = "desktop-v" + version;
		String installerName = "AI.Sales.Agent_" + version + "_x64-setup.exe";
		String repo = StringUtils.hasText(properties.getRepository())
				? properties.getRepository().trim()
				: "RootinTu/AI-Sales-Agent-SaaS";
		String githubDownloadUrl = "https://github.com/" + repo + "/releases/download/" + tag + "/" + installerName;
		return new DesktopReleaseResponse(
				version,
				tag,
				null,
				DEFAULT_NOTES,
				installerName,
				githubDownloadUrl,
				buildReleasePageUrl(tag),
				trimOrEmpty(properties.getManifestUrl()),
				buildDownloadChannels(githubDownloadUrl),
				"fallback",
				checkedAt);
	}

	private List<DownloadChannel> buildDownloadChannels(String githubDownloadUrl) {
		var channels = new ArrayList<DownloadChannel>();
		if (properties.getMirrors() != null) {
			int index = 0;
			for (MirrorNode mirror : properties.getMirrors()) {
				if (mirror == null) {
					continue;
				}
				String prefix = normalizeMirrorPrefix(mirror.getPrefix());
				if (!StringUtils.hasText(prefix)) {
					continue;
				}
				String id = StringUtils.hasText(mirror.getId()) ? mirror.getId().trim() : "mirror-" + (index + 1);
				String label = StringUtils.hasText(mirror.getLabel()) ? mirror.getLabel().trim() : "加速节点 " + (index + 1);
				channels.add(new DownloadChannel(id, label, prefix + githubDownloadUrl, channels.isEmpty(), true));
				index++;
			}
		}
		channels.add(new DownloadChannel(
				"github-direct",
				"GitHub 官方直连",
				githubDownloadUrl,
				channels.isEmpty(),
				false));
		return List.copyOf(channels);
	}

	private String buildReleasePageUrl(String tag) {
		String repo = StringUtils.hasText(properties.getRepository())
				? properties.getRepository().trim()
				: "RootinTu/AI-Sales-Agent-SaaS";
		return "https://github.com/" + repo + "/releases/tag/" + tag;
	}

	private static String extractTag(String githubDownloadUrl, String version) {
		var matcher = RELEASE_TAG_PATTERN.matcher(githubDownloadUrl);
		if (matcher.find()) {
			return URLDecoder.decode(matcher.group(1), StandardCharsets.UTF_8);
		}
		return "desktop-v" + version;
	}

	private static String extractInstallerName(String githubDownloadUrl, String version) {
		int slash = githubDownloadUrl.lastIndexOf('/');
		if (slash >= 0 && slash + 1 < githubDownloadUrl.length()) {
			String rawName = githubDownloadUrl.substring(slash + 1);
			int queryIdx = rawName.indexOf('?');
			if (queryIdx >= 0) {
				rawName = rawName.substring(0, queryIdx);
			}
			String decoded = URLDecoder.decode(rawName, StandardCharsets.UTF_8);
			if (StringUtils.hasText(decoded)) {
				return decoded;
			}
		}
		return "AI.Sales.Agent_" + version + "_x64-setup.exe";
	}

	private static DesktopReleaseResponse withSourceAndCheckedAt(
			DesktopReleaseResponse origin,
			String source,
			Instant checkedAt) {
		return new DesktopReleaseResponse(
				origin.version(),
				origin.tag(),
				origin.publishedAt(),
				origin.notes(),
				origin.installerName(),
				origin.githubDownloadUrl(),
				origin.releasePageUrl(),
				origin.manifestUrl(),
				origin.channels(),
				source,
				checkedAt);
	}

	private static String normalizeMirrorPrefix(String prefix) {
		if (!StringUtils.hasText(prefix)) {
			return "";
		}
		String trimmed = prefix.trim();
		return trimmed.endsWith("/") ? trimmed : trimmed + "/";
	}

	private static boolean isValidHttpsUrl(String url) {
		if (!StringUtils.hasText(url)) {
			return false;
		}
		try {
			URI uri = URI.create(url.trim());
			return "https".equalsIgnoreCase(uri.getScheme()) && StringUtils.hasText(uri.getHost());
		}
		catch (IllegalArgumentException ex) {
			return false;
		}
	}

	private static Duration resolvePositiveDuration(Duration value, Duration fallback) {
		return (value == null || value.isZero() || value.isNegative()) ? fallback : value;
	}

	private static String trimOrEmpty(String value) {
		return value == null ? "" : value.trim();
	}

	private static String trimOrNull(String value) {
		if (!StringUtils.hasText(value)) {
			return null;
		}
		return value.trim();
	}

	private static ManifestFetcher defaultFetcher(Duration timeout) {
		Duration effectiveTimeout = resolvePositiveDuration(timeout, Duration.ofSeconds(8));
		HttpClient client = HttpClient.newBuilder()
				.version(HttpClient.Version.HTTP_1_1)
				.followRedirects(HttpClient.Redirect.NORMAL)
				.connectTimeout(effectiveTimeout)
				.build();
		return url -> {
			HttpRequest request = HttpRequest.newBuilder(URI.create(url))
					.timeout(effectiveTimeout)
					.header("Accept", "application/json")
					.header("User-Agent", "ai-sales-agent-backend")
					.GET()
					.build();
			HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
			if (response.statusCode() < 200 || response.statusCode() >= 300) {
				throw new IOException("HTTP " + response.statusCode());
			}
			return response.body();
		};
	}

	@FunctionalInterface
	interface ManifestFetcher {
		String fetch(String url) throws Exception;
	}

	private record CacheSnapshot(DesktopReleaseResponse response, Instant expiresAt, boolean live) {
	}
}
