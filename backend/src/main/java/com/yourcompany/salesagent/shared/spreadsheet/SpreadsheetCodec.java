package com.yourcompany.salesagent.shared.spreadsheet;

import java.io.BufferedWriter;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.util.function.Consumer;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoField;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;

import org.springframework.util.StringUtils;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.SAXException;

/**
 * 零外部依赖的安全电子表格编解码工具：
 * - 读取 .xlsx 与 UTF-8(含 BOM)/GB18030 CSV，防御 XXE、ZIP 炸弹、超长单元格与超量行数；不执行公式/宏/外链。
 * - 生成标准 .xlsx（支持多 Sheet）与 UTF-8 BOM CSV，内置公式注入防护。
 */
public final class SpreadsheetCodec {

	public static final int DEFAULT_MAX_UNCOMPRESSED_XML_BYTES = 25 * 1024 * 1024;
	public static final int DEFAULT_MAX_CELL_LENGTH = 4_000;
	private static final Pattern SIGNED_NUMBER = Pattern.compile("^[+-]?\\d+(\\.\\d+)?$");
	private static final Pattern SAFE_INTERNATIONAL_PHONE = Pattern.compile("^\\+\\d[\\d\\s\\-.()]*\\d$");
	private static final LocalDate EXCEL_EPOCH = LocalDate.of(1899, 12, 30);
	private static final List<DateTimeFormatter> DATE_TIME_FORMATS = List.of(
			dateTimeWithOptionalFraction("yyyy-MM-dd HH:mm:ss"),
			DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"),
			dateTimeWithOptionalFraction("yyyy/MM/dd HH:mm:ss"),
			DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm"),
			dateTimeWithOptionalFraction("yyyy.MM.dd HH:mm:ss"),
			DateTimeFormatter.ofPattern("yyyy.MM.dd HH:mm"));

	private static DateTimeFormatter dateTimeWithOptionalFraction(String pattern) {
		return new DateTimeFormatterBuilder()
				.appendPattern(pattern)
				.optionalStart()
				.appendFraction(ChronoField.NANO_OF_SECOND, 1, 9, true)
				.optionalEnd()
				.toFormatter();
	}
	private static final List<DateTimeFormatter> DATE_ONLY_FORMATS = List.of(
			DateTimeFormatter.ISO_LOCAL_DATE,
			DateTimeFormatter.ofPattern("yyyy/M/d"),
			DateTimeFormatter.ofPattern("yyyy-M-d"),
			DateTimeFormatter.ofPattern("yyyy.M.d"),
			DateTimeFormatter.ofPattern("yyyy年M月d日"));

	private SpreadsheetCodec() {
	}

	public record SheetData(String name, List<String> headers, List<List<String>> rows) {
	}

	/**
	 * 流式工作表定义：逐行直接写出到 OutputStream / ZipOutputStream，不将全部业务记录累积到内存列表。
	 */
	public record StreamingSheet(String name, List<String> headers, Consumer<Consumer<List<String>>> rowStreamer) {
		public static StreamingSheet ofStatic(String name, List<String> headers, List<List<String>> rows) {
			return new StreamingSheet(name, headers, consumer -> {
				if (rows != null) {
					for (var row : rows) {
						consumer.accept(row);
					}
				}
			});
		}
	}

	public record ParsedTable(List<String> headers, List<RawRow> rows) {
	}

	public record RawRow(int lineNumber, List<String> cells) {
	}

