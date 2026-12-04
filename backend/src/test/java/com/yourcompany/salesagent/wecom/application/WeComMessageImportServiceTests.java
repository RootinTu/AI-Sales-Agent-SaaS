package com.yourcompany.salesagent.wecom.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.yourcompany.salesagent.knowledge.api.KnowledgeDocumentRequest;
import com.yourcompany.salesagent.knowledge.api.KnowledgeDocumentResponse;
import com.yourcompany.salesagent.knowledge.application.KnowledgeService;
import com.yourcompany.salesagent.lead.api.LeadImportResponse;
import com.yourcompany.salesagent.lead.application.LeadService;
import com.yourcompany.salesagent.wecom.infrastructure.WeComBotConfigRow;
import com.yourcompany.salesagent.wecom.infrastructure.WeComBotMapper;
import com.yourcompany.salesagent.wecom.infrastructure.WeComFileDownloader;
import com.yourcompany.salesagent.wecom.infrastructure.WeComMemberBindingRow;

import tools.jackson.databind.ObjectMapper;

class WeComMessageImportServiceTests {

	private static final UUID ORG_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");
	private static final UUID MEMBER_ID = UUID.fromString("00000000-0000-0000-0000-000000000010");
	private static final UUID USER_ID = UUID.fromString("00000000-0000-0000-0000-000000000020");

	private WeComBotMapper mapper;
	private WeComFileDownloader downloader;
	private LeadService leadService;
	private KnowledgeService knowledgeService;
	private WeComMessageImportService service;
	private ObjectMapper objectMapper;
	private WeComBotConfigRow enabledConfig;

	@BeforeEach
	void setUp() {
		mapper = mock(WeComBotMapper.class);
		downloader = mock(WeComFileDownloader.class);
		leadService = mock(LeadService.class);
		knowledgeService = mock(KnowledgeService.class);
		objectMapper = new ObjectMapper();
		service = new WeComMessageImportService(
				mapper, downloader, leadService, knowledgeService,
				Clock.fixed(Instant.parse("2026-12-04T03:00:00Z"), ZoneOffset.UTC));

		enabledConfig = new WeComBotConfigRow();
		enabledConfig.setOrganizationId(ORG_ID);
		enabledConfig.setBotId("aib-test");
		enabledConfig.setEnabled(true);
		enabledConfig.setAutoImportLeads(true);
		enabledConfig.setAutoImportKnowledge(true);
		enabledConfig.setDefaultKnowledgeCategory("OTHER");
		enabledConfig.setDefaultKnowledgeVisibility("TEAM");
		when(mapper.selectConfig(ORG_ID)).thenReturn(enabledConfig);
	}

	@Test
	void repliesWithUserIdGuideWhenMemberIsNotBound() {
		var replies = new ArrayList<String>();
		WeComReplySender sender = (reqId, chatId, streamId, content, finish) -> replies.add(content);
		var body = objectMapper.readTree("""
				{
				  "msgid": "msg-1",
				  "msgtype": "text",
				  "from": { "userid": "zhangsan_wecom" },
				  "text": { "content": "你好" }
				}
				""");

		service.handleCallback(ORG_ID, "req-1", body, sender);

		assertThat(replies).hasSize(1);
		assertThat(replies.get(0)).contains("zhangsan_wecom").contains("成员管理");
	}

	@Test
	void rejectsViewerUploadingFile() {
		when(mapper.selectMemberByWeComUserId(ORG_ID, "viewer_01")).thenReturn(
				new WeComMemberBindingRow(ORG_ID, "演示团队", MEMBER_ID, USER_ID, "v@demo.local", "只读同学", "VIEWER", "ACTIVE", "viewer_01"));
		var replies = new ArrayList<String>();
		WeComReplySender sender = (reqId, chatId, streamId, content, finish) -> replies.add(content);
		var body = objectMapper.readTree("""
				{
				  "msgid": "msg-viewer",
				  "msgtype": "file",
				  "from": { "userid": "viewer_01" },
				  "file": { "url": "https://wecom.local/f", "aeskey": "abc" }
				}
				""");

		service.handleCallback(ORG_ID, "req-v", body, sender);

		assertThat(replies).hasSize(1);
		assertThat(replies.get(0)).contains("只读成员");
		verify(downloader, never()).download(any(), any(), any());
	}

