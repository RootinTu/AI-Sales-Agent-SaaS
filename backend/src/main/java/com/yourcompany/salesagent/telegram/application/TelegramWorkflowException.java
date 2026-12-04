package com.yourcompany.salesagent.telegram.application;

public class TelegramWorkflowException extends RuntimeException {
	public TelegramWorkflowException(String message) {
		super(message);
	}

	public TelegramWorkflowException(String message, Throwable cause) {
		super(message, cause);
	}
}
