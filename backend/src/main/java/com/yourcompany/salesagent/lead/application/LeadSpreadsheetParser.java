package com.yourcompany.salesagent.lead.application;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;

import org.springframework.util.StringUtils;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.SAXException;

import com.yourcompany.salesagent.customer.domain.CustomerSource;
import com.yourcompany.salesagent.lead.api.LeadUpsertRequest;
import com.yourcompany.salesagent.lead.domain.LeadStatus;

/**
 * 零外部依赖的线索表格解析器，同时支持 CSV（UTF-8/GB18030）与 Excel（.xlsx）。
 */
public final class LeadSpreadsheetParser {

	private static final int MAX_ROWS = 2_000;
	private static final int MAX_UNCOMPRESSED_XML_BYTES = 20 * 1024 * 1024;

	private static final Set<String> COMPANY_HEADERS = Set.of("企业名称", "公司名称", "公司", "企业", "客户名称", "company", "company_name");
	private static final Set<String> CONTACT_HEADERS = Set.of("联系人", "联系人姓名", "姓名", "contact", "contact_name", "contactname");
	private static final Set<String> INDUSTRY_HEADERS = Set.of("行业", "所属行业", "industry");
	private static final Set<String> EMAIL_HEADERS = Set.of("邮箱", "电子邮箱", "email", "contact_email");
	private static final Set<String> PHONE_HEADERS = Set.of("电话", "手机号", "手机", "联系电话", "phone", "mobile", "contact_phone");
	private static final Set<String> TITLE_HEADERS = Set.of("职位", "职务", "title", "contact_title");
	private static final Set<String> SCORE_HEADERS = Set.of("评分", "意向评分", "score");
	private static final Set<String> NEXT_ACTION_HEADERS = Set.of("下一步动作", "跟进建议", "备注", "next_action", "nextaction", "notes");

	private LeadSpreadsheetParser() {
	}

	public static ParsedLeadSheet parse(String filename, byte[] bytes) {
		if (bytes == null || bytes.length == 0) {
			throw new LeadWorkflowException("导入文件内容为空");
		}
		var lower = filename == null ? "" : filename.strip().toLowerCase(Locale.ROOT);
		List<List<String>> rawRows;
		if (lower.endsWith(".xlsx")) {
			rawRows = parseXlsx(bytes);
		}
		else if (lower.endsWith(".csv")) {
			rawRows = parseCsv(decodeCsvText(bytes));
		}
		else {
			throw new LeadWorkflowException("仅支持 .csv 或 .xlsx 格式的线索表格");
		}
		return mapRows(rawRows);
	}