	public static ParsedTable readTable(
			String filename,
			byte[] bytes,
			int maxDataRows,
			int maxCellLength) {
		if (bytes == null || bytes.length == 0) {
			throw new IllegalArgumentException("上传文件内容为空");
		}
		var lower = filename == null ? "" : filename.strip().toLowerCase(Locale.ROOT);
		List<List<String>> rawRows;
		if (lower.endsWith(".xlsx")) {
			if (!isZipSignature(bytes)) {
				throw new IllegalArgumentException("文件实际格式不是有效的 .xlsx（ZIP）文件，请另存为标准 .xlsx 后重新上传");
			}
			rawRows = parseXlsx(bytes, maxDataRows + 5, maxCellLength);
		}
		else if (lower.endsWith(".csv")) {
			if (isZipSignature(bytes) || containsNullBytes(bytes)) {
				throw new IllegalArgumentException("文件实际格式不是有效的文本 CSV 文件，请检查扩展名与编码");
			}
			rawRows = parseCsv(decodeCsvText(bytes), maxDataRows + 5, maxCellLength);
		}
		else {
			throw new IllegalArgumentException("仅支持 .xlsx 或 UTF-8 CSV 文件");
		}
		if (rawRows.isEmpty()) {
			throw new IllegalArgumentException("表格内容为空，请先下载导入模板并填写数据");
		}
		var headers = rawRows.get(0).stream()
				.map(cell -> cell == null ? "" : cell.replace("\uFEFF", "").strip())
				.toList();
		var dataRows = new ArrayList<RawRow>();
		for (int i = 1; i < rawRows.size(); i++) {
			var row = rawRows.get(i);
			if (isBlankRow(row)) {
				continue;
			}
			if (dataRows.size() >= maxDataRows) {
				throw new IllegalArgumentException("单次最多导入 " + maxDataRows + " 行有效数据，请拆分文件后重试");
			}
			dataRows.add(new RawRow(i + 1, row));
		}
		return new ParsedTable(headers, dataRows);
	}

	public static byte[] writeCsv(List<String> headers, List<List<String>> rows) {
		var baos = new ByteArrayOutputStream();
		try {
			writeCsvStream(baos, headers, consumer -> {
				if (rows != null) {
					for (var row : rows) {
						consumer.accept(row);
					}
				}
			});
		}
		catch (IOException exception) {
			throw new IllegalStateException("生成 CSV 文件失败", exception);
		}
		return baos.toByteArray();
	}

	private static final class StreamingIoAbortException extends RuntimeException {
		private static final long serialVersionUID = 1L;
		private final IOException causeIo;

		private StreamingIoAbortException(IOException causeIo) {
			super(causeIo.getMessage(), causeIo);
			this.causeIo = causeIo;
		}
	}

	public static void writeCsvStream(
			OutputStream out,
			List<String> headers,
			Consumer<Consumer<List<String>>> rowStreamer) throws IOException {
		var writer = new BufferedWriter(new OutputStreamWriter(out, StandardCharsets.UTF_8));
		writer.write('\uFEFF');
		writeCsvRow(writer, headers);
		try {
			rowStreamer.accept(row -> {
				try {
					writer.write("\r\n");
					writeCsvRow(writer, row);
				}
				catch (IOException e) {
					throw new StreamingIoAbortException(e);
				}
			});
		}
		catch (StreamingIoAbortException aborted) {
			throw aborted.causeIo;
		}
		writer.flush();
	}

	public static byte[] writeXlsx(List<SheetData> sheets) {
		if (sheets == null || sheets.isEmpty()) {
			throw new IllegalArgumentException("至少需要一个工作表");
		}
		var streaming = sheets.stream()
				.map(s -> StreamingSheet.ofStatic(s.name(), s.headers(), s.rows()))
				.toList();
		try (var baos = new ByteArrayOutputStream()) {
			writeXlsxStream(baos, streaming);
			return baos.toByteArray();
		}
		catch (IOException exception) {
			throw new IllegalStateException("生成 Excel 文件失败", exception);
		}
	}

	public static void writeXlsxStream(OutputStream out, List<StreamingSheet> sheets) throws IOException {
		if (sheets == null || sheets.isEmpty()) {
			throw new IllegalArgumentException("至少需要一个工作表");
		}
		var zip = new ZipOutputStream(out, StandardCharsets.UTF_8);
		putZipEntry(zip, "[Content_Types].xml", buildContentTypesXml(sheets.size()));
		putZipEntry(zip, "_rels/.rels", buildRootRelsXml());
		putZipEntry(zip, "xl/workbook.xml", buildStreamingWorkbookXml(sheets));
		putZipEntry(zip, "xl/_rels/workbook.xml.rels", buildWorkbookRelsXml(sheets.size()));
		putZipEntry(zip, "xl/styles.xml", buildStylesXml());
		for (int i = 0; i < sheets.size(); i++) {
			writeStreamingSheetEntry(zip, "xl/worksheets/sheet" + (i + 1) + ".xml", sheets.get(i));
		}
		zip.finish();
		zip.flush();
	}

