package com.yourcompany.salesagent.shared.spreadsheet;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.zip.ZipInputStream;

import org.junit.jupiter.api.Test;

class SpreadsheetCodecTests {

	@Test
	void preservesInternationalPhonesLeadingZerosAndSeparatorsAcrossXlsxAndCsvRoundtripWhileGuardingFormulas() throws Exception {
		var headers = List.of("客户名称", "联系人电话", "备注");
		var rows = List.of(
				List.of("国际连字符", "+86-13800138000", "正常文本"),
				List.of("国际空格", "+86 138 0013 8000", "正常文本"),
				List.of("北美括号分隔", "+1 (415) 555-0199", "正常文本"),
				List.of("欧洲点分隔", "+44.20.7946.0958", "正常文本"),
				List.of("前导零固话", "021-58881234", "正常文本"),
				List.of("前导零纯数字", "008613800138000", "正常文本"),
				List.of("等号命令注入", "=cmd|' /C calc'!A0", "恶意公式"),
				List.of("加号命令注入", "+cmd|' /C calc'!A0", "恶意公式"),
				List.of("加号函数注入", "+SUM(1,2)", "恶意公式"),
				List.of("加号算术式", "+1+2", "恶意公式"),
				List.of("短减法式", "+1-2", "非电话短式"),
				List.of("减号算术式", "-2+3", "恶意公式"),
				List.of("艾特函数注入", "@SUM(1+1)", "恶意公式"),
				List.of("制表符绕过注入", "\t+86-13800138000", "前导制表符"),
				List.of("双加号混合注入", "+86-13800138000+1", "含额外加号"),
				List.of("空括号异常号码", "+86 () 13800138000", "空括号"));

		// 1. XLSX：合法国际号码与前导零保留原文（采用纯文本单元格 inlineStr + s="2" @ 格式，不含 <f>），所有恶意公式强制单引号转义
		byte[] xlsxBytes = SpreadsheetCodec.writeXlsx(List.of(new SpreadsheetCodec.SheetData("客户", headers, rows)));
		String sheetXml = readZipEntry(xlsxBytes, "xl/worksheets/sheet1.xml");
		String stylesXml = readZipEntry(xlsxBytes, "xl/styles.xml");
		assertThat(stylesXml).contains("numFmtId=\"49\"");
		assertThat(sheetXml).doesNotContain("<f>");
		assertThat(sheetXml).contains("t=\"inlineStr\" s=\"2\"><is><t xml:space=\"preserve\">+86-13800138000</t></is>");
		assertThat(sheetXml).contains("t=\"inlineStr\" s=\"2\"><is><t xml:space=\"preserve\">+1 (415) 555-0199</t></is>");
		assertThat(sheetXml).contains("&apos;=cmd|&apos; /C calc&apos;!A0");
		assertThat(sheetXml).contains("&apos;+cmd|&apos; /C calc&apos;!A0");
		assertThat(sheetXml).contains("&apos;+SUM(1,2)");
		assertThat(sheetXml).contains("&apos;+1+2");
		assertThat(sheetXml).contains("&apos;+1-2");
		assertThat(sheetXml).contains("&apos;-2+3");
		assertThat(sheetXml).contains("&apos;@SUM(1+1)");
		assertThat(sheetXml).contains("&apos;\t+86-13800138000");

		var parsedXlsx = SpreadsheetCodec.readTable("customers.xlsx", xlsxBytes, 100, 4000);
		assertThat(parsedXlsx.rows()).hasSize(rows.size());
		assertThat(parsedXlsx.rows().get(0).cells().get(1)).isEqualTo("+86-13800138000");
		assertThat(parsedXlsx.rows().get(1).cells().get(1)).isEqualTo("+86 138 0013 8000");
		assertThat(parsedXlsx.rows().get(2).cells().get(1)).isEqualTo("+1 (415) 555-0199");
		assertThat(parsedXlsx.rows().get(3).cells().get(1)).isEqualTo("+44.20.7946.0958");
		assertThat(parsedXlsx.rows().get(4).cells().get(1)).isEqualTo("021-58881234");
		assertThat(parsedXlsx.rows().get(5).cells().get(1)).isEqualTo("008613800138000");
		// 恶意公式仍保持单引号防护，绝不被错误去掉
		assertThat(parsedXlsx.rows().get(6).cells().get(1)).isEqualTo("'=cmd|' /C calc'!A0");
		assertThat(parsedXlsx.rows().get(7).cells().get(1)).isEqualTo("'+cmd|' /C calc'!A0");
		assertThat(parsedXlsx.rows().get(8).cells().get(1)).isEqualTo("'+SUM(1,2)");
		assertThat(parsedXlsx.rows().get(9).cells().get(1)).isEqualTo("'+1+2");
		assertThat(parsedXlsx.rows().get(10).cells().get(1)).isEqualTo("'+1-2");
		assertThat(parsedXlsx.rows().get(11).cells().get(1)).isEqualTo("'-2+3");
		assertThat(parsedXlsx.rows().get(12).cells().get(1)).isEqualTo("'@SUM(1+1)");
		assertThat(parsedXlsx.rows().get(13).cells().get(1)).isEqualTo("'\t+86-13800138000");
		assertThat(parsedXlsx.rows().get(14).cells().get(1)).isEqualTo("'+86-13800138000+1");
		assertThat(parsedXlsx.rows().get(15).cells().get(1)).isEqualTo("'+86 () 13800138000");

		// 2. CSV：磁盘文件仍对所有危险前缀（含国际号码与恶意公式）保持单引号防 Excel 求值，项目回读仅可逆还原严格合法国际电话
		byte[] csvBytes = SpreadsheetCodec.writeCsv(headers, rows);
		String rawCsv = new String(csvBytes, StandardCharsets.UTF_8);
		assertThat(rawCsv).contains("'+86-13800138000");
		assertThat(rawCsv).contains("'+1 (415) 555-0199");
		assertThat(rawCsv).contains("'=cmd|' /C calc'!A0");
		assertThat(rawCsv).contains("'+SUM(1,2)");
		assertThat(rawCsv).contains("'-2+3");
		assertThat(rawCsv).contains("'@SUM(1+1)");

		var parsedCsv = SpreadsheetCodec.readTable("customers.csv", csvBytes, 100, 4000);
		assertThat(parsedCsv.rows()).hasSize(rows.size());
		assertThat(parsedCsv.rows().get(0).cells().get(1)).isEqualTo("+86-13800138000");
		assertThat(parsedCsv.rows().get(1).cells().get(1)).isEqualTo("+86 138 0013 8000");
		assertThat(parsedCsv.rows().get(2).cells().get(1)).isEqualTo("+1 (415) 555-0199");
		assertThat(parsedCsv.rows().get(3).cells().get(1)).isEqualTo("+44.20.7946.0958");
		assertThat(parsedCsv.rows().get(4).cells().get(1)).isEqualTo("021-58881234");
		assertThat(parsedCsv.rows().get(5).cells().get(1)).isEqualTo("008613800138000");
		// 恶意公式绝不还原单引号
		assertThat(parsedCsv.rows().get(6).cells().get(1)).isEqualTo("'=cmd|' /C calc'!A0");
		assertThat(parsedCsv.rows().get(7).cells().get(1)).isEqualTo("'+cmd|' /C calc'!A0");
		assertThat(parsedCsv.rows().get(8).cells().get(1)).isEqualTo("'+SUM(1,2)");
		assertThat(parsedCsv.rows().get(9).cells().get(1)).isEqualTo("'+1+2");
		assertThat(parsedCsv.rows().get(10).cells().get(1)).isEqualTo("'+1-2");
		assertThat(parsedCsv.rows().get(11).cells().get(1)).isEqualTo("'-2+3");
		assertThat(parsedCsv.rows().get(12).cells().get(1)).isEqualTo("'@SUM(1+1)");
		assertThat(parsedCsv.rows().get(13).cells().get(1)).isEqualTo("'\t+86-13800138000");
		assertThat(parsedCsv.rows().get(14).cells().get(1)).isEqualTo("'+86-13800138000+1");
		assertThat(parsedCsv.rows().get(15).cells().get(1)).isEqualTo("'+86 () 13800138000");
	}