	private static ParsedLeadSheet mapRows(List<List<String>> rows) {
		if (rows.size() < 2) {
			throw new LeadWorkflowException("表格中没有可导入的线索数据，请确认首行为表头且至少包含一行数据");
		}
		var headers = rows.get(0).stream()
				.map(cell -> cell == null ? "" : cell.replace("\uFEFF", "").strip().toLowerCase(Locale.ROOT))
				.toList();
		int companyCol = findHeader(headers, COMPANY_HEADERS);
		int contactCol = findHeader(headers, CONTACT_HEADERS);
		if (companyCol < 0 || contactCol < 0) {
			throw new LeadWorkflowException("表头缺少必填列，请确认包含「企业名称」和「联系人」列");
		}
		int industryCol = findHeader(headers, INDUSTRY_HEADERS);
		int emailCol = findHeader(headers, EMAIL_HEADERS);
		int phoneCol = findHeader(headers, PHONE_HEADERS);
		int titleCol = findHeader(headers, TITLE_HEADERS);
		int scoreCol = findHeader(headers, SCORE_HEADERS);
		int nextActionCol = findHeader(headers, NEXT_ACTION_HEADERS);

		var parsedLeads = new ArrayList<ParsedLeadRow>();
		var parseErrors = new ArrayList<String>();
		int nonEmptyCount = 0;

		for (int i = 1; i < rows.size(); i++) {
			var row = rows.get(i);
			if (isBlankRow(row)) {
				continue;
			}
			nonEmptyCount++;
			if (nonEmptyCount > MAX_ROWS) {
				throw new LeadWorkflowException("单次最多导入 " + MAX_ROWS + " 条线索，请拆分文件后重试");
			}
			int lineNo = i + 1;
			var company = cellAt(row, companyCol);
			var contactName = cellAt(row, contactCol);
			if (!StringUtils.hasText(company) || !StringUtils.hasText(contactName)) {
				parseErrors.add("第 " + lineNo + " 行：缺少企业名称或联系人");
				continue;
			}
			if (company.length() > 255 || contactName.length() > 220) {
				parseErrors.add("第 " + lineNo + " 行：企业名称或联系人长度超出限制");
				continue;
			}
			var email = trimToNull(cellAt(row, emailCol));
			if (email != null && (!email.contains("@") || email.length() > 320)) {
				parseErrors.add("第 " + lineNo + " 行：邮箱格式不正确（" + email + "）");
				continue;
			}
			var phone = trimToNull(cellAt(row, phoneCol));
			if (phone != null && phone.length() > 50) {
				parseErrors.add("第 " + lineNo + " 行：电话号码长度不能超过 50 位");
				continue;
			}
			Integer score = null;
			var rawScore = trimToNull(cellAt(row, scoreCol));
			if (rawScore != null) {
				try {
					int parsedScore = new BigDecimal(rawScore).intValue();
					if (parsedScore < 0 || parsedScore > 100) {
						parseErrors.add("第 " + lineNo + " 行：评分需在 0 到 100 之间");
						continue;
					}
					score = parsedScore;
				}
				catch (NumberFormatException exception) {
					parseErrors.add("第 " + lineNo + " 行：评分不是有效数字（" + rawScore + "）");
					continue;
				}
			}
			var lead = new LeadUpsertRequest(
					company,
					truncate(trimToNull(cellAt(row, industryCol)), 120),
					contactName,
					email,
					phone,
					truncate(trimToNull(cellAt(row, titleCol)), 120),
					CustomerSource.IMPORT,
					LeadStatus.NEW,
					null,
					score,
					truncate(trimToNull(cellAt(row, nextActionCol)), 500),
					null);
			parsedLeads.add(new ParsedLeadRow(lineNo, lead));
		}
		if (nonEmptyCount == 0) {
			throw new LeadWorkflowException("表格中没有有效的数据行");
		}
		return new ParsedLeadSheet(nonEmptyCount, parsedLeads, parseErrors);
	}

	static String decodeCsvText(byte[] bytes) {
		if (bytes.length >= 3 && (bytes[0] & 0xFF) == 0xEF && (bytes[1] & 0xFF) == 0xBB && (bytes[2] & 0xFF) == 0xBF) {
			return new String(bytes, 3, bytes.length - 3, StandardCharsets.UTF_8);
		}
		try {
			return StandardCharsets.UTF_8.newDecoder()
					.onMalformedInput(CodingErrorAction.REPORT)
					.onUnmappableCharacter(CodingErrorAction.REPORT)
					.decode(ByteBuffer.wrap(bytes))
					.toString();
		}
		catch (CharacterCodingException ignored) {
			return new String(bytes, Charset.forName("GB18030"));
		}
	}

	static List<List<String>> parseCsv(String text) {
		var rows = new ArrayList<List<String>>();
		var row = new ArrayList<String>();
		var field = new StringBuilder();
		boolean quoted = false;
		for (int i = 0; i < text.length(); i++) {
			char c = text.charAt(i);
			char next = i + 1 < text.length() ? text.charAt(i + 1) : '\0';
			if (c == '"' && quoted && next == '"') {
				field.append('"');
				i++;
			}
			else if (c == '"') {
				quoted = !quoted;
			}
			else if (c == ',' && !quoted) {
				row.add(field.toString());
				field.setLength(0);
			}
			else if ((c == '\n' || c == '\r') && !quoted) {
				if (c == '\r' && next == '\n') {
					i++;
				}
				row.add(field.toString());
				rows.add(row);
				row = new ArrayList<>();
				field.setLength(0);
			}
			else {
				field.append(c);
			}
		}
		if (field.length() > 0 || !row.isEmpty()) {
			row.add(field.toString());
			rows.add(row);
		}
		return rows;
	}

