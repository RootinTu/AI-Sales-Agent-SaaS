package com.yourcompany.salesagent.feishu.application;

public class FeishuWorkflowException extends RuntimeException {
	public FeishuWorkflowException(String message) {
		super(message);
	}

	public FeishuWorkflowException(String message, Throwable cause) {
		super(message, cause);
	}
}
