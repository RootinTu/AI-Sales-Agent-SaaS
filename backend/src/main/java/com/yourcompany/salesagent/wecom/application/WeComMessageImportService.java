package com.yourcompany.salesagent.wecom.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import com.yourcompany.salesagent.auth.security.AuthPrincipal;
import com.yourcompany.salesagent.knowledge.api.KnowledgeDocumentRequest;
import com.yourcompany.salesagent.knowledge.application.KnowledgeService;
import com.yourcompany.salesagent.lead.application.LeadService;
import com.yourcompany.salesagent.wecom.infrastructure.WeComBotConfigRow;
import com.yourcompany.salesagent.wecom.infrastructure.WeComBotMapper;
import com.yourcompany.salesagent.wecom.infrastructure.WeComFileDownloader;
import com.yourcompany.salesagent.wecom.infrastructure.WeComMemberBindingRow;

import tools.jackson.databind.JsonNode;

/**
 * 处理企业微信智能机器人长连接回调消息：
 * 用户主动发送 .csv/.xlsx 自动导入线索池，发送 .pdf/.docx/.txt/.md 自动入库企业知识库。
 */
@Service
public class WeComMessageImportService implements WeComMessageHandler {

	private static final Logger log = LoggerFactory.getLogger(WeComMessageImportService.class);
	private static final Duration VISIBILITY_OVERRIDE_TTL = Duration.ofMinutes(3);
	private static final Set<String> WRITER_ROLES = Set.of("OWNER", "ADMIN", "MANAGER", "SALES");
	private static final Set<String> LEAD_EXTENSIONS = Set.of(".csv", ".xlsx");
	private static final Set<String> KNOWLEDGE_EXTENSIONS = Set.of(".pdf", ".docx", ".txt", ".md", ".markdown");

	private final WeComBotMapper mapper;
	private final WeComFileDownloader downloader;
	private final LeadService leadService;
	private final KnowledgeService knowledgeService;
	private final Clock clock;
	private final ConcurrentHashMap<String, VisibilityOverride> visibilityOverrides = new ConcurrentHashMap<>();

	public WeComMessageImportService(
			WeComBotMapper mapper,
			WeComFileDownloader downloader,
			LeadService leadService,
			KnowledgeService knowledgeService,
			Clock clock) {
		this.mapper = mapper;
		this.downloader = downloader;
		this.leadService = leadService;
		this.knowledgeService = knowledgeService;
		this.clock = clock;
	}

	@Override
	public void handleCallback(UUID organizationId, String reqId, JsonNode body, WeComReplySender replySender) {
		if (body == null || body.isMissingNode()) {
			return;
		}
		var msgType = body.path("msgtype").asText("");
		var fromUserId = body.path("from").path("userid").asText("").strip();
		var chatId = resolveChatId(body, fromUserId);
		var msgId = body.path("msgid").asText("");
		if (!StringUtils.hasText(msgId)) {
			msgId = reqId;
		}
		var streamId = "stream_" + UUID.randomUUID();
		var config = mapper.selectConfig(organizationId);
		if (config == null || !config.isEnabled()) {
			return;
		}
		mapper.touchLastMessageAt(organizationId, clock.instant());

		if ("text".equalsIgnoreCase(msgType)) {
			handleTextCommand(organizationId, reqId, chatId, streamId, fromUserId, body.path("text").path("content").asText(""), config, replySender);
			return;
		}

		var filePayload = extractFilePayload(msgType, body);
		if (filePayload != null) {
			handleFileMessage(organizationId, reqId, chatId, streamId, msgId, fromUserId, filePayload, config, replySender);
			return;
		}

		replySender.replyStream(reqId, chatId, streamId,
				"当前仅支持直接发送文件导入：\n"
						+ "- **线索表格**：`.csv`、`.xlsx`\n"
						+ "- **企业知识库文档**：`.pdf`、`.docx`、`.txt`、`.md`\n\n"
						+ "发送 `帮助` 可查看使用说明。",
				true);
	}