	private static void writeCsvRow(Writer writer, List<String> row) throws IOException {
		if (row == null) return;
		for (int i = 0; i < row.size(); i++) {
			if (i > 0) writer.write(',');
			var safe = sanitizeFormulaCell(row.get(i));
			boolean needsQuotes = safe.contains(",") || safe.contains("\"") || safe.contains("\n") || safe.contains("\r");
			if (needsQuotes) {
				writer.write('"');
				writer.write(safe.replace("\"", "\"\""));
				writer.write('"');
			}
			else {
				writer.write(safe);
			}
		}
	}

	private static String buildStreamingWorkbookXml(List<StreamingSheet> sheets) {
		var sb = new StringBuilder();
		sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>")
				.append("<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" ")
				.append("xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\"><sheets>");
		for (int i = 0; i < sheets.size(); i++) {
			var name = xmlEscape(sanitizeSheetName(sheets.get(i).name(), i + 1));
			sb.append("<sheet name=\"").append(name)
					.append("\" sheetId=\"").append(i + 1)
					.append("\" r:id=\"rId").append(i + 1).append("\"/>");
		}
		sb.append("</sheets></workbook>");
		return sb.toString();
	}

	private static void writeStreamingSheetEntry(ZipOutputStream zip, String entryName, StreamingSheet sheet) throws IOException {
		zip.putNextEntry(new ZipEntry(entryName));
		var writer = new BufferedWriter(new OutputStreamWriter(zip, StandardCharsets.UTF_8));
		writer.write("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>");
		writer.write("<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\"><sheetData>");
		int[] rowIndex = { 1 };
		if (sheet.headers() != null && !sheet.headers().isEmpty()) {
			writeXlsxRow(writer, rowIndex[0]++, sheet.headers(), true);
		}
		try {
			sheet.rowStreamer().accept(row -> {
				try {
					writeXlsxRow(writer, rowIndex[0]++, row, false);
				}
				catch (IOException e) {
					throw new StreamingIoAbortException(e);
				}
			});
		}
		catch (StreamingIoAbortException aborted) {
			throw aborted.causeIo;
		}
		writer.write("</sheetData></worksheet>");
		writer.flush();
		zip.closeEntry();
	}

	private static void writeXlsxRow(Writer writer, int rowIndex, List<String> cells, boolean header) throws IOException {
		writer.write("<row r=\"");
		writer.write(Integer.toString(rowIndex));
		writer.write("\">");
		if (cells != null) {
			for (int c = 0; c < cells.size(); c++) {
				var raw = cells.get(c);
				// XLSX inlineStr 本身不含 <f> 公式节点；对严格合法的国际电话号码配合文本格式 s="2"（@）保留原文，其余危险前缀仍强制单引号转义
				var value = (!header && isSafeInternationalPhone(raw)) ? raw : sanitizeFormulaCell(raw);
				writer.write("<c r=\"");
				writer.write(columnLetter(c));
				writer.write(Integer.toString(rowIndex));
				writer.write("\" t=\"inlineStr\"");
				if (header) {
					writer.write(" s=\"1\"");
				}
				else {
					writer.write(" s=\"2\"");
				}
				writer.write("><is><t xml:space=\"preserve\">");
				writer.write(xmlEscape(value));
				writer.write("</t></is></c>");
			}
		}
		writer.write("</row>");
	}

	/**
	 * 判断是否为严格合法的国际电话号码字面量（如 +86-13800138000、+1 (415) 555-0199、+86 138 0013 8000）：
	 * - 必须以单个 '+' 开头、数字结尾，长度不超过 50；
	 * - 仅允许数字、空格、'-'、'('、')'、'.'，严格排除 '=', 第二个 '+', '@', 字母与任何函数/算术/命令字符；
	 * - 不允许连续 '--'，括号必须成对且非空，总数字位数在 7..20 之间（排除如 +1-2 的算术式）。
	 */
	public static boolean isSafeInternationalPhone(String raw) {
		if (raw == null || raw.isEmpty() || raw.length() > 50) {
			return false;
		}
		if (raw.charAt(0) != '+' || !raw.equals(raw.strip())) {
			return false;
		}
		if (!SAFE_INTERNATIONAL_PHONE.matcher(raw).matches() || raw.contains("--")) {
			return false;
		}
		int digits = 0;
		int parenDepth = 0;
		int digitsInsideParen = 0;
		for (int i = 1; i < raw.length(); i++) {
			char ch = raw.charAt(i);
			if (ch >= '0' && ch <= '9') {
				digits++;
				if (parenDepth > 0) {
					digitsInsideParen++;
				}
			}
			else if (ch == '(') {
				if (parenDepth > 0) {
					return false;
				}
				parenDepth = 1;
				digitsInsideParen = 0;
			}
			else if (ch == ')') {
				if (parenDepth == 0 || digitsInsideParen == 0) {
					return false;
				}
				parenDepth = 0;
			}
		}
		return parenDepth == 0 && digits >= 7 && digits <= 20;
	}

	/**
	 * CSV 导出时为防 Excel 自动求值仍对国际号码前置单引号；项目自身回读 CSV 时，仅对严格合法国际电话可逆还原单个防注入单引号，
	 * 绝不还原任何恶意公式或非电话字符串。
	 */
	public static String unsanitizeSafeCsvCell(String cell) {
		if (cell != null && cell.length() >= 2 && cell.charAt(0) == '\'') {
			var candidate = cell.substring(1);
			if (isSafeInternationalPhone(candidate)) {
				return candidate;
			}
		}
		return cell;
	}

	/**
	 * 防止 CSV/Excel 公式注入：对以 =, +, -, @, \t, \r 开头的非纯数字文本前置单引号。
	 */
	public static String sanitizeFormulaCell(String raw) {
		if (raw == null || raw.isEmpty()) {
			return "";
		}
		char first = raw.charAt(0);
		if ((first == '=' || first == '+' || first == '-' || first == '@' || first == '\t' || first == '\r')
				&& !SIGNED_NUMBER.matcher(raw.strip()).matches()) {
			return "'" + raw;
		}
		return raw;
	}

	/**
	 * 解析 Excel 日期序列号或常见日期/时间字符串（按业务时区转为 Instant）。
	 */
	public static Instant parseFlexibleInstant(String raw, ZoneId zoneId) {
		if (!StringUtils.hasText(raw)) {
			return null;
		}
		var trimmed = raw.strip();
		try {
			return Instant.parse(trimmed);
		}
		catch (DateTimeParseException ignored) {
		}
		try {
			return OffsetDateTime.parse(trimmed).toInstant();
		}
		catch (DateTimeParseException ignored) {
		}
		// Excel 序列日期（如 46000 或 46000.5）
		if (trimmed.matches("^\\d{4,6}(\\.\\d+)?$")) {
			try {
				var serial = new BigDecimal(trimmed);
				long wholeDays = serial.longValue();
				if (wholeDays >= 25_000 && wholeDays <= 100_000) {
					var frac = serial.subtract(BigDecimal.valueOf(wholeDays));
					long seconds = frac.multiply(BigDecimal.valueOf(86_400)).longValue();
					return EXCEL_EPOCH.plusDays(wholeDays).atStartOfDay(zoneId).toInstant().plusSeconds(seconds);
				}
			}
			catch (NumberFormatException ignored) {
			}
		}
		for (var formatter : DATE_TIME_FORMATS) {
			try {
				return LocalDateTime.parse(trimmed, formatter).atZone(zoneId).toInstant();
			}
			catch (DateTimeParseException ignored) {
			}
		}
		for (var formatter : DATE_ONLY_FORMATS) {
			try {
				return LocalDate.parse(trimmed, formatter).atTime(9, 0).atZone(zoneId).toInstant();
			}
			catch (DateTimeParseException ignored) {
			}
		}
		throw new IllegalArgumentException("日期格式无法识别：" + trimmed);
	}

	private static boolean isZipSignature(byte[] bytes) {
		return bytes.length >= 4 && bytes[0] == 'P' && bytes[1] == 'K'
				&& (bytes[2] == 3 || bytes[2] == 5 || bytes[2] == 7);
	}

	private static boolean containsNullBytes(byte[] bytes) {
		int limit = Math.min(bytes.length, 4096);
		for (int i = 0; i < limit; i++) {
			if (bytes[i] == 0) {
				return true;
			}
		}
		return false;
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

	static List<List<String>> parseCsv(String text, int maxRawRows, int maxCellLength) {
		var rows = new ArrayList<List<String>>();
		var row = new ArrayList<String>();
		var field = new StringBuilder();
		boolean quoted = false;
		for (int i = 0; i < text.length(); i++) {
			char c = text.charAt(i);
			char next = i + 1 < text.length() ? text.charAt(i + 1) : '\0';
			if (c == '"' && quoted && next == '"') {
				appendBounded(field, '"', maxCellLength);
				i++;
			}
			else if (c == '"') {
				quoted = !quoted;
			}
			else if (c == ',' && !quoted) {
				row.add(unsanitizeSafeCsvCell(field.toString()));
				field.setLength(0);
			}
			else if ((c == '\n' || c == '\r') && !quoted) {
				if (c == '\r' && next == '\n') {
					i++;
				}
				row.add(unsanitizeSafeCsvCell(field.toString()));
				rows.add(row);
				if (rows.size() > maxRawRows) {
					throw new IllegalArgumentException("文件行数超出单次导入上限，请拆分后重试");
				}
				row = new ArrayList<>();
				field.setLength(0);
			}
			else {
				appendBounded(field, c, maxCellLength);
			}
		}
		if (field.length() > 0 || !row.isEmpty()) {
			row.add(unsanitizeSafeCsvCell(field.toString()));
			rows.add(row);
		}
		return rows;
	}

	private static void appendBounded(StringBuilder sb, char ch, int maxCellLength) {
		if (sb.length() >= maxCellLength) {
			throw new IllegalArgumentException("存在超出长度限制（" + maxCellLength + " 字符）的单元格");
		}
		sb.append(ch);
	}

	static List<List<String>> parseXlsx(byte[] bytes, int maxRawRows, int maxCellLength) {
		Map<String, byte[]> entries = unzipRelevantEntries(bytes);
		List<String> sharedStrings = entries.containsKey("xl/sharedstrings.xml")
				? parseSharedStrings(entries.get("xl/sharedstrings.xml"), maxCellLength)
				: List.of();
		byte[] sheetBytes = entries.get("xl/worksheets/sheet1.xml");
		if (sheetBytes == null) {
			sheetBytes = entries.entrySet().stream()
					.filter(entry -> entry.getKey().startsWith("xl/worksheets/sheet") && entry.getKey().endsWith(".xml"))
					.sorted(Map.Entry.comparingByKey())
					.map(Map.Entry::getValue)
					.findFirst()
					.orElseThrow(() -> new IllegalArgumentException("Excel 文件中未找到有效工作表，请另存为标准 .xlsx 格式"));
		}
		return parseWorksheet(sheetBytes, sharedStrings, maxRawRows, maxCellLength);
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
				if (name.contains("..")) {
					throw new IllegalArgumentException("Excel 文件包含非法压缩路径");
				}
				if (!name.equals("xl/sharedstrings.xml") && !(name.startsWith("xl/worksheets/sheet") && name.endsWith(".xml"))) {
					continue;
				}
				var out = new ByteArrayOutputStream();
				var buffer = new byte[8192];
				int read;
				while ((read = zip.read(buffer)) != -1) {
					totalBytes += read;
					if (totalBytes > DEFAULT_MAX_UNCOMPRESSED_XML_BYTES) {
						throw new IllegalArgumentException("Excel 文件解压后体积超出安全上限，已拒绝导入");
					}
					out.write(buffer, 0, read);
				}
				result.put(name, out.toByteArray());
			}
		}
		catch (IllegalArgumentException exception) {
			throw exception;
		}
		catch (IOException exception) {
			throw new IllegalArgumentException("无法读取 Excel 文件，请确认是有效的 .xlsx 文件");
		}
		return result;
	}

