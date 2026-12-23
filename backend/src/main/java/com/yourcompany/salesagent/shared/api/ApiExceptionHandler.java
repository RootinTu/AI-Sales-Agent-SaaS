package com.yourcompany.salesagent.shared.api;

import java.util.LinkedHashMap;

import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import com.yourcompany.salesagent.customer.application.CustomerNotFoundException;
import com.yourcompany.salesagent.customer.application.CustomerValidationException;
import com.yourcompany.salesagent.ai.application.AiModelConnectionException;
import com.yourcompany.salesagent.ai.application.AiModelConfigurationException;
import com.yourcompany.salesagent.ai.application.AiModelNotConfiguredException;
import com.yourcompany.salesagent.ai.application.TokenQuotaExceededException;
import com.yourcompany.salesagent.interaction.application.InteractionValidationException;
import com.yourcompany.salesagent.auth.application.InvalidCredentialsException;
import com.yourcompany.salesagent.auth.application.InvalidRefreshTokenException;
import com.yourcompany.salesagent.auth.application.LoginLockedException;
import com.yourcompany.salesagent.auth.security.JwtConfigurationException;
import com.yourcompany.salesagent.auth.security.PasswordTransportException;
import com.yourcompany.salesagent.shared.security.SecretEncryptionException;
import com.yourcompany.salesagent.admin.application.AdminResourceNotFoundException;
import com.yourcompany.salesagent.admin.application.AdminValidationException;
import com.yourcompany.salesagent.agent.application.AgentWorkflowException;
import com.yourcompany.salesagent.approval.application.ApprovalWorkflowException;
import com.yourcompany.salesagent.assistant.application.AssistantWorkflowException;
import com.yourcompany.salesagent.followup.application.FollowUpWorkflowException;
import com.yourcompany.salesagent.file.application.FileStorageException;
import com.yourcompany.salesagent.tool.email.EmailConfigurationException;
import com.yourcompany.salesagent.tool.email.EmailConnectionException;
import com.yourcompany.salesagent.lead.application.LeadWorkflowException;
import com.yourcompany.salesagent.opportunity.application.OpportunityWorkflowException;
import com.yourcompany.salesagent.knowledge.application.KnowledgeException;

@RestControllerAdvice
public class ApiExceptionHandler {