	private void handleTextCommand(
			UUID organizationId,
			String reqId,
			String chatId,
			String streamId,
			String wecomUserId,
			String rawContent,
			WeComBotConfigRow config,
			WeComReplySender replySender) {
		var text = stripAtMention(rawContent).strip();
		var binding = resolveBinding(organizationId, wecomUserId);
		if (binding == null) {
			replySender.replyStream(reqId, chatId, streamId, unboundGuide(wecomUserId), true);
			return;
		}
		var lower = text.toLowerCase(Locale.ROOT);
		if (lower.equals("私有") || lower.equals("个人私有") || lower.equals("/private")) {
			visibilityOverrides.put(overrideKey(organizationId, wecomUserId),
					new VisibilityOverride("PRIVATE", clock.instant().plus(VISIBILITY_OVERRIDE_TTL)));
			replySender.replyStream(reqId, chatId, streamId,
					"已设置：接下来 **3 分钟内** 你发送的下一份知识库文档将导入为 **个人私有**（仅你本人可见）。请直接发送文件。",
					true);
			return;
		}
		if (lower.equals("团队") || lower.equals("团队共享") || lower.equals("/team")) {
			visibilityOverrides.put(overrideKey(organizationId, wecomUserId),
					new VisibilityOverride("TEAM", clock.instant().plus(VISIBILITY_OVERRIDE_TTL)));
			replySender.replyStream(reqId, chatId, streamId,
					"已设置：接下来 **3 分钟内** 你发送的下一份知识库文档将导入为 **团队共享**。请直接发送文件。",
					true);
			return;
		}
		var defaultVis = "PRIVATE".equals(config.getDefaultKnowledgeVisibility()) ? "个人私有" : "团队共享";
		replySender.replyStream(reqId, chatId, streamId,
				"你好，**" + binding.displayName() + "**（工作区：" + binding.organizationName() + "）。\n\n"
						+ "直接把文件发给我即可自动导入：\n"
						+ "1. **导入线索池**：发送 `.csv` 或 `.xlsx`（需包含「企业名称」和「联系人」列）" + (config.isAutoImportLeads() ? "" : "（当前已关闭）") + "\n"
						+ "2. **导入企业知识库**：发送 `.pdf`、`.docx`、`.txt` 或 `.md`（默认" + defaultVis + "）" + (config.isAutoImportKnowledge() ? "" : "（当前已关闭）") + "\n\n"
						+ "发文档前先回复 `私有` 或 `团队`，可临时切换下一份文档的可见范围。",
				true);
	}