	static List<List<String>> parseXlsx(byte[] bytes) {
		Map<String, byte[]> entries = unzipRelevantEntries(bytes);
		List<String> sharedStrings = List.of();
		if (entries.containsKey("xl/sharedstrings.xml")) {
			sharedStrings = parseSharedStrings(entries.get("xl/sharedstrings.xml"));
		}
		byte[] sheetBytes = entries.get("xl/worksheets/sheet1.xml");
		if (sheetBytes == null) {
			sheetBytes = entries.entrySet().stream()
					.filter(entry -> entry.getKey().startsWith("xl/worksheets/sheet") && entry.getKey().endsWith(".xml"))
					.sorted(Map.Entry.comparingByKey())
					.map(Map.Entry::getValue)
					.findFirst()
					.orElseThrow(() -> new LeadWorkflowException("Excel 文件中未找到有效工作表，请另存为标准 .xlsx 格式"));
		}
		return parseWorksheet(sheetBytes, sharedStrings);
	}

	private static Map<String, byte[]> unzipRelevantEntries(byte[] bytes) {
		var result = new LinkedHashMap<String, byte[]>();
		int totalBytes = 0;
		try (var zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
			ZipEntry entry;
			while ((entry = zip.getNextEntry()) != null) {
				if (entry.isDirectory()) {
					continue;
				}
				var name = entry.getName().replace('\\', '/').toLowerCase(Locale.ROOT);
				if (!name.equals("xl/sharedstrings.xml") && !(name.startsWith("xl/worksheets/sheet") && name.endsWith(".xml"))) {
					continue;
				}
				var out = new ByteArrayOutputStream();
				var buffer = new byte[8192];
				int read;
				while ((read = zip.read(buffer)) != -1) {
					totalBytes += read;
					if (totalBytes > MAX_UNCOMPRESSED_XML_BYTES) {
						throw new LeadWorkflowException("Excel 文件解压后体积过大，无法导入");
					}
					out.write(buffer, 0, read);
				}
				result.put(name, out.toByteArray());
			}
		}
		catch (LeadWorkflowException exception) {
			throw exception;
		}
		catch (IOException exception) {
			throw new LeadWorkflowException("无法读取 Excel 文件，请确认是有效的 .xlsx 文件");
		}
		return result;
	}

	private static List<String> parseSharedStrings(byte[] xmlBytes) {
		var document = parseXml(xmlBytes);
		var result = new ArrayList<String>();
		NodeList items = document.getElementsByTagNameNS("*", "si");
		for (int i = 0; i < items.getLength(); i++) {
			var si = items.item(i);
			var text = new StringBuilder();
			collectTextNodes(si, text);
			result.add(text.toString());
		}
		return result;
	}

	private static void collectTextNodes(Node node, StringBuilder target) {
		if (node.getNodeType() == Node.ELEMENT_NODE && "t".equals(node.getLocalName())) {
			target.append(node.getTextContent());
			return;
		}
		var children = node.getChildNodes();
		for (int i = 0; i < children.getLength(); i++) {
			collectTextNodes(children.item(i), target);
		}
	}

	private static List<List<String>> parseWorksheet(byte[] xmlBytes, List<String> sharedStrings) {
		var document = parseXml(xmlBytes);
		var rows = new ArrayList<List<String>>();
		NodeList rowNodes = document.getElementsByTagNameNS("*", "row");
		for (int r = 0; r < rowNodes.getLength(); r++) {
			var rowElement = (Element) rowNodes.item(r);
			var rowValues = new ArrayList<String>();
			var children = rowElement.getChildNodes();
			for (int c = 0; c < children.getLength(); c++) {
				var child = children.item(c);
				if (child.getNodeType() != Node.ELEMENT_NODE || !"c".equals(child.getLocalName())) {
					continue;
				}
				var cell = (Element) child;
				int colIndex = parseColumnIndex(cell.getAttribute("r"), rowValues.size());
				while (rowValues.size() < colIndex) {
					rowValues.add("");
				}
				var value = readCellValue(cell, sharedStrings);
				if (colIndex < rowValues.size()) {
					rowValues.set(colIndex, value);
				}
				else {
					rowValues.add(value);
				}
			}
			rows.add(rowValues);
		}
		return rows;
	}