	@ExceptionHandler(AdminResourceNotFoundException.class)
	ProblemDetail handleAdminNotFound(AdminResourceNotFoundException exception) {
		return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, exception.getMessage());
	}

	@ExceptionHandler(AdminValidationException.class)
	ProblemDetail handleAdminValidation(AdminValidationException exception) {
		return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, exception.getMessage());
	}

	@ExceptionHandler({
			AgentWorkflowException.class,
			ApprovalWorkflowException.class,
			AssistantWorkflowException.class,
			FileStorageException.class,
			FollowUpWorkflowException.class,
			LeadWorkflowException.class,
			OpportunityWorkflowException.class,
			com.yourcompany.salesagent.commercial.application.CommercialException.class,
			KnowledgeException.class,
			com.yourcompany.salesagent.mail.application.MailWorkflowException.class,
			com.yourcompany.salesagent.wecom.application.WeComBotException.class,
			com.yourcompany.salesagent.telegram.application.TelegramWorkflowException.class,
			com.yourcompany.salesagent.feishu.application.FeishuWorkflowException.class
	})
	ProblemDetail handleWorkflow(RuntimeException exception) {
		return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, exception.getMessage());
	}

	@ExceptionHandler(InvalidCredentialsException.class)
	ProblemDetail handleInvalidCredentials(InvalidCredentialsException exception) {
		return ProblemDetail.forStatusAndDetail(HttpStatus.UNAUTHORIZED, exception.getMessage());
	}

	@ExceptionHandler(LoginLockedException.class)
	ProblemDetail handleLoginLocked(LoginLockedException exception) {
		var problem = ProblemDetail.forStatusAndDetail(HttpStatus.TOO_MANY_REQUESTS, exception.getMessage());
		problem.setProperty("lockedUntil", exception.getLockedUntil());
		return problem;
	}

	@ExceptionHandler(AiModelNotConfiguredException.class)
	ProblemDetail handleAiModelNotConfigured(AiModelNotConfiguredException exception) {
		return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, exception.getMessage());
	}

	@ExceptionHandler(AiModelConnectionException.class)
	ProblemDetail handleAiModelConnection(AiModelConnectionException exception) {
		return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_GATEWAY, exception.getMessage());
	}

	@ExceptionHandler(TokenQuotaExceededException.class)
	ProblemDetail handleTokenQuotaExceeded(TokenQuotaExceededException exception) {
		return ProblemDetail.forStatusAndDetail(HttpStatus.TOO_MANY_REQUESTS, exception.getMessage());
	}

	@ExceptionHandler(EmailConnectionException.class)
	ProblemDetail handleEmailConnection(EmailConnectionException exception) {
		return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_GATEWAY, exception.getMessage());
	}

	@ExceptionHandler(InvalidRefreshTokenException.class)
	ProblemDetail handleInvalidRefreshToken(InvalidRefreshTokenException exception) {
		return ProblemDetail.forStatusAndDetail(HttpStatus.UNAUTHORIZED, exception.getMessage());
	}

	@ExceptionHandler(JwtConfigurationException.class)
	ProblemDetail handleJwtConfiguration(JwtConfigurationException exception) {
		return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, exception.getMessage());
	}

	@ExceptionHandler(PasswordTransportException.class)
	ProblemDetail handlePasswordTransport(PasswordTransportException exception) {
		return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, exception.getMessage());
	}

	@ExceptionHandler(AiModelConfigurationException.class)
	ProblemDetail handleAiModelConfiguration(AiModelConfigurationException exception) {
		return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, exception.getMessage());
	}

	@ExceptionHandler(EmailConfigurationException.class)
	ProblemDetail handleEmailConfiguration(EmailConfigurationException exception) {
		return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, exception.getMessage());
	}

	@ExceptionHandler(SecretEncryptionException.class)
	ProblemDetail handleSecretEncryption(SecretEncryptionException exception) {
		return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, exception.getMessage());
	}

	@ExceptionHandler(CustomerNotFoundException.class)
	ProblemDetail handleNotFound(CustomerNotFoundException exception) {
		return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, exception.getMessage());
	}

	@ExceptionHandler(CustomerValidationException.class)
	ProblemDetail handleCustomerValidation(CustomerValidationException exception) {
		return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, exception.getMessage());
	}

	@ExceptionHandler(InteractionValidationException.class)
	ProblemDetail handleInteractionValidation(InteractionValidationException exception) {
		return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, exception.getMessage());
	}

	@ExceptionHandler(MethodArgumentNotValidException.class)
	ProblemDetail handleMethodArgumentNotValid(MethodArgumentNotValidException exception) {
		var problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "提交的信息不完整或格式不正确");
		var errors = new LinkedHashMap<String, String>();
		exception.getBindingResult().getFieldErrors().forEach(error -> errors.putIfAbsent(error.getField(), error.getDefaultMessage()));
		problem.setProperty("errors", errors);
		return problem;
	}

	@ExceptionHandler(AccessDeniedException.class)
	ProblemDetail handleAccessDenied(AccessDeniedException exception) {
		return ProblemDetail.forStatusAndDetail(HttpStatus.FORBIDDEN, exception.getMessage());
	}

	@ExceptionHandler(OptimisticLockingFailureException.class)
	ProblemDetail handleOptimisticLock(OptimisticLockingFailureException exception) {
		var message = exception.getMessage();
		var detail = (message == null || message.isBlank()) ? "资料已被其他成员更新，请刷新后重试" : message;
		return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, detail);
	}
}