	private void handleFileMessage(
			UUID organizationId,
			String reqId,
			String chatId,
			String streamId,
			String msgId,
			String wecomUserId,
			FilePayload payload,
			WeComBotConfigRow config,
			WeComReplySender replySender) {
		var binding = resolveBinding(organizationId, wecomUserId);
		if (binding == null) {
			replySender.replyStream(reqId, chatId, streamId, unboundGuide(wecomUserId), true);
			return;
		}
		if (!"ACTIVE".equals(binding.status())) {
			replySender.replyStream(reqId, chatId, streamId, "你的系统账号当前未处于正常启用状态，无法执行导入。", true);
			return;
		}
		if (!WRITER_ROLES.contains(binding.role())) {
			replySender.replyStream(reqId, chatId, streamId, "你的角色为只读成员（" + binding.role() + "），无权导入线索或知识库资料。", true);
			return;
		}

		// 若混排文本带了 "私有" / "团队"，优先作为本次可见性覆盖
		String inlineVisibility = detectInlineVisibility(payload.caption());

		var logId = UUID.randomUUID();
		var initialName = StringUtils.hasText(payload.filename()) ? payload.filename() : "企微上传文件";
		int inserted = mapper.insertImportLogIfAbsent(
				logId, organizationId, binding.memberId(), wecomUserId, msgId,
				"KNOWLEDGE", truncate(initialName, 255), "PROCESSING", "正在下载并解析文件", clock.instant());
		if (inserted == 0) {
			log.info("跳过重复的企微文件消息 org={} msgId={}", organizationId, msgId);
			return;
		}

		replySender.replyStream(reqId, chatId, streamId, "已收到文件，正在下载并解析，请稍候…", false);

		String finalType = "KNOWLEDGE";
		String resolvedFilename = initialName;
		try {
			var downloaded = downloader.download(payload.url(), payload.aesKey(), payload.filename());
			resolvedFilename = downloaded.filename();
			var ext = extensionOf(resolvedFilename);
			var actor = toPrincipal(binding);

			if (LEAD_EXTENSIONS.contains(ext)) {
				finalType = "LEAD";
				if (!config.isAutoImportLeads()) {
					var msg = "管理员已关闭企业微信自动导入线索功能，请联系管理员在设置页开启。";
					mapper.updateImportLog(organizationId, logId, finalType, resolvedFilename, "FAILED", msg);
					replySender.replyStream(reqId, chatId, streamId, msg, true);
					return;
				}
				replySender.replyStream(reqId, chatId, streamId,
						"已接收线索表格 **" + resolvedFilename + "**，正在校验并写入线索池…", false);
				var result = leadService.importLeadsFromFile(actor, resolvedFilename, downloaded.bytes());
				var summary = buildLeadSummary(resolvedFilename, result.total(), result.created(), result.skipped(), result.errors());
				mapper.updateImportLog(organizationId, logId, finalType, resolvedFilename,
						result.created() > 0 ? "SUCCEEDED" : "FAILED",
						truncate(String.format("共 %d 条，成功 %d 条，跳过 %d 条", result.total(), result.created(), result.skipped()), 480));
				replySender.replyStream(reqId, chatId, streamId, summary, true);
				return;
			}

			if (KNOWLEDGE_EXTENSIONS.contains(ext)) {
				finalType = "KNOWLEDGE";
				if (!config.isAutoImportKnowledge()) {
					var msg = "管理员已关闭企业微信自动导入知识库功能，请联系管理员在设置页开启。";
					mapper.updateImportLog(organizationId, logId, finalType, resolvedFilename, "FAILED", msg);
					replySender.replyStream(reqId, chatId, streamId, msg, true);
					return;
				}
				var visibility = resolveVisibility(organizationId, wecomUserId, inlineVisibility, config.getDefaultKnowledgeVisibility());
				var category = inferCategory(resolvedFilename, config.getDefaultKnowledgeCategory());
				var title = stripExtension(resolvedFilename);
				replySender.replyStream(reqId, chatId, streamId,
						"已接收文档 **" + resolvedFilename + "**，正在切片并建立知识库向量索引…", false);
				var doc = knowledgeService.uploadBytes(
						actor,
						new KnowledgeDocumentRequest(title, category, visibility, null),
						resolvedFilename,
						downloaded.contentType(),
						downloaded.bytes());
				if ("READY".equals(doc.status())) {
					var visLabel = "PRIVATE".equals(doc.visibility()) ? "个人私有" : "团队共享";
					var brief = String.format("已入库（%s · %d 个片段 · %d 字）", visLabel, doc.chunkCount(), doc.characterCount());
					mapper.updateImportLog(organizationId, logId, finalType, resolvedFilename, "SUCCEEDED", truncate(brief, 480));
					replySender.replyStream(reqId, chatId, streamId,
							"**知识库导入成功**\n"
									+ "- 文档标题：" + doc.title() + "\n"
									+ "- 分类 / 可见性：" + categoryLabel(doc.category()) + " / " + visLabel + "\n"
									+ "- 解析结果：" + doc.chunkCount() + " 个片段，" + doc.characterCount() + " 字符\n\n"
									+ "现在可以在「企业知识库」或 AI 助手中直接检索提问。",
							true);
				}
				else {
					var reason = StringUtils.hasText(doc.errorMessage()) ? doc.errorMessage() : "文档解析未成功，请到知识库页查看详情";
					mapper.updateImportLog(organizationId, logId, finalType, resolvedFilename, "FAILED", truncate(reason, 480));
					replySender.replyStream(reqId, chatId, streamId,
							"**文档已上传但解析失败**\n- 文件：" + resolvedFilename + "\n- 原因：" + reason, true);
				}
				return;
			}

			var unsupported = "暂不支持导入 **" + resolvedFilename + "**。\n\n"
					+ "目前支持直接发送以下格式：\n"
					+ "- **线索池**：`.csv`、`.xlsx`\n"
					+ "- **企业知识库**：`.pdf`、`.docx`、`.txt`、`.md`";
			mapper.updateImportLog(organizationId, logId, finalType, resolvedFilename, "FAILED", "不支持的文件格式：" + ext);
			replySender.replyStream(reqId, chatId, streamId, unsupported, true);
		}
		catch (RuntimeException exception) {
			var message = StringUtils.hasText(exception.getMessage()) ? exception.getMessage() : "导入过程中出现异常，请稍后重试";
			log.warn("企微文件导入失败 org={} user={} file={}: {}", organizationId, wecomUserId, resolvedFilename, message);
			mapper.updateImportLog(organizationId, logId, finalType, resolvedFilename, "FAILED", truncate(message, 480));
			replySender.replyStream(reqId, chatId, streamId,
					"**导入失败**\n- 文件：" + resolvedFilename + "\n- 原因：" + message, true);
		}
	}