	@Test
	void routesCsvAndXlsxFilesToLeadImportService() {
		when(mapper.selectMemberByWeComUserId(ORG_ID, "sales_01")).thenReturn(
				new WeComMemberBindingRow(ORG_ID, "演示团队", MEMBER_ID, USER_ID, "s@demo.local", "陈默", "SALES", "ACTIVE", "sales_01"));
		when(mapper.insertImportLogIfAbsent(any(), eq(ORG_ID), eq(MEMBER_ID), eq("sales_01"), eq("msg-lead-1"), any(), any(), any(), any(), any()))
				.thenReturn(1);
		var xlsxBytes = "dummy".getBytes(StandardCharsets.UTF_8);
		when(downloader.download("https://wecom.local/lead", "aes123", ""))
				.thenReturn(new WeComFileDownloader.DownloadedWeComFile("12月线索.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", xlsxBytes));
		when(leadService.importLeadsFromFile(any(), eq("12月线索.xlsx"), eq(xlsxBytes)))
				.thenReturn(new LeadImportResponse(10, 8, 2, List.of("第 3 行：重复企业")));

		var replies = new ArrayList<String>();
		WeComReplySender sender = (reqId, chatId, streamId, content, finish) -> {
			if (finish) replies.add(content);
		};
		var body = objectMapper.readTree("""
				{
				  "msgid": "msg-lead-1",
				  "msgtype": "file",
				  "from": { "userid": "sales_01" },
				  "file": { "url": "https://wecom.local/lead", "aeskey": "aes123" }
				}
				""");

		service.handleCallback(ORG_ID, "req-lead", body, sender);

		assertThat(replies).hasSize(1);
		assertThat(replies.get(0)).contains("线索导入完成").contains("成功：**8**").contains("第 3 行");
	}

	@Test
	void respectsTemporaryPrivateCommandAndInfersCategoryForKnowledgeDocument() {
		when(mapper.selectMemberByWeComUserId(ORG_ID, "sales_01")).thenReturn(
				new WeComMemberBindingRow(ORG_ID, "演示团队", MEMBER_ID, USER_ID, "s@demo.local", "陈默", "SALES", "ACTIVE", "sales_01"));
		when(mapper.insertImportLogIfAbsent(any(), eq(ORG_ID), eq(MEMBER_ID), eq("sales_01"), eq("msg-doc-1"), any(), any(), any(), any(), any()))
				.thenReturn(1);
		var pdfBytes = "%PDF-1.4".getBytes(StandardCharsets.UTF_8);
		when(downloader.download("https://wecom.local/doc", "aes456", ""))
				.thenReturn(new WeComFileDownloader.DownloadedWeComFile("2026产品报价与折扣.pdf", "application/pdf", pdfBytes));
		when(knowledgeService.uploadBytes(any(), any(), eq("2026产品报价与折扣.pdf"), eq("application/pdf"), eq(pdfBytes)))
				.thenReturn(new KnowledgeDocumentResponse(
						UUID.randomUUID(), "2026产品报价与折扣", "PRICING", "PRIVATE", "READY", true,
						12, 12, "qwen3.7-text-embedding-flash", 5400, null, 1L, 0L,
						"2026产品报价与折扣.pdf", 8L, "陈默", Instant.now(), Instant.now(), true));

		var finalReplies = new ArrayList<String>();
		WeComReplySender sender = (reqId, chatId, streamId, content, finish) -> {
			if (finish) finalReplies.add(content);
		};

		service.handleCallback(ORG_ID, "req-text", objectMapper.readTree("""
				{
				  "msgid": "msg-text-1",
				  "msgtype": "text",
				  "from": { "userid": "sales_01" },
				  "text": { "content": "私有" }
				}
				"""), sender);

		service.handleCallback(ORG_ID, "req-doc", objectMapper.readTree("""
				{
				  "msgid": "msg-doc-1",
				  "msgtype": "file",
				  "from": { "userid": "sales_01" },
				  "file": { "url": "https://wecom.local/doc", "aeskey": "aes456" }
				}
				"""), sender);

		var reqCaptor = ArgumentCaptor.forClass(KnowledgeDocumentRequest.class);
		verify(knowledgeService).uploadBytes(any(), reqCaptor.capture(), eq("2026产品报价与折扣.pdf"), eq("application/pdf"), eq(pdfBytes));
		assertThat(reqCaptor.getValue().visibility()).isEqualTo("PRIVATE");
		assertThat(reqCaptor.getValue().category()).isEqualTo("PRICING");
		assertThat(finalReplies).hasSize(2);
		assertThat(finalReplies.get(1)).contains("知识库导入成功").contains("个人私有").contains("12 个片段");
	}
}