	@Test
	void parsesSecondSubSecondAndOffsetTimestampsLosslessly() {
		var shanghai = ZoneId.of("Asia/Shanghai");
		assertThat(SpreadsheetCodec.parseFlexibleInstant("2026-12-30 13:23:45", shanghai))
				.isEqualTo(Instant.parse("2026-12-30T05:23:45Z"));
		assertThat(SpreadsheetCodec.parseFlexibleInstant("2026-12-30 13:23:45.123", shanghai))
				.isEqualTo(Instant.parse("2026-12-30T05:23:45.123Z"));
		assertThat(SpreadsheetCodec.parseFlexibleInstant("2026-12-30 13:23:45.123456", shanghai))
				.isEqualTo(Instant.parse("2026-12-30T05:23:45.123456Z"));
		assertThat(SpreadsheetCodec.parseFlexibleInstant("2026/12/30 13:23:45.5", shanghai))
				.isEqualTo(Instant.parse("2026-12-30T05:23:45.500Z"));
		assertThat(SpreadsheetCodec.parseFlexibleInstant("2026-12-30 13:23", shanghai))
				.isEqualTo(Instant.parse("2026-12-30T05:23:00Z"));
		assertThat(SpreadsheetCodec.parseFlexibleInstant("2026-12-30T13:23:45+08:00", shanghai))
				.isEqualTo(Instant.parse("2026-12-30T05:23:45Z"));
		assertThat(SpreadsheetCodec.parseFlexibleInstant("2026-12-30T05:23:45Z", shanghai))
				.isEqualTo(Instant.parse("2026-12-30T05:23:45Z"));
	}

	private static String readZipEntry(byte[] zipBytes, String targetName) throws Exception {
		try (var zis = new ZipInputStream(new ByteArrayInputStream(zipBytes))) {
			var entry = zis.getNextEntry();
			while (entry != null) {
				if (targetName.equals(entry.getName())) {
					return new String(zis.readAllBytes(), StandardCharsets.UTF_8);
				}
				entry = zis.getNextEntry();
			}
		}
		throw new AssertionError("Missing zip entry: " + targetName);
	}
}