	private WeComMemberBindingRow resolveBinding(UUID organizationId, String wecomUserId) {
		if (!StringUtils.hasText(wecomUserId)) {
			return null;
		}
		return mapper.selectMemberByWeComUserId(organizationId, wecomUserId);
	}

	private String resolveVisibility(UUID organizationId, String wecomUserId, String inlineVisibility, String defaultVisibility) {
		if (StringUtils.hasText(inlineVisibility)) {
			return inlineVisibility;
		}
		var key = overrideKey(organizationId, wecomUserId);
		var override = visibilityOverrides.remove(key);
		if (override != null && override.expiresAt().isAfter(clock.instant())) {
			return override.visibility();
		}
		return "PRIVATE".equals(defaultVisibility) ? "PRIVATE" : "TEAM";
	}

	private static String detectInlineVisibility(String caption) {
		if (!StringUtils.hasText(caption)) {
			return null;
		}
		var text = caption.strip();
		if (text.contains("私有") || text.toLowerCase(Locale.ROOT).contains("private")) {
			return "PRIVATE";
		}
		if (text.contains("团队") || text.contains("共享") || text.toLowerCase(Locale.ROOT).contains("team")) {
			return "TEAM";
		}
		return null;
	}

	static String inferCategory(String filename, String fallbackCategory) {
		var name = filename == null ? "" : filename.toLowerCase(Locale.ROOT);
		if (name.contains("报价") || name.contains("价格") || name.contains("折扣") || name.contains("pricing") || name.contains("quote")) {
			return "PRICING";
		}
		if (name.contains("案例") || name.contains("客户") || name.contains("case")) {
			return "CASE_STUDY";
		}
		if (name.contains("政策") || name.contains("制度") || name.contains("合规") || name.contains("安全") || name.contains("policy")) {
			return "POLICY";
		}
		if (name.contains("话术") || name.contains("手册") || name.contains("指南") || name.contains("实施") || name.contains("playbook")) {
			return "PLAYBOOK";
		}
		if (name.contains("产品") || name.contains("白皮书") || name.contains("方案") || name.contains("介绍") || name.contains("product")) {
			return "PRODUCT";
		}
		return StringUtils.hasText(fallbackCategory) ? fallbackCategory : "OTHER";
	}

	private static String categoryLabel(String category) {
		return switch (category) {
			case "PRODUCT" -> "产品资料";
			case "PRICING" -> "价格与报价";
			case "PLAYBOOK" -> "销售方法";
			case "CASE_STUDY" -> "客户案例";
			case "POLICY" -> "制度与合规";
			default -> "其他资料";
		};
	}

