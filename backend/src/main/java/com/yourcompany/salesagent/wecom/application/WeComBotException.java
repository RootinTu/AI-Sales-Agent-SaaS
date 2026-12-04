package com.yourcompany.salesagent.wecom.application;

public class WeComBotException extends RuntimeException {
	public WeComBotException(String message) {
		super(message);
	}

	public WeComBotException(String message, Throwable cause) {
		super(message, cause);
	}
}
