package com.yourcompany.salesagent.ai.application;

public class AiModelConnectionException extends RuntimeException {

	public AiModelConnectionException(String message) {
		super(message);
	}

	public AiModelConnectionException(String message, Throwable cause) {
		super(message, cause);
	}
}