	private static String readCellValue(Element cell, List<String> sharedStrings) {
		var type = cell.getAttribute("t");
		if ("inlineStr".equals(type)) {
			var text = new StringBuilder();
			collectTextNodes(cell, text);
			return text.toString();
		}
		var rawValue = firstChildText(cell, "v");
		if (rawValue == null) {
			return "";
		}
		if ("s".equals(type)) {
			try {
				int idx = Integer.parseInt(rawValue.strip());
				return idx >= 0 && idx < sharedStrings.size() ? sharedStrings.get(idx) : "";
			}
			catch (NumberFormatException ignored) {
				return "";
			}
		}
		if ("str".equals(type) || "b".equals(type)) {
			return rawValue;
		}
		// 数值单元格（例如手机号 1.3800000001E10 或 13800000001.0）转换为普通整数/十进制字符串
		return normalizeNumericCell(rawValue);
	}

	private static String normalizeNumericCell(String raw) {
		var trimmed = raw.strip();
		if (!StringUtils.hasText(trimmed)) {
			return "";
		}
		try {
			var decimal = new BigDecimal(trimmed).stripTrailingZeros();
			if (decimal.scale() <= 0) {
				return decimal.toPlainString();
			}
			return decimal.toPlainString();
		}
		catch (NumberFormatException ignored) {
			return trimmed;
		}
	}

	private static String firstChildText(Element parent, String localName) {
		var children = parent.getChildNodes();
		for (int i = 0; i < children.getLength(); i++) {
			var child = children.item(i);
			if (child.getNodeType() == Node.ELEMENT_NODE && localName.equals(child.getLocalName())) {
				return child.getTextContent();
			}
		}
		return null;
	}

	private static int parseColumnIndex(String ref, int fallbackIndex) {
		if (!StringUtils.hasText(ref)) {
			return fallbackIndex;
		}
		int result = 0;
		boolean hasLetter = false;
		for (int i = 0; i < ref.length(); i++) {
			char c = ref.charAt(i);
			if (c >= 'A' && c <= 'Z') {
				result = result * 26 + (c - 'A' + 1);
				hasLetter = true;
			}
			else if (c >= 'a' && c <= 'z') {
				result = result * 26 + (c - 'a' + 1);
				hasLetter = true;
			}
			else {
				break;
			}
		}
		return hasLetter ? result - 1 : fallbackIndex;
	}

	private static Document parseXml(byte[] xmlBytes) {
		try {
			var factory = DocumentBuilderFactory.newInstance();
			factory.setNamespaceAware(true);
			factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
			factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
			factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
			factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
			factory.setExpandEntityReferences(false);
			return factory.newDocumentBuilder().parse(new ByteArrayInputStream(xmlBytes));
		}
		catch (ParserConfigurationException | SAXException | IOException exception) {
			throw new LeadWorkflowException("解析 Excel XML 结构失败，请确认文件未损坏");
		}
	}

	private static int findHeader(List<String> headers, Set<String> candidates) {
		for (int i = 0; i < headers.size(); i++) {
			if (candidates.contains(headers.get(i))) {
				return i;
			}
		}
		return -1;
	}

	private static boolean isBlankRow(List<String> row) {
		for (var cell : row) {
			if (StringUtils.hasText(cell)) {
				return false;
			}
		}
		return true;
	}

	private static String cellAt(List<String> row, int index) {
		if (index < 0 || index >= row.size() || row.get(index) == null) {
			return "";
		}
		return row.get(index).strip();
	}

	private static String trimToNull(String value) {
		return StringUtils.hasText(value) ? value.strip() : null;
	}

	private static String truncate(String value, int maxLength) {
		if (value == null || value.length() <= maxLength) {
			return value;
		}
		return value.substring(0, maxLength);
	}

	public record ParsedLeadRow(int lineNumber, LeadUpsertRequest request) {
	}

	public record ParsedLeadSheet(int totalRows, List<ParsedLeadRow> rows, List<String> parseErrors) {
	}
}
