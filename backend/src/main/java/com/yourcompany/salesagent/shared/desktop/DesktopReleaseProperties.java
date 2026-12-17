package com.yourcompany.salesagent.shared.desktop;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 桌面端最新发布清单拉取与多通道下载配置。
 */
@ConfigurationProperties("app.desktop-release")
public class DesktopReleaseProperties {

	private boolean enabled = true;
	private String repository = "RootinTu/AI-Sales-Agent-SaaS";
	private String manifestUrl = "https://github.com/RootinTu/AI-Sales-Agent-SaaS/releases/latest/download/latest.json";
	private String fallbackVersion = "2.1.0";
	private Duration cacheTtl = Duration.ofMinutes(10);
	private Duration failureBackoff = Duration.ofSeconds(60);
	private Duration requestTimeout = Duration.ofSeconds(8);
	private List<MirrorNode> mirrors = new ArrayList<>(List.of(
			new MirrorNode("gh-proxy", "国内加速节点 1", "https://gh-proxy.com/"),
			new MirrorNode("ghfast", "国内加速节点 2", "https://ghfast.top/"),
			new MirrorNode("ghproxy-net", "国内加速节点 3", "https://ghproxy.net/"),
			new MirrorNode("mirror-ghproxy", "国内加速节点 4", "https://mirror.ghproxy.com/")));

	public boolean isEnabled() {
		return enabled;
	}

	public void setEnabled(boolean enabled) {
		this.enabled = enabled;
	}

	public String getRepository() {
		return repository;
	}

	public void setRepository(String repository) {
		this.repository = repository;
	}

	public String getManifestUrl() {
		return manifestUrl;
	}

	public void setManifestUrl(String manifestUrl) {
		this.manifestUrl = manifestUrl;
	}

	public String getFallbackVersion() {
		return fallbackVersion;
	}

	public void setFallbackVersion(String fallbackVersion) {
		this.fallbackVersion = fallbackVersion;
	}

	public Duration getCacheTtl() {
		return cacheTtl;
	}

	public void setCacheTtl(Duration cacheTtl) {
		this.cacheTtl = cacheTtl;
	}

	public Duration getFailureBackoff() {
		return failureBackoff;
	}

	public void setFailureBackoff(Duration failureBackoff) {
		this.failureBackoff = failureBackoff;
	}

	public Duration getRequestTimeout() {
		return requestTimeout;
	}

	public void setRequestTimeout(Duration requestTimeout) {
		this.requestTimeout = requestTimeout;
	}

	public List<MirrorNode> getMirrors() {
		return mirrors;
	}

	public void setMirrors(List<MirrorNode> mirrors) {
		this.mirrors = mirrors == null ? new ArrayList<>() : new ArrayList<>(mirrors);
	}

	/**
	 * 单个 GitHub Release 下载镜像节点配置。
	 */
	public static class MirrorNode {

		private String id;
		private String label;
		private String prefix;

		public MirrorNode() {
		}

		public MirrorNode(String id, String label, String prefix) {
			this.id = id;
			this.label = label;
			this.prefix = prefix;
		}

		public String getId() {
			return id;
		}

		public void setId(String id) {
			this.id = id;
		}

		public String getLabel() {
			return label;
		}

		public void setLabel(String label) {
			this.label = label;
		}

		public String getPrefix() {
			return prefix;
		}

		public void setPrefix(String prefix) {
			this.prefix = prefix;
		}
	}
}