	private static List<String> parseSharedStrings(byte[] xmlBytes, int maxCellLength) {
		var document = parseXml(xmlBytes);
		var result = new ArrayList<String>();
		NodeList items = document.getElementsByTagNameNS("*", "si");
		for (int i = 0; i < items.getLength(); i++) {
			var text = new StringBuilder();
			collectTextNodes(items.item(i), text);
			if (text.length() > maxCellLength) {
				throw new IllegalArgumentException("Excel 存在超出长度限制（" + maxCellLength + " 字符）的单元格");
			}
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

	private static List<List<String>> parseWorksheet(
			byte[] xmlBytes,
			List<String> sharedStrings,
			int maxRawRows,
			int maxCellLength) {
		var document = parseXml(xmlBytes);
		var rows = new ArrayList<List<String>>();
		NodeList rowNodes = document.getElementsByTagNameNS("*", "row");
		for (int r = 0; r < rowNodes.getLength(); r++) {
			if (rows.size() > maxRawRows) {
				throw new IllegalArgumentException("Excel 行数超出单次导入上限，请拆分文件后重试");
			}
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
				if (colIndex > 200) {
					continue;
				}
				while (rowValues.size() < colIndex) {
					rowValues.add("");
				}
				var value = readCellValue(cell, sharedStrings);
				if (value.length() > maxCellLength) {
					throw new IllegalArgumentException("Excel 存在超出长度限制（" + maxCellLength + " 字符）的单元格");
				}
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
		return normalizeNumericCell(rawValue);
	}

	private static String normalizeNumericCell(String raw) {
		var trimmed = raw.strip();
		if (!StringUtils.hasText(trimmed)) {
			return "";
		}
		try {
			return new BigDecimal(trimmed).stripTrailingZeros().toPlainString();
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
			throw new IllegalArgumentException("解析 Excel XML 结构失败，请确认文件未损坏");
		}
	}

	private static boolean isBlankRow(List<String> row) {
		for (var cell : row) {
			if (StringUtils.hasText(cell)) {
				return false;
			}
		}
		return true;
	}

	private static void appendCsvRow(StringBuilder sb, List<String> cells) {
		for (int i = 0; i < cells.size(); i++) {
			if (i > 0) {
				sb.append(',');
			}
			var safe = sanitizeFormulaCell(cells.get(i) == null ? "" : cells.get(i));
			boolean needQuotes = safe.contains(",") || safe.contains("\"") || safe.contains("\n") || safe.contains("\r");
			if (needQuotes) {
				sb.append('"').append(safe.replace("\"", "\"\"")).append('"');
			}
			else {
				sb.append(safe);
			}
		}
	}

	private static void putZipEntry(ZipOutputStream zip, String name, String content) throws IOException {
		zip.putNextEntry(new ZipEntry(name));
		zip.write(content.getBytes(StandardCharsets.UTF_8));
		zip.closeEntry();
	}

	private static String buildContentTypesXml(int sheetCount) {
		var sb = new StringBuilder();
		sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>");
		sb.append("<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">");
		sb.append("<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>");
		sb.append("<Default Extension=\"xml\" ContentType=\"application/xml\"/>");
		sb.append("<Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>");
		sb.append("<Override PartName=\"/xl/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml\"/>");
		for (int i = 1; i <= sheetCount; i++) {
			sb.append("<Override PartName=\"/xl/worksheets/sheet").append(i)
					.append(".xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>");
		}
		sb.append("</Types>");
		return sb.toString();
	}

	private static String buildRootRelsXml() {
		return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
				+ "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
				+ "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"xl/workbook.xml\"/>"
				+ "</Relationships>";
	}

	private static String buildWorkbookXml(List<SheetData> sheets) {
		var sb = new StringBuilder();
		sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>");
		sb.append("<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" ");
		sb.append("xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\">");
		sb.append("<sheets>");
		for (int i = 0; i < sheets.size(); i++) {
			var safeName = sanitizeSheetName(sheets.get(i).name(), i + 1);
			sb.append("<sheet name=\"").append(xmlEscape(safeName)).append("\" sheetId=\"").append(i + 1)
					.append("\" r:id=\"rId").append(i + 1).append("\"/>");
		}
		sb.append("</sheets></workbook>");
		return sb.toString();
	}

	private static String buildWorkbookRelsXml(int sheetCount) {
		var sb = new StringBuilder();
		sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>");
		sb.append("<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">");
		for (int i = 1; i <= sheetCount; i++) {
			sb.append("<Relationship Id=\"rId").append(i)
					.append("\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet")
					.append(i).append(".xml\"/>");
		}
		sb.append("<Relationship Id=\"rId").append(sheetCount + 1)
				.append("\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/>");
		sb.append("</Relationships>");
		return sb.toString();
	}

	private static String buildStylesXml() {
		return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
				+ "<styleSheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">"
				+ "<fonts count=\"2\"><font><sz val=\"11\"/><name val=\"Microsoft YaHei\"/></font>"
				+ "<font><b/><sz val=\"11\"/><name val=\"Microsoft YaHei\"/></font></fonts>"
				+ "<fills count=\"2\"><fill><patternFill patternType=\"none\"/></fill>"
				+ "<fill><patternFill patternType=\"gray125\"/></fill></fills>"
				+ "<borders count=\"1\"><border><left/><right/><top/><bottom/><diagonal/></border></borders>"
				+ "<cellStyleXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/></cellStyleXfs>"
				+ "<cellXfs count=\"3\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\"/>"
				+ "<xf numFmtId=\"0\" fontId=\"1\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyFont=\"1\"/>"
				+ "<xf numFmtId=\"49\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyNumberFormat=\"1\"/></cellXfs>"
				+ "</styleSheet>";
	}

	private static String buildSheetXml(SheetData sheet) {
		var sb = new StringBuilder(Math.max(1024, (sheet.rows().size() + 1) * 128));
		sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>");
		sb.append("<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\"><sheetData>");
		int rowIdx = 1;
		appendXlsxRow(sb, rowIdx++, sheet.headers(), true);
		for (var row : sheet.rows()) {
			appendXlsxRow(sb, rowIdx++, row, false);
		}
		sb.append("</sheetData></worksheet>");
		return sb.toString();
	}

	private static void appendXlsxRow(StringBuilder sb, int rowNumber, List<String> cells, boolean header) {
		sb.append("<row r=\"").append(rowNumber).append("\">");
		for (int c = 0; c < cells.size(); c++) {
			var raw = cells.get(c) == null ? "" : cells.get(c);
			var safe = (!header && isSafeInternationalPhone(raw)) ? raw : sanitizeFormulaCell(raw);
			sb.append("<c r=\"").append(columnLetter(c)).append(rowNumber).append("\" t=\"inlineStr\"");
			if (header) {
				sb.append(" s=\"1\"");
			}
			else {
				sb.append(" s=\"2\"");
			}
			sb.append("><is><t xml:space=\"preserve\">").append(xmlEscape(safe)).append("</t></is></c>");
		}
		sb.append("</row>");
	}

	private static String columnLetter(int index) {
		var sb = new StringBuilder();
		int n = index;
		while (n >= 0) {
			sb.append((char) ('A' + (n % 26)));
			n = n / 26 - 1;
		}
		return sb.reverse().toString();
	}

	private static String sanitizeSheetName(String raw, int fallbackIndex) {
		var cleaned = (raw == null ? "" : raw).replaceAll("[\\\\/?*\\[\\]:]", " ").strip();
		if (cleaned.isEmpty()) {
			return "Sheet" + fallbackIndex;
		}
		return cleaned.length() <= 31 ? cleaned : cleaned.substring(0, 31);
	}

	private static String xmlEscape(String value) {
		var sb = new StringBuilder(value.length() + 16);
		for (int i = 0; i < value.length(); i++) {
			char c = value.charAt(i);
			switch (c) {
				case '&' -> sb.append("&amp;");
				case '<' -> sb.append("&lt;");
				case '>' -> sb.append("&gt;");
				case '"' -> sb.append("&quot;");
				case '\'' -> sb.append("&apos;");
				default -> {
					if (c == '\t' || c == '\n' || c == '\r' || c >= 0x20) {
						sb.append(c);
					}
				}
			}
		}
		return sb.toString();
	}
}
