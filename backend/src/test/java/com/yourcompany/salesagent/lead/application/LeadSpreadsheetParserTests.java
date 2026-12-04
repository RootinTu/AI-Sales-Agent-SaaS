package com.yourcompany.salesagent.lead.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.Test;

class LeadSpreadsheetParserTests {

	@Test
	void parsesUtf8BomAndGb18030CsvAndCollectsInvalidRows() {
		var utf8Csv = "\uFEFF企业名称,联系人,邮箱,电话,评分\n和成科技,李春和,li@example.com,13800001111,88\n,缺少企业,bad,123,200\n";
		var parsed = LeadSpreadsheetParser.parse("leads.csv", utf8Csv.getBytes(StandardCharsets.UTF_8));
		assertThat(parsed.totalRows()).isEqualTo(2);
		assertThat(parsed.rows()).hasSize(1);
		assertThat(parsed.rows().get(0).request().company()).isEqualTo("和成科技");
		assertThat(parsed.rows().get(0).request().score()).isEqualTo(88);
		assertThat(parsed.parseErrors()).hasSize(1);
		assertThat(parsed.parseErrors().get(0)).contains("第 3 行");

		var gbkCsv = "企业名称,联系人,行业\n恒川智造,周启明,机械制造\n".getBytes(Charset.forName("GB18030"));
		var parsedGbk = LeadSpreadsheetParser.parse("gbk.csv", gbkCsv);
		assertThat(parsedGbk.rows()).hasSize(1);
		assertThat(parsedGbk.rows().get(0).request().company()).isEqualTo("恒川智造");
	}

	@Test
	void parsesXlsxWithSharedStringsSparseColumnsAndScientificPhoneNumber() throws IOException {
		var sharedStringsXml = """
				<?xml version="1.0" encoding="UTF-8"?>
				<sst xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
				  <si><t>企业名称</t></si>
				  <si><t>联系人</t></si>
				  <si><t>行业</t></si>
				  <si><t>手机号</t></si>
				  <si><t>评分</t></si>
				  <si><r><t>云岚</t></r><r><t>科技</t></r></si>
				  <si><t>林婉清</t></si>
				</sst>
				""";
		var sheetXml = """
				<?xml version="1.0" encoding="UTF-8"?>
				<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
				  <sheetData>
				    <row r="1">
				      <c r="A1" t="s"><v>0</v></c>
				      <c r="B1" t="s"><v>1</v></c>
				      <c r="C1" t="s"><v>2</v></c>
				      <c r="D1" t="s"><v>3</v></c>
				      <c r="E1" t="s"><v>4</v></c>
				    </row>
				    <row r="2">
				      <c r="A2" t="s"><v>5</v></c>
				      <c r="B2" t="s"><v>6</v></c>
				      <c r="D2"><v>1.3800000001E10</v></c>
				      <c r="E2"><v>92.0</v></c>
				    </row>
				  </sheetData>
				</worksheet>
				""";
		var xlsxBytes = buildMinimalXlsx(sharedStringsXml, sheetXml);

		var parsed = LeadSpreadsheetParser.parse("客户线索.xlsx", xlsxBytes);
		assertThat(parsed.totalRows()).isEqualTo(1);
		assertThat(parsed.parseErrors()).isEmpty();
		var lead = parsed.rows().get(0).request();
		assertThat(lead.company()).isEqualTo("云岚科技");
		assertThat(lead.contactName()).isEqualTo("林婉清");
		assertThat(lead.industry()).isNull();
		assertThat(lead.contactPhone()).isEqualTo("13800000001");
		assertThat(lead.score()).isEqualTo(92);
	}

	@Test
	void rejectsUnsupportedExtensionOrMissingRequiredHeaders() {
		assertThatThrownBy(() -> LeadSpreadsheetParser.parse("notes.txt", "hello".getBytes(StandardCharsets.UTF_8)))
				.isInstanceOf(LeadWorkflowException.class);
		assertThatThrownBy(() -> LeadSpreadsheetParser.parse("bad.csv", "名称,备注\n测试,无\n".getBytes(StandardCharsets.UTF_8)))
				.isInstanceOf(LeadWorkflowException.class)
				.hasMessageContaining("企业名称");
	}

	private static byte[] buildMinimalXlsx(String sharedStringsXml, String sheetXml) throws IOException {
		var out = new ByteArrayOutputStream();
		try (var zip = new ZipOutputStream(out)) {
			zip.putNextEntry(new ZipEntry("xl/sharedStrings.xml"));
			zip.write(sharedStringsXml.getBytes(StandardCharsets.UTF_8));
			zip.closeEntry();
			zip.putNextEntry(new ZipEntry("xl/worksheets/sheet1.xml"));
			zip.write(sheetXml.getBytes(StandardCharsets.UTF_8));
			zip.closeEntry();
		}
		return out.toByteArray();
	}
}
