package com.yourcompany.salesagent.feishu.infrastructure;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.util.StringUtils;

import com.yourcompany.salesagent.feishu.application.FeishuWorkflowException;

/**
 * 飞书开放平台事件回调加解密与签名校验工具（AES-256-CBC + SHA-256）。
 */
public final class FeishuEventCrypto {

	private FeishuEventCrypto() {
	}

	public static String decrypt(String encryptKey, String encryptedBase64) {
		if (!StringUtils.hasText(encryptKey) || !StringUtils.hasText(encryptedBase64)) {
			throw new FeishuWorkflowException("飞书回调消息解密失败：缺少 Encrypt Key 或密文");
		}
		try {
			var keyBytes = sha256Bytes(encryptKey.strip());
			var decoded = Base64.getDecoder().decode(encryptedBase64.strip());
			if (decoded.length <= 16) {
				throw new FeishuWorkflowException("飞书回调密文长度无效");
			}
			var iv = Arrays.copyOfRange(decoded, 0, 16);
			var cipherText = Arrays.copyOfRange(decoded, 16, decoded.length);
			var cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
			cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(keyBytes, "AES"), new IvParameterSpec(iv));
			return new String(cipher.doFinal(cipherText), StandardCharsets.UTF_8);
		}
		catch (FeishuWorkflowException exception) {
			throw exception;
		}
		catch (GeneralSecurityException | IllegalArgumentException exception) {
			throw new FeishuWorkflowException("飞书回调消息解密失败，请核对 Encrypt Key 是否与飞书开放平台一致");
		}
	}

	public static boolean verifySignature(
			String timestamp, String nonce, String encryptKey, String rawBody, String expectedSignature) {
		if (!StringUtils.hasText(timestamp) || !StringUtils.hasText(nonce)
				|| !StringUtils.hasText(encryptKey) || !StringUtils.hasText(expectedSignature)) {
			return false;
		}
		var payload = timestamp + nonce + encryptKey.strip() + (rawBody == null ? "" : rawBody);
		var computed = HexFormat.of().formatHex(sha256Bytes(payload));
		return MessageDigest.isEqual(
				computed.getBytes(StandardCharsets.UTF_8),
				expectedSignature.strip().toLowerCase().getBytes(StandardCharsets.UTF_8));
	}

	private static byte[] sha256Bytes(String text) {
		try {
			return MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
		}
		catch (NoSuchAlgorithmException exception) {
			throw new IllegalStateException("SHA-256 algorithm unavailable", exception);
		}
	}
}
