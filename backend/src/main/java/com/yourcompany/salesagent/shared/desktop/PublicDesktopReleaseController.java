package com.yourcompany.salesagent.shared.desktop;

import java.time.Duration;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 桌面客户端最新发布信息公开接口（供官网引导页与下载页读取，避免浏览器直连 GitHub 的跨域与网络问题）。
 */
@RestController
@RequestMapping("/api/public/desktop")
public class PublicDesktopReleaseController {

	private final DesktopReleaseService desktopReleaseService;

	public PublicDesktopReleaseController(DesktopReleaseService desktopReleaseService) {
		this.desktopReleaseService = desktopReleaseService;
	}

	@GetMapping("/latest")
	public ResponseEntity<DesktopReleaseResponse> latest() {
		return ResponseEntity.ok()
				.cacheControl(CacheControl.maxAge(Duration.ofMinutes(2)).cachePublic())
				.body(desktopReleaseService.getLatestRelease());
	}
}
