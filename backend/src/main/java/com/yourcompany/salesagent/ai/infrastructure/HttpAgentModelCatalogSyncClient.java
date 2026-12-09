package com.yourcompany.salesagent.ai.infrastructure;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import com.yourcompany.salesagent.ai.application.AgentModelCatalogSyncClient;
import com.yourcompany.salesagent.ai.application.AiModelConnectionException;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

@Component
public class HttpAgentModelCatalogSyncClient implements AgentModelCatalogSyncClient {

	private static final String VOLCENGINE_OPENAPI_HOST = "open.volcengineapi.com";
	private static final String VOLCENGINE_ARK_SERVICE = "ark";
	private static final String VOLCENGINE_ARK_VERSION = "2024-01-01";
	private static final String VOLCENGINE_ACTION_LIST_AGENT_PLAN_MODELS = "ListArkAgentPlanModel";
	private static final String VOLCENGINE_ACTION_GET_AFP_USAGE = "GetAFPUsage";
	private static final String DEFAULT_VOLCENGINE_REGION = "cn-beijing";
	private static final Pattern ARK_REGION_HOST_PATTERN = Pattern.compile("^ark\\.([a-z0-9-]+)\\.volces\\.com$", Pattern.CASE_INSENSITIVE);
	private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(15);

	private final HttpClient httpClient;
	private final ObjectMapper objectMapper;
	private final Clock clock;

	public HttpAgentModelCatalogSyncClient(Clock clock) {
		this.clock = clock;
		this.objectMapper = JsonMapper.builder().build();
		this.httpClient = HttpClient.newBuilder()
				.version(HttpClient.Version.HTTP_1_1)
				.connectTimeout(Duration.ofSeconds(8))
				.build();
	}

	@Override
	public List<String> fetchVolcengineAgentPlanModels(String baseUrl, String accessKey, String secretKey) {
		var region = resolveVolcengineRegion(baseUrl);
		try {
			var models = callListArkAgentPlanModel(region, accessKey, secretKey, "{\"Edition\":\"personal\"}");
			if (!models.isEmpty()) {
				return models;
			}
			// 兜底：若当前套餐为企业版或其他 Edition，不传 Edition 参数再查一次
			return callListArkAgentPlanModel(region, accessKey, secretKey, "{}");
		}
		catch (AiModelConnectionException firstError) {
			// 若首次因 Edition 参数报错，尝试无 Edition 兜底；鉴权/网络类错误直接抛出
			if (firstError.getMessage() != null && firstError.getMessage().contains("Edition")) {
				return callListArkAgentPlanModel(region, accessKey, secretKey, "{}");
			}
			throw firstError;
		}
	}

	@Override
	public VolcengineAfpUsageSnapshot fetchVolcengineAfpUsage(String baseUrl, String accessKey, String secretKey) {
		var region = resolveVolcengineRegion(baseUrl);
		var regionalHost = "ark." + region + ".volcengineapi.com";
		try {
			return callGetAfpUsage(regionalHost, region, accessKey, secretKey);
		}
		catch (AiModelConnectionException firstError) {
			// 若区域域名不可达或返回不支持，尝试回退通用 open.volcengineapi.com 端点
			if (firstError.getCause() instanceof IOException) {
				return callGetAfpUsage(VOLCENGINE_OPENAPI_HOST, region, accessKey, secretKey);
			}
			throw firstError;
		}
	}

