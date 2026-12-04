package com.yourcompany.salesagent.wecom.infrastructure;

import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.Base64;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.util.StringUtils;

import com.yourcompany.salesagent.wecom.application.WeComBotException;

/**
 * 企业微信智能机器人长连接文件解密工具。
 * 企微推送的文件下载内容使用 AES-256-CBC 加密，IV 为 32 字节密钥的前 16 字节，
 * 填充兼容标准 16 字节及企微 32 字节块大小的 PKCS#7 填充。
 */
public final class WeComFileCrypto {

	private static final int KEY_BYTES = 32;
	private static final int IV_BYTES = 16;
	private static final int MAX_PKCS7_PADDING = 32;

	private WeComFileCrypto() {
	}

	public static byte[] decrypt(byte[] encryptedBytes, String base64AesKey) {
		if (encryptedBytes == null || encryptedBytes.length == 0) {
			throw new WeComBotException("下载的企微文件内容为空");
		}
		if (!StringUtils.hasText(base64AesKey)) {
			return encryptedBytes;
		}
		if (encryptedBytes.length % IV_BYTES != 0) {
			throw new WeComBotException("企微加密文件长度不是 16 字节的整数倍，无法解密");
		}
		var key = decodeAesKey(base64AesKey);
		try {
			var iv = Arrays.copyOfRange(key, 0, IV_BYTES);
			var cipher = Cipher.getInstance("AES/CBC/NoPadding");
			cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(iv));
			var padded = cipher.doFinal(encryptedBytes);
			return unpadPkcs7(padded);
		}
		catch (GeneralSecurityException exception) {
			throw new WeComBotException("企微文件 AES 解密失败，请确认密钥有效", exception);
		}
	}

	static byte[] encryptForTest(byte[] plainBytes, String base64AesKey, int blockSize) {
		var key = decodeAesKey(base64AesKey);
		try {
			var padLen = blockSize - (plainBytes.length % blockSize);
			if (padLen == 0) padLen = blockSize;
			var padded = Arrays.copyOf(plainBytes, plainBytes.length + padLen);
			Arrays.fill(padded, plainBytes.length, padded.length, (byte) padLen);
			var iv = Arrays.copyOfRange(key, 0, IV_BYTES);
			var cipher = Cipher.getInstance("AES/CBC/NoPadding");
			cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(iv));
			return cipher.doFinal(padded);
		}
		catch (GeneralSecurityException exception) {
			throw new IllegalStateException("加密测试数据失败", exception);
		}
	}

	static byte[] decodeAesKey(String rawKey) {
		var normalized = rawKey.strip();
		var mod = normalized.length() % 4;
		if (mod != 0) {
			normalized = normalized + "=".repeat(4 - mod);
		}
		final byte[] decoded;
		try {
			decoded = Base64.getDecoder().decode(normalized);
		}
		catch (IllegalArgumentException exception) {
			throw new WeComBotException("企微文件 aeskey 不是有效的 Base64 字符串", exception);
		}
		if (decoded.length != KEY_BYTES) {
			throw new WeComBotException("企微文件 aeskey 解码后长度必须为 32 字节");
		}
		return decoded;
	}

	static byte[] unpadPkcs7(byte[] padded) {
		if (padded.length == 0) {
			return padded;
		}
		int pad = padded[padded.length - 1] & 0xFF;
		if (pad < 1 || pad > MAX_PKCS7_PADDING || pad > padded.length) {
			throw new WeComBotException("企微文件解密后的 PKCS#7 填充无效");
		}
		for (int i = padded.length - pad; i < padded.length; i++) {
			if ((padded[i] & 0xFF) != pad) {
				throw new WeComBotException("企微文件解密后的填充校验失败");
			}
		}
		return Arrays.copyOf(padded, padded.length - pad);
	}
}
