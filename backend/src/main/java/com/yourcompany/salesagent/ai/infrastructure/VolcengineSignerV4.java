package com.yourcompany.salesagent.ai.infrastructure;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * 火山引擎 OpenAPI Signature V4（HMAC-SHA256）请求签名工具。
 */
public final class VolcengineSignerV4 {

	private static final DateTimeFormatter X_DATE_FORMATTER = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'")
			.withZone(ZoneOffset.UTC);
	private static final String ALGORITHM = "HMAC-SHA256";

	private VolcengineSignerV4() {
	}

	public record SignedHeaders(
			String xDate,
			String xContentSha256,
			String authorization,
			String canonicalQueryString) {
	}

	public static SignedHeaders sign(
			String method,
			String host,
			String canonicalUri,
			Map<String, String> queryParams,
			String contentType,
			byte[] payload,
			String accessKey,
			String secretKey,
			String region,
			String service,
			Instant timestamp) {
		var body = payload == null ? new byte[0] : payload;
		var xDate = X_DATE_FORMATTER.format(timestamp);
		var shortDate = xDate.substring(0, 8);
		var payloadHash = sha256Hex(body);
		var canonicalQuery = buildCanonicalQuery(queryParams);
		var uri = (canonicalUri == null || canonicalUri.isBlank()) ? "/" : canonicalUri;

		var signedHeaderNames = "content-type;host;x-content-sha256;x-date";
		var canonicalHeaders = "content-type:" + contentType.trim() + "\n"
				+ "host:" + host.trim().toLowerCase() + "\n"
				+ "x-content-sha256:" + payloadHash + "\n"
				+ "x-date:" + xDate + "\n";

		var canonicalRequest = method.toUpperCase() + "\n"
				+ uri + "\n"
				+ canonicalQuery + "\n"
				+ canonicalHeaders + "\n"
				+ signedHeaderNames + "\n"
				+ payloadHash;

		var credentialScope = shortDate + "/" + region + "/" + service + "/request";
		var stringToSign = ALGORITHM + "\n"
				+ xDate + "\n"
				+ credentialScope + "\n"
				+ sha256Hex(canonicalRequest.getBytes(StandardCharsets.UTF_8));

		var signingKey = deriveSigningKey(secretKey, shortDate, region, service);
		var signature = toHex(hmacSha256(signingKey, stringToSign.getBytes(StandardCharsets.UTF_8)));
		var authorization = ALGORITHM
				+ " Credential=" + accessKey + "/" + credentialScope
				+ ", SignedHeaders=" + signedHeaderNames
				+ ", Signature=" + signature;

		return new SignedHeaders(xDate, payloadHash, authorization, canonicalQuery);
	}

	public static String buildCanonicalQuery(Map<String, String> queryParams) {
		if (queryParams == null || queryParams.isEmpty()) {
			return "";
		}
		SortedMap<String, String> sorted = new TreeMap<>(queryParams);
		var builder = new StringBuilder();
		for (var entry : sorted.entrySet()) {
			if (builder.length() > 0) {
				builder.append('&');
			}
			builder.append(percentEncode(entry.getKey()))
					.append('=')
					.append(percentEncode(entry.getValue() == null ? "" : entry.getValue()));
		}
		return builder.toString();
	}

	private static byte[] deriveSigningKey(String secretKey, String shortDate, String region, String service) {
		byte[] kDate = hmacSha256(secretKey.getBytes(StandardCharsets.UTF_8), shortDate.getBytes(StandardCharsets.UTF_8));
		byte[] kRegion = hmacSha256(kDate, region.getBytes(StandardCharsets.UTF_8));
		byte[] kService = hmacSha256(kRegion, service.getBytes(StandardCharsets.UTF_8));
		return hmacSha256(kService, "request".getBytes(StandardCharsets.UTF_8));
	}

	private static byte[] hmacSha256(byte[] key, byte[] content) {
		try {
			Mac mac = Mac.getInstance("HmacSHA256");
			mac.init(new SecretKeySpec(key, "HmacSHA256"));
			return mac.doFinal(content);
		}
		catch (GeneralSecurityException exception) {
			throw new IllegalStateException("HMAC-SHA256 calculation failed", exception);
		}
	}

	public static String sha256Hex(byte[] content) {
		try {
			MessageDigest digest = MessageDigest.getInstance("SHA-256");
			return toHex(digest.digest(content));
		}
		catch (GeneralSecurityException exception) {
			throw new IllegalStateException("SHA-256 calculation failed", exception);
		}
	}

	private static String percentEncode(String value) {
		return URLEncoder.encode(value, StandardCharsets.UTF_8)
				.replace("+", "%20")
				.replace("*", "%2A")
				.replace("%7E", "~");
	}

	private static String toHex(byte[] bytes) {
		var sb = new StringBuilder(bytes.length * 2);
		for (byte b : bytes) {
			sb.append(Character.forDigit((b >> 4) & 0xF, 16));
			sb.append(Character.forDigit(b & 0xF, 16));
		}
		return sb.toString();
	}
}