	@Override
	public List<String> fetchOpenAiCompatibleModels(String baseUrl, String apiKey) {
		var normalizedBase = baseUrl.strip().replaceAll("/+$", "");
		var targetUri = URI.create(normalizedBase + "/models");
		var request = HttpRequest.newBuilder(targetUri)
				.timeout(REQUEST_TIMEOUT)
				.header("Authorization", "Bearer " + apiKey)
				.header("Accept", "application/json")
				.GET()
				.build();
		try {
			var response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
			if (response.statusCode() < 200 || response.statusCode() >= 300) {
				throw new AiModelConnectionException(
						"自动拉取模型列表失败（HTTP " + response.statusCode() + "），请确认该渠道支持 GET /models 接口及 API Key 有效。");
			}
			return parseOpenAiModelsResponse(response.body());
		}
		catch (IOException exception) {
			throw new AiModelConnectionException("连接模型列表接口失败：" + exception.getMessage(), exception);
		}
		catch (InterruptedException exception) {
			Thread.currentThread().interrupt();
			throw new AiModelConnectionException("拉取模型列表被中断，请稍后重试。", exception);
		}
	}

	private List<String> callListArkAgentPlanModel(String region, String accessKey, String secretKey, String jsonBody) {
		Map<String, String> queryParams = new LinkedHashMap<>();
		queryParams.put("Action", VOLCENGINE_ACTION_LIST_AGENT_PLAN_MODELS);
		queryParams.put("Version", VOLCENGINE_ARK_VERSION);
		queryParams.put("Region", region);

		var contentType = "application/json; charset=utf-8";
		byte[] bodyBytes = jsonBody.getBytes(StandardCharsets.UTF_8);
		var signed = VolcengineSignerV4.sign(
				"POST",
				VOLCENGINE_OPENAPI_HOST,
				"/",
				queryParams,
				contentType,
				bodyBytes,
				accessKey,
				secretKey,
				region,
				VOLCENGINE_ARK_SERVICE,
				clock.instant());

		var uri = URI.create("https://" + VOLCENGINE_OPENAPI_HOST + "/?" + signed.canonicalQueryString());
		var request = HttpRequest.newBuilder(uri)
				.timeout(REQUEST_TIMEOUT)
				.header("Content-Type", contentType)
				.header("Accept", "application/json")
				.header("X-Date", signed.xDate())
				.header("X-Content-Sha256", signed.xContentSha256())
				.header("Authorization", signed.authorization())
				.POST(HttpRequest.BodyPublishers.ofByteArray(bodyBytes))
				.build();

		try {
			var response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
			return parseVolcengineModelsResponse(response.statusCode(), response.body());
		}
		catch (IOException exception) {
			throw new AiModelConnectionException("连接火山引擎控制面 OpenAPI 失败，请检查服务器网络是否可访问 open.volcengineapi.com。", exception);
		}
		catch (InterruptedException exception) {
			Thread.currentThread().interrupt();
			throw new AiModelConnectionException("同步火山引擎模型列表被中断，请稍后重试。", exception);
		}
	}

	private VolcengineAfpUsageSnapshot callGetAfpUsage(String host, String region, String accessKey, String secretKey) {
		Map<String, String> queryParams = new LinkedHashMap<>();
		queryParams.put("Action", VOLCENGINE_ACTION_GET_AFP_USAGE);
		queryParams.put("Version", VOLCENGINE_ARK_VERSION);
		if (VOLCENGINE_OPENAPI_HOST.equals(host)) {
			queryParams.put("Region", region);
		}

		var contentType = "application/json; charset=utf-8";
		byte[] bodyBytes = "{}".getBytes(StandardCharsets.UTF_8);
		var signed = VolcengineSignerV4.sign(
				"POST",
				host,
				"/",
				queryParams,
				contentType,
				bodyBytes,
				accessKey,
				secretKey,
				region,
				VOLCENGINE_ARK_SERVICE,
				clock.instant());

		var uri = URI.create("https://" + host + "/?" + signed.canonicalQueryString());
		var request = HttpRequest.newBuilder(uri)
				.timeout(REQUEST_TIMEOUT)
				.header("Content-Type", contentType)
				.header("Accept", "application/json")
				.header("X-Date", signed.xDate())
				.header("X-Content-Sha256", signed.xContentSha256())
				.header("Authorization", signed.authorization())
				.POST(HttpRequest.BodyPublishers.ofByteArray(bodyBytes))
				.build();

		try {
			var response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
			return parseVolcengineAfpUsageResponse(response.statusCode(), response.body());
		}
		catch (IOException exception) {
			throw new AiModelConnectionException("连接火山引擎方舟 GetAFPUsage 接口失败，请检查服务器网络是否可访问 " + host + "。", exception);
		}
		catch (InterruptedException exception) {
			Thread.currentThread().interrupt();
			throw new AiModelConnectionException("同步火山方舟 AFP 用量被中断，请稍后重试。", exception);
		}
	}

