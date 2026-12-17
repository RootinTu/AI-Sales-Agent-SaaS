package com.yourcompany.salesagent.shared.desktop;

import java.time.Instant;
import java.util.List;

/**
 * 面向官网与下载引导页的桌面客户端最新发布信息响应。
 */
public record DesktopReleaseResponse(
		String version,
		String tag,
		String publishedAt,
		String notes,
		String installerName,
		String githubDownloadUrl,
		String releasePageUrl,
		String manifestUrl,
		List<DownloadChannel> channels,
		String source,
		Instant checkedAt) {

	/**
	 * 可供用户选择的单个下载通道（国内加速镜像或 GitHub 官方直连）。
	 */
	public record DownloadChannel(
			String id,
			String label,
			String url,
			boolean recommended,
			boolean mirrored) {
	}
}
