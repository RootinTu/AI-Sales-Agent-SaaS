package com.yourcompany.salesagent.wecom.infrastructure;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import com.yourcompany.salesagent.wecom.application.WeComBotException;

/**
 * 从企业微信临时下载 URL 拉取并解密文件（5 分钟有效、单文件限制 10MB）。
 */
@Component
public class WeComFileDownloader {

	private static final int MAX_DOWNLOAD_BYTES = 12 * 1024 * 1024;
	private static final int MAX_DECRYPTED_BYTES = 10 * 1024 * 1024;
	private static final Pattern FILENAME_STAR = Pattern.compile("filename\\*\\s*=\\s*([^;\\r\\n]+)", Pattern.CASE_INSENSITIVE);
	private static final Pattern FILENAME_PLAIN = Pattern.compile("filename\\s*=\\s*\"?([^\";\\r\\n]+)\"?", Pattern.CASE_INSENSITIVE);

	private final HttpClient httpClient;

	public WeComFileDownloader() {
		this.httpClient = HttpClient.newBuilder()
				.version(HttpClient.Version.HTTP_1_1)
				.connectTimeout(Duration.ofSeconds(10))
				.followRedirects(HttpClient.Redirect.NORMAL)
				.build();
	}

	public DownloadedWeComFile download(String url, String aesKey, String fallbackFilename) {
		var uri = validateDownloadUri(url);
		var request = HttpRequest.newBuilder(uri)
				.timeout(Duration.ofSeconds(30))
				.GET()
				.build();
		try {
			var response = httpClient.send(request, HttpResponse.BodyHandlers.ofInputStream());
			if (response.statusCode() < 200 || response.statusCode() >= 300) {
				try (var ignored = response.body()) {
					throw new WeComBotException("企微文件下载失败，状态码：" + response.statusCode());
				}
			}
			var encrypted = readBounded(response.body(), MAX_DOWNLOAD_BYTES);
			var decrypted = WeComFileCrypto.decrypt(encrypted, aesKey);
			if (decrypted.length == 0 || decrypted.length > MAX_DECRYPTED_BYTES) {
				throw new WeComBotException("文件为空或超过 10MB 大小限制");
			}
			var contentDisposition = response.headers().firstValue("content-disposition").orElse(null);
			var filename = resolveFilename(contentDisposition, uri, fallbackFilename);
			var contentType = response.headers().firstValue("content-type")
					.map(value -> value.split(";")[0].strip())
					.filter(StringUtils::hasText)
					.orElse(guessContentType(filename));
			return new DownloadedWeComFile(filename, contentType, decrypted);
		}
		catch (WeComBotException exception) {
			throw exception;
		}
		catch (InterruptedException exception) {
			Thread.currentThread().interrupt();
			throw new WeComBotException("企微文件下载被中断", exception);
		}
		catch (IOException exception) {
			throw new WeComBotException("企微文件下载失败，请确认网络畅通并在 5 分钟内重发", exception);
		}
	}

	static URI validateDownloadUri(String rawUrl) {
		if (!StringUtils.hasText(rawUrl)) {
			throw new WeComBotException("企微文件消息缺少下载地址");
		}
		final URI uri;
		try {
			uri = URI.create(rawUrl.strip());
		}
		catch (IllegalArgumentException exception) {
			throw new WeComBotException("企微文件下载地址格式无效", exception);
		}
		if (!"https".equalsIgnoreCase(uri.getScheme()) || !StringUtils.hasText(uri.getHost())) {
			throw new WeComBotException("企微文件下载地址仅允许 HTTPS 协议");
		}
		return uri;
	}

	static String resolveFilename(String contentDisposition, URI uri, String fallbackFilename) {
		var fromHeader = parseFilenameFromDisposition(contentDisposition);
		if (StringUtils.hasText(fromHeader)) {
			return sanitizeFilename(fromHeader);
		}
		if (StringUtils.hasText(fallbackFilename)) {
			return sanitizeFilename(fallbackFilename);
		}
		var path = uri != null ? uri.getPath() : null;
		if (StringUtils.hasText(path)) {
			var slash = path.lastIndexOf('/');
			var candidate = slash >= 0 ? path.substring(slash + 1) : path;
			if (StringUtils.hasText(candidate) && candidate.contains(".")) {
				return sanitizeFilename(candidate);
			}
		}
		return "wecom-upload.bin";
	}

	static String parseFilenameFromDisposition(String header) {
		if (!StringUtils.hasText(header)) {
			return null;
		}
		var starMatcher = FILENAME_STAR.matcher(header);
		if (starMatcher.find()) {
			var value = starMatcher.group(1).strip();
			if (value.startsWith("\"") && value.endsWith("\"") && value.length() >= 2) {
				value = value.substring(1, value.length() - 1);
			}
			var quoteIdx = value.indexOf("''");
			if (quoteIdx >= 0) {
				var encoded = value.substring(quoteIdx + 2);
				try {
					return URLDecoder.decode(encoded, StandardCharsets.UTF_8);
				}
				catch (IllegalArgumentException ignored) {
					return encoded;
				}
			}
		}
		var plainMatcher = FILENAME_PLAIN.matcher(header);
		if (plainMatcher.find()) {
			var value = plainMatcher.group(1).strip();
			try {
				return URLDecoder.decode(value, StandardCharsets.UTF_8);
			}
			catch (IllegalArgumentException ignored) {
				return value;
			}
		}
		return null;
	}

	private static String sanitizeFilename(String raw) {
		var name = raw.replace('\\', '/');
		var slash = name.lastIndexOf('/');
		if (slash >= 0) {
			name = name.substring(slash + 1);
		}
		name = name.replaceAll("[\\r\\n\\t]", " ").strip();
		if (!StringUtils.hasText(name)) {
			return "wecom-upload.bin";
		}
		return name.length() > 255 ? name.substring(0, 255) : name;
	}

	private static String guessContentType(String filename) {
		var lower = filename.toLowerCase(Locale.ROOT);
		if (lower.endsWith(".pdf")) return "application/pdf";
		if (lower.endsWith(".docx")) return "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
		if (lower.endsWith(".xlsx")) return "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
		if (lower.endsWith(".csv")) return "text/csv";
		if (lower.endsWith(".md") || lower.endsWith(".markdown")) return "text/markdown";
		if (lower.endsWith(".txt")) return "text/plain";
		return "application/octet-stream";
	}

	private static byte[] readBounded(InputStream inputStream, int maxBytes) throws IOException {
		try (inputStream) {
			var out = new ByteArrayOutputStream();
			var buffer = new byte[8192];
			int read;
			int total = 0;
			while ((read = inputStream.read(buffer)) != -1) {
				total += read;
				if (total > maxBytes) {
					throw new WeComBotException("下载的企微文件超过 10MB 大小限制");
				}
				out.write(buffer, 0, read);
			}
			return out.toByteArray();
		}
	}

	public record DownloadedWeComFile(String filename, String contentType, byte[] bytes) {
	}
}
