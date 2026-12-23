package com.yourcompany.salesagent.shared.spreadsheet;

import java.io.IOException;
import java.net.SocketException;
import java.nio.channels.ClosedChannelException;
import java.util.Locale;

import org.slf4j.Logger;
import org.springframework.web.context.request.async.AsyncRequestNotUsableException;

import com.yourcompany.salesagent.audit.application.AuditLogCommand;
import com.yourcompany.salesagent.audit.application.AuditLogService;

/**
 * 流式导出审计辅助工具：识别客户端中断异常、安全截断失败原因并容错记录审计事件。
 */
public final class ExportAuditSupport {

	private ExportAuditSupport() {
	}

	public static boolean isClientDisconnect(Throwable error) {
		var current = error;
		int depth = 0;
		while (current != null && depth < 16) {
			if (current instanceof SocketException
					|| current instanceof ClosedChannelException
					|| current instanceof AsyncRequestNotUsableException) {
				return true;
			}
			var className = current.getClass().getName();
			if (className.contains("ClientAbortException") || className.contains("EofException")) {
				return true;
			}
			if (current instanceof IOException) {
				var message = current.getMessage();
				if (message != null) {
					var lower = message.toLowerCase(Locale.ROOT);
					if (lower.contains("broken pipe")
							|| lower.contains("connection reset")
							|| lower.contains("connection abort")
							|| lower.contains("stream closed")
							|| lower.contains("forcibly closed")
							|| lower.contains("client abort")
							|| message.contains("中止了一个已建立的连接")
							|| message.contains("强迫关闭")) {
						return true;
					}
				}
			}
			current = current.getCause();
			depth++;
		}
		return false;
	}

	public static String truncateReason(Throwable error, int maxLength) {
		if (error == null) {
			return "未知导出异常";
		}
		var message = error.getMessage();
		var text = (message == null || message.isBlank()) ? error.getClass().getSimpleName() : message.strip();
		if (text.length() <= maxLength) {
			return text;
		}
		return text.substring(0, Math.max(0, maxLength));
	}

	public static void recordSafely(AuditLogService auditLogService, Logger logger, AuditLogCommand command) {
		try {
			auditLogService.record(command);
		}
		catch (RuntimeException auditError) {
			logger.warn("Failed to record export audit event action={} targetId={} result={}: {}",
					command.action(), command.targetId(), command.result(), auditError.getMessage());
		}
	}
}
