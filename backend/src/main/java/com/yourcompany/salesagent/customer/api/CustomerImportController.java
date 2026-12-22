package com.yourcompany.salesagent.customer.api;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import com.yourcompany.salesagent.auth.security.AuthPrincipal;
import com.yourcompany.salesagent.customer.application.CustomerImportService;
import com.yourcompany.salesagent.customer.application.CustomerValidationException;
import com.yourcompany.salesagent.customer.domain.CustomerStage;
import com.yourcompany.salesagent.customer.domain.CustomerStatus;
import com.yourcompany.salesagent.forecast.application.ForecastService.ExportArtifact;
import com.yourcompany.salesagent.shared.api.PageResponse;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

@Validated
@RestController
@RequestMapping("/api/v1/customers")
@PreAuthorize("isAuthenticated()")
public class CustomerImportController {

	private final CustomerImportService importService;

	public CustomerImportController(CustomerImportService importService) {
		this.importService = importService;
	}

	@GetMapping("/import/template")
	public ResponseEntity<byte[]> downloadTemplate(
			@AuthenticationPrincipal AuthPrincipal actor,
			@RequestParam(defaultValue = "xlsx") String format) {
		return attachmentResponse(importService.generateTemplate(actor, format));
	}

	@PostMapping(value = "/import/preview", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
	public CustomerImportPreviewResponse preview(
			@AuthenticationPrincipal AuthPrincipal actor,
			@RequestPart("file") MultipartFile file) {
		if (file == null || file.isEmpty()) {
			throw new CustomerValidationException("请选择要导入的 .xlsx 或 .csv 文件");
		}
		try {
			return importService.preview(actor, file.getOriginalFilename(), file.getBytes());
		}
		catch (IOException exception) {
			throw new CustomerValidationException("读取上传文件失败，请重试");
		}
	}

	@PostMapping("/import/confirm")
	public CustomerImportJobResponse confirm(
			@AuthenticationPrincipal AuthPrincipal actor,
			@Valid @RequestBody CustomerImportConfirmRequest request) {
		return importService.confirm(actor, request);
	}

	@GetMapping("/import/{id}")
	public CustomerImportJobResponse getJob(
			@AuthenticationPrincipal AuthPrincipal actor,
			@PathVariable UUID id) {
		return importService.getJob(actor, id);
	}

	@GetMapping("/import/{id}/rows")
	public PageResponse<CustomerImportPreviewResponse.PreviewRow> listPreviewRows(
			@AuthenticationPrincipal AuthPrincipal actor,
			@PathVariable UUID id,
			@RequestParam(defaultValue = "ALL") String status,
			@RequestParam(defaultValue = "0") @Min(0) int page,
			@RequestParam(defaultValue = "50") @Min(1) @Max(200) int size) {
		return importService.listPreviewRows(actor, id, status, page, size);
	}

	@GetMapping("/import/{id}/errors")
	public ResponseEntity<byte[]> downloadErrors(
			@AuthenticationPrincipal AuthPrincipal actor,
			@PathVariable UUID id,
			@RequestParam(defaultValue = "xlsx") String format) {
		return attachmentResponse(importService.exportJobErrors(actor, id, format));
	}

	@GetMapping("/export")
	public ResponseEntity<StreamingResponseBody> exportCustomers(
			@AuthenticationPrincipal AuthPrincipal actor,
			@RequestParam(defaultValue = "") String query,
			@RequestParam(required = false) CustomerStage stage,
			@RequestParam(required = false) CustomerStatus status,
			@RequestParam(defaultValue = "xlsx") String format) {
		var streaming = importService.prepareCustomerExport(actor, query, stage, status, format);
		var encoded = URLEncoder.encode(streaming.filename(), StandardCharsets.UTF_8).replace("+", "%20");
		var encodedScope = URLEncoder.encode(streaming.contentScope(), StandardCharsets.UTF_8).replace("+", "%20");
		return ResponseEntity.ok()
				.contentType(MediaType.parseMediaType(streaming.mediaType()))
				.header(HttpHeaders.CONTENT_DISPOSITION,
						ContentDisposition.attachment().filename(streaming.filename(), StandardCharsets.UTF_8).build().toString())
				.header("X-Export-Filename", encoded)
				.header("X-Export-Total-Rows", String.valueOf(streaming.totalRows()))
				.header("X-Export-Truncated", String.valueOf(streaming.truncated()))
				.header("X-Export-Scope", encodedScope)
				.body(streaming.body());
	}

	private static ResponseEntity<byte[]> attachmentResponse(ExportArtifact artifact) {
		var encoded = URLEncoder.encode(artifact.filename(), StandardCharsets.UTF_8).replace("+", "%20");
		return ResponseEntity.ok()
				.contentType(MediaType.parseMediaType(artifact.mediaType()))
				.header(HttpHeaders.CONTENT_DISPOSITION,
						ContentDisposition.attachment().filename(artifact.filename(), StandardCharsets.UTF_8).build().toString())
				.header("X-Export-Filename", encoded)
				.body(artifact.bytes());
	}
}