	private static String buildLeadSummary(String filename, int total, int created, int skipped, List<String> errors) {
		var sb = new StringBuilder();
		sb.append("**线索导入完成**\n")
				.append("- 文件：").append(filename).append('\n')
				.append("- 总行数：").append(total)
				.append(" · 成功：**").append(created).append("** 条 · 跳过：").append(skipped).append(" 条");
		if (errors != null && !errors.isEmpty()) {
			sb.append("\n\n**跳过明细（前 ").append(Math.min(5, errors.size())).append(" 条）**：\n");
			for (int i = 0; i < Math.min(5, errors.size()); i++) {
				sb.append("- ").append(errors.get(i)).append('\n');
			}
			if (errors.size() > 5) {
				sb.append("- 其余 ").append(errors.size() - 5).append(" 条略");
			}
		}
		return sb.toString().stripTrailing();
	}

	private static String unboundGuide(String wecomUserId) {
		return "当前企微账号尚未绑定到工作台成员，无法自动导入。\n\n"
				+ "- 你的企微 UserID：`" + (StringUtils.hasText(wecomUserId) ? wecomUserId : "未知") + "`\n"
				+ "- 请联系管理员在工作台「成员管理 → 管理成员 → 企业微信账号绑定」中填入上述 UserID，绑定后即可直接发文件导入线索或知识库。";
	}

	private static FilePayload extractFilePayload(String msgType, JsonNode body) {
		if ("file".equalsIgnoreCase(msgType)) {
			var file = body.path("file");
			var url = file.path("url").asText("");
			if (StringUtils.hasText(url)) {
				return new FilePayload(url, file.path("aeskey").asText(""), file.path("name").asText(""), null);
			}
		}
		if ("mixed".equalsIgnoreCase(msgType)) {
			var items = body.path("mixed").path("msg_item");
			if (!items.isArray()) {
				items = body.path("mixed").path("item");
			}
			if (items.isArray()) {
				var captions = new ArrayList<String>();
				FilePayload found = null;
				for (var item : items) {
					var subType = item.path("msgtype").asText("");
					if ("text".equalsIgnoreCase(subType)) {
						var content = item.path("text").path("content").asText("");
						if (StringUtils.hasText(content)) {
							captions.add(content);
						}
					}
					else if ("file".equalsIgnoreCase(subType) && found == null) {
						var file = item.path("file");
						var url = file.path("url").asText("");
						if (StringUtils.hasText(url)) {
							found = new FilePayload(url, file.path("aeskey").asText(""), file.path("name").asText(""), null);
						}
					}
				}
				if (found != null) {
					return new FilePayload(found.url(), found.aesKey(), found.filename(), String.join(" ", captions));
				}
			}
		}
		return null;
	}

	private static String resolveChatId(JsonNode body, String fallbackUserId) {
		var chatId = body.path("chatid").asText("").strip();
		return StringUtils.hasText(chatId) ? chatId : fallbackUserId;
	}

	private static String stripAtMention(String content) {
		if (!StringUtils.hasText(content)) {
			return "";
		}
		return content.replaceAll("^@\\S+\\s*", "").strip();
	}

	private static String extensionOf(String filename) {
		if (!StringUtils.hasText(filename)) {
			return "";
		}
		int dot = filename.lastIndexOf('.');
		return dot >= 0 ? filename.substring(dot).toLowerCase(Locale.ROOT) : "";
	}

	private static String stripExtension(String filename) {
		if (!StringUtils.hasText(filename)) {
			return "企微导入文档";
		}
		int dot = filename.lastIndexOf('.');
		var base = dot > 0 ? filename.substring(0, dot) : filename;
		return base.length() > 255 ? base.substring(0, 255) : base;
	}

	private static String overrideKey(UUID organizationId, String wecomUserId) {
		return organizationId + ":" + wecomUserId;
	}

	private static String truncate(String value, int maxLength) {
		if (value == null || value.length() <= maxLength) {
			return value;
		}
		return value.substring(0, maxLength);
	}

	private AuthPrincipal toPrincipal(WeComMemberBindingRow binding) {
		return new AuthPrincipal(
				UUID.randomUUID(),
				binding.userId(),
				binding.organizationId(),
				binding.memberId(),
				binding.email(),
				binding.displayName(),
				binding.organizationName(),
				binding.role(),
				clock.instant().plusSeconds(3600));
	}

	private record FilePayload(String url, String aesKey, String filename, String caption) {
	}

	private record VisibilityOverride(String visibility, Instant expiresAt) {
	}
}