	VolcengineAfpUsageSnapshot parseVolcengineAfpUsageResponse(int statusCode, String rawBody) {
		JsonNode root;
		try {
			root = objectMapper.readTree(rawBody == null ? "" : rawBody);
		}
		catch (JacksonException exception) {
			throw new AiModelConnectionException("火山引擎 GetAFPUsage 返回了无法解析的响应（HTTP " + statusCode + "）。", exception);
		}

		var errorNode = root.path("ResponseMetadata").path("Error");
		if (!errorNode.isMissingNode() && !errorNode.isNull()) {
			var code = errorNode.path("Code").asString("");
			var message = errorNode.path("Message").asString("");
			throw new AiModelConnectionException(formatVolcengineError(code, message, statusCode));
		}
		if (statusCode < 200 || statusCode >= 300) {
			throw new AiModelConnectionException("火山引擎 GetAFPUsage 返回异常状态（HTTP " + statusCode + "），请检查 AK/SK 与方舟权限。");
		}

		var result = root.path("Result");
		var planType = firstNonBlankText(result, "PlanType", "planType", "Edition", "edition");
		var fiveHour = result.path("AFPFiveHour");
		var weekly = result.path("AFPWeekly");
		var monthly = result.path("AFPMonthly");
		return new VolcengineAfpUsageSnapshot(
				planType,
				readDoubleField(fiveHour, "Used", "used"),
				readDoubleField(fiveHour, "Quota", "quota"),
				readDoubleField(weekly, "Used", "used"),
				readDoubleField(weekly, "Quota", "quota"),
				readDoubleField(monthly, "Used", "used"),
				readDoubleField(monthly, "Quota", "quota"),
				clock.instant());
	}

	private static Double readDoubleField(JsonNode node, String... fields) {
		if (node == null || !node.isObject()) {
			return null;
		}
		for (String field : fields) {
			var child = node.path(field);
			if (child.isNumber()) {
				return child.doubleValue();
			}
			if (child.isString() && StringUtils.hasText(child.asString(""))) {
				try {
					return Double.parseDouble(child.asString("").strip());
				}
				catch (NumberFormatException ignored) {
					// try next candidate
				}
			}
		}
		return null;
	}

	List<String> parseVolcengineModelsResponse(int statusCode, String rawBody) {
		JsonNode root;
		try {
			root = objectMapper.readTree(rawBody == null ? "" : rawBody);
		}
		catch (JacksonException exception) {
			throw new AiModelConnectionException("火山引擎控制面返回了无法解析的响应（HTTP " + statusCode + "）。", exception);
		}

		var errorNode = root.path("ResponseMetadata").path("Error");
		if (!errorNode.isMissingNode() && !errorNode.isNull()) {
			var code = errorNode.path("Code").asString("");
			var message = errorNode.path("Message").asString("");
			throw new AiModelConnectionException(formatVolcengineError(code, message, statusCode));
		}
		if (statusCode < 200 || statusCode >= 300) {
			throw new AiModelConnectionException("火山引擎控制面返回异常状态（HTTP " + statusCode + "），请检查 AK/SK 与方舟权限。");
		}

		var resultNode = root.path("Result");
		var candidates = findModelArrayNode(resultNode);
		var models = new LinkedHashSet<String>();
		if (candidates != null && candidates.isArray()) {
			for (JsonNode item : candidates) {
				if (item.isString()) {
					var id = item.asString("").trim();
					if (!id.isEmpty()) {
						models.add(id);
					}
					continue;
				}
				if (isInactiveModel(item)) {
					continue;
				}
				var modelId = firstNonBlankText(item, "ModelID", "ModelId", "modelId", "model_id", "ModelName", "Name", "Id", "id");
				if (StringUtils.hasText(modelId)) {
					models.add(modelId.strip());
				}
			}
		}
		return List.copyOf(models);
	}

	List<String> parseOpenAiModelsResponse(String rawBody) {
		JsonNode root;
		try {
			root = objectMapper.readTree(rawBody == null ? "" : rawBody);
		}
		catch (JacksonException exception) {
			throw new AiModelConnectionException("模型列表接口返回了无法解析的 JSON。", exception);
		}
		var dataNode = root.path("data");
		var models = new LinkedHashSet<String>();
		if (dataNode.isArray()) {
			for (JsonNode item : dataNode) {
				var id = firstNonBlankText(item, "id", "model", "name");
				if (StringUtils.hasText(id)) {
					models.add(id.strip());
				}
			}
		}
		return List.copyOf(models);
	}

	static String resolveVolcengineRegion(String baseUrl) {
		if (!StringUtils.hasText(baseUrl)) {
			return DEFAULT_VOLCENGINE_REGION;
		}
		try {
			var host = URI.create(baseUrl.strip()).getHost();
			if (host != null) {
				var matcher = ARK_REGION_HOST_PATTERN.matcher(host);
				if (matcher.matches()) {
					return matcher.group(1).toLowerCase();
				}
			}
		}
		catch (IllegalArgumentException ignored) {
			// Fall back to default region
		}
		return DEFAULT_VOLCENGINE_REGION;
	}

	private static JsonNode findModelArrayNode(JsonNode resultNode) {
		if (resultNode == null || resultNode.isMissingNode() || resultNode.isNull()) {
			return null;
		}
		if (resultNode.isArray()) {
			return resultNode;
		}
		for (var field : List.of("Datas", "Items", "Models", "List", "Data")) {
			var candidate = resultNode.path(field);
			if (candidate.isArray()) {
				return candidate;
			}
		}
		return null;
	}

	private static boolean isInactiveModel(JsonNode node) {
		var status = firstNonBlankText(node, "Status", "status");
		if (!StringUtils.hasText(status)) {
			return false;
		}
		var normalized = status.strip().toLowerCase();
		return normalized.equals("offline")
				|| normalized.equals("disabled")
				|| normalized.equals("retired")
				|| normalized.equals("deprecated")
				|| normalized.equals("inactive");
	}

	private static String firstNonBlankText(JsonNode node, String... fields) {
		if (node == null || !node.isObject()) {
			return null;
		}
		for (String field : fields) {
			var child = node.path(field);
			if (child.isString() && StringUtils.hasText(child.asString(""))) {
				return child.asString("");
			}
		}
		return null;
	}

	private static String formatVolcengineError(String code, String message, int statusCode) {
		if ("InvalidAccessKey".equalsIgnoreCase(code) || "SignatureDoesNotMatch".equalsIgnoreCase(code)) {
			return "火山引擎 AK/SK 鉴权失败（" + code + "），请检查 AccessKey ID 与 SecretAccessKey 是否填写正确。";
		}
		if ("AccessDenied".equalsIgnoreCase(code) || "Forbidden".equalsIgnoreCase(code)) {
			return "当前火山引擎 AK/SK 缺少方舟只读/管控权限（" + code + "），请在火山 IAM 授予 ArkReadOnlyAccess 或 ArkFullAccess。";
		}
		var detail = StringUtils.hasText(message) ? message : ("HTTP " + statusCode);
		return StringUtils.hasText(code)
				? "同步火山方舟模型列表失败（" + code + "）：" + detail
				: "同步火山方舟模型列表失败：" + detail;
	}
}
