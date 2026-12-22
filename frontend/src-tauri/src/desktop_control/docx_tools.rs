use chrono::Local;
use quick_xml::escape::{escape, unescape};
use quick_xml::events::Event;
use quick_xml::Reader;
use serde::Serialize;
use std::collections::HashMap;
use std::fs::{File, OpenOptions};
use std::io::{ErrorKind, Read, Write};
use std::path::{Path, PathBuf};
use uuid::Uuid;
use zip::write::SimpleFileOptions;
use zip::{CompressionMethod, ZipArchive, ZipWriter};

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct DocxReadResult {
    pub path: String,
    pub paragraph_count: usize,
    pub table_count: usize,
    pub truncated: bool,
    pub content: String,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct DocxWriteResult {
    pub source_path: String,
    pub output_path: String,
    pub replaced_count: usize,
    pub appended_rows: usize,
    pub appended_paragraphs: usize,
}

fn local_name(bytes: &[u8]) -> &[u8] {
    match bytes.iter().rposition(|&b| b == b':') {
        Some(pos) => &bytes[pos + 1..],
        None => bytes,
    }
}

fn read_document_xml(source_path: &Path) -> Result<String, String> {
    let file = File::open(source_path).map_err(|err| format!("打开 Word 文档失败：{err}"))?;
    let mut archive = ZipArchive::new(file).map_err(|err| format!("解析 .docx 压缩包失败：{err}"))?;
    let mut doc_entry = archive
        .by_name("word/document.xml")
        .map_err(|err| format!("Word 文档缺少 word/document.xml：{err}"))?;
    let mut xml = String::new();
    doc_entry
        .read_to_string(&mut xml)
        .map_err(|err| format!("读取 word/document.xml 失败：{err}"))?;
    Ok(xml)
}

fn next_conflict_candidate(preferred_path: &Path, stamp: &str, attempt: usize) -> PathBuf {
    let parent = preferred_path.parent().unwrap_or_else(|| Path::new("."));
    let stem = preferred_path
        .file_stem()
        .and_then(|s| s.to_str())
        .filter(|s| !s.is_empty())
        .unwrap_or("document");
    let ext = preferred_path
        .extension()
        .and_then(|s| s.to_str())
        .filter(|s| !s.is_empty())
        .unwrap_or("docx");
    if attempt == 0 {
        parent.join(format!("{stem}_{stamp}.{ext}"))
    } else {
        parent.join(format!("{stem}_{stamp}_{attempt}.{ext}"))
    }
}

fn create_new_docx_file(preferred_path: &Path) -> Result<(File, PathBuf), String> {
    match OpenOptions::new()
        .write(true)
        .create_new(true)
        .open(preferred_path)
    {
        Ok(file) => return Ok((file, preferred_path.to_path_buf())),
        Err(err) if err.kind() == ErrorKind::AlreadyExists => {}
        Err(err) => return Err(format!("创建目标 Word 文档失败：{err}")),
    }

    let stamp = Local::now().format("%Y%m%d_%H%M%S").to_string();
    for attempt in 0..1024 {
        let candidate = next_conflict_candidate(preferred_path, &stamp, attempt);
        match OpenOptions::new().write(true).create_new(true).open(&candidate) {
            Ok(file) => return Ok((file, candidate)),
            Err(err) if err.kind() == ErrorKind::AlreadyExists => continue,
            Err(err) => return Err(format!("创建目标 Word 文档失败：{err}")),
        }
    }

    let parent = preferred_path.parent().unwrap_or_else(|| Path::new("."));
    let stem = preferred_path
        .file_stem()
        .and_then(|s| s.to_str())
        .filter(|s| !s.is_empty())
        .unwrap_or("document");
    let ext = preferred_path
        .extension()
        .and_then(|s| s.to_str())
        .filter(|s| !s.is_empty())
        .unwrap_or("docx");
    let unique = Uuid::new_v4().simple().to_string();
    let fallback = parent.join(format!("{stem}_{stamp}_{}.{ext}", &unique[..8]));
    let file = OpenOptions::new()
        .write(true)
        .create_new(true)
        .open(&fallback)
        .map_err(|err| format!("创建目标 Word 文档失败：{err}"))?;
    Ok((file, fallback))
}

fn write_updated_docx(
    source_path: &Path,
    output_path: &Path,
    new_document_xml: &str,
) -> Result<PathBuf, String> {
    let src_file = File::open(source_path).map_err(|err| format!("打开源 Word 文档失败：{err}"))?;
    let mut archive = ZipArchive::new(src_file).map_err(|err| format!("读取源 .docx 失败：{err}"))?;

    let (out_file, actual_path) = create_new_docx_file(output_path)?;
    let write_res = (|| -> Result<(), String> {
        let mut writer = ZipWriter::new(out_file);
        let options = SimpleFileOptions::default().compression_method(CompressionMethod::Deflated);

        for i in 0..archive.len() {
            let mut entry = archive
                .by_index(i)
                .map_err(|err| format!("遍历 .docx 条目失败：{err}"))?;
            let name = entry.name().to_string();
            if entry.is_dir() {
                writer
                    .add_directory(&name, options)
                    .map_err(|err| format!("写入目录条目失败：{err}"))?;
                continue;
            }
            writer
                .start_file(&name, options)
                .map_err(|err| format!("写入文件条目失败：{err}"))?;
            if name == "word/document.xml" {
                writer
                    .write_all(new_document_xml.as_bytes())
                    .map_err(|err| format!("写入新 document.xml 失败：{err}"))?;
            } else {
                let mut buf = Vec::new();
                entry
                    .read_to_end(&mut buf)
                    .map_err(|err| format!("复制 .docx 资源条目失败：{err}"))?;
                writer
                    .write_all(&buf)
                    .map_err(|err| format!("写入 .docx 资源条目失败：{err}"))?;
            }
        }

        writer
            .finish()
            .map_err(|err| format!("封存 .docx 文件失败：{err}"))?;
        Ok(())
    })();

    if let Err(err) = write_res {
        let _ = std::fs::remove_file(&actual_path);
        return Err(err);
    }

    Ok(actual_path)
}

/// 读取 `.docx` 中的全部段落与表格，输出结构化文本（表格转为 Markdown）。
pub fn read_docx(source_path: &Path, max_chars: usize) -> Result<DocxReadResult, String> {
    let xml = read_document_xml(source_path)?;
    let mut reader = Reader::from_str(&xml);
    reader.config_mut().trim_text(false);

    let mut in_table = false;
    let mut in_row = false;
    let mut in_cell = false;
    let mut in_para = false;
    let mut in_text = false;

    let mut current_para = String::new();
    let mut current_cell = String::new();
    let mut current_row: Vec<String> = Vec::new();
    let mut current_table: Vec<Vec<String>> = Vec::new();

    let mut blocks: Vec<String> = Vec::new();
    let mut paragraph_count = 0usize;
    let mut table_count = 0usize;

    loop {
        match reader.read_event() {
            Ok(Event::Start(e)) => match local_name(e.name().as_ref()) {
                b"tbl" => {
                    in_table = true;
                    current_table.clear();
                }
                b"tr" if in_table => {
                    in_row = true;
                    current_row.clear();
                }
                b"tc" if in_row => {
                    in_cell = true;
                    current_cell.clear();
                }
                b"p" => {
                    in_para = true;
                    current_para.clear();
                }
                b"t" if in_para => {
                    in_text = true;
                }
                b"tab" if in_para => {
                    current_para.push('\t');
                }
                b"br" | b"cr" if in_para => {
                    current_para.push('\n');
                }
                _ => {}
            },
            Ok(Event::Empty(e)) => match local_name(e.name().as_ref()) {
                b"tab" if in_para => {
                    current_para.push('\t');
                }
                b"br" | b"cr" if in_para => {
                    current_para.push('\n');
                }
                _ => {}
            },
            Ok(Event::Text(e)) if in_text => {
                let decoded = e
                    .decode()
                    .map_err(|err| format!("解码 Word 文本失败：{err}"))?;
                let plain = unescape(&decoded).map_err(|err| format!("反转义 Word 文本失败：{err}"))?;
                current_para.push_str(&plain);
            }
            Ok(Event::End(e)) => match local_name(e.name().as_ref()) {
                b"t" => {
                    in_text = false;
                }
                b"p" => {
                    in_para = false;
                    let text = current_para.trim().to_string();
                    if in_cell {
                        if !text.is_empty() {
                            if !current_cell.is_empty() {
                                current_cell.push(' ');
                            }
                            current_cell.push_str(&text.replace('\n', " "));
                        }
                    } else if !text.is_empty() {
                        paragraph_count += 1;
                        blocks.push(format!("[P{paragraph_count}] {text}"));
                    }
                }
                b"tc" if in_row => {
                    in_cell = false;
                    current_row.push(current_cell.trim().replace('|', "\\|"));
                }
                b"tr" if in_table => {
                    in_row = false;
                    if !current_row.is_empty() {
                        current_table.push(current_row.clone());
                    }
                }
                b"tbl" => {
                    in_table = false;
                    if !current_table.is_empty() {
                        table_count += 1;
                        blocks.push(format_markdown_table(table_count, &current_table));
                    }
                }
                _ => {}
            },
            Ok(Event::Eof) => break,
            Err(err) => return Err(format!("解析 Word XML 失败：{err}")),
            _ => {}
        }
    }

    let joined = blocks.join("\n\n");
    let mut truncated = false;
    let content = if joined.chars().count() > max_chars {
        truncated = true;
        let head: String = joined.chars().take(max_chars).collect();
        format!("{head}\n\n...(正文已截断)")
    } else {
        joined
    };

    Ok(DocxReadResult {
        path: source_path.to_string_lossy().to_string(),
        paragraph_count,
        table_count,
        truncated,
        content,
    })
}

fn format_markdown_table(table_index: usize, rows: &[Vec<String>]) -> String {
    let cols = rows.iter().map(Vec::len).max().unwrap_or(0);
    if cols == 0 {
        return String::new();
    }
    let mut lines = vec![format!("[Table {table_index}]")];
    for (row_idx, row) in rows.iter().enumerate() {
        let mut padded = row.clone();
        padded.resize(cols, String::new());
        lines.push(format!("| {} |", padded.join(" | ")));
        if row_idx == 0 {
            let sep = vec!["---"; cols].join(" | ");
            lines.push(format!("| {sep} |"));
        }
    }
    lines.join("\n")
}

#[derive(Clone, Copy)]
struct SpanRange {
    open_end: usize,
    close_start: usize,
    open_start: usize,
}

fn find_tag_ranges(slice: &str, open_prefix: &str, close_tag: &str) -> Vec<SpanRange> {
    let mut out = Vec::new();
    let mut cursor = 0usize;
    while let Some(rel_start) = slice[cursor..].find(open_prefix) {
        let abs_start = cursor + rel_start;
        let after_prefix = abs_start + open_prefix.len();
        let Some(next_byte) = slice.as_bytes().get(after_prefix).copied() else {
            break;
        };
        if next_byte != b'>' && next_byte != b' ' && next_byte != b'/' {
            cursor = after_prefix;
            continue;
        }
        let Some(rel_gt) = slice[abs_start..].find('>') else {
            break;
        };
        let gt_pos = abs_start + rel_gt;
        if gt_pos > abs_start && slice.as_bytes()[gt_pos - 1] == b'/' {
            // 自闭合空标签 <w:t/> 不包含文本
            cursor = gt_pos + 1;
            continue;
        }
        let open_end = gt_pos + 1;
        let Some(rel_close) = slice[open_end..].find(close_tag) else {
            break;
        };
        let close_start = open_end + rel_close;
        out.push(SpanRange {
            open_start: abs_start,
            open_end,
            close_start,
        });
        cursor = close_start + close_tag.len();
    }
    out
}

/// 在每个 `<w:p>` 内将跨 `<w:r>` 拆分的 `<w:t>` 合并比对替换，保留首 Run 样式并确保合法 XML 转义。
fn replace_across_paragraphs(xml: &str, replacements: &HashMap<String, String>) -> (String, usize) {
    if replacements.is_empty() {
        return (xml.to_string(), 0);
    }

    let mut result = String::with_capacity(xml.len() + 256);
    let mut cursor = 0usize;
    let mut total_replaced = 0usize;

    while let Some(rel_p_start) = xml[cursor..].find("<w:p") {
        let p_start = cursor + rel_p_start;
        let after_tag = p_start + 4;
        let next_b = xml.as_bytes().get(after_tag).copied().unwrap_or(b'>');
        if next_b != b'>' && next_b != b' ' && next_b != b'/' {
            result.push_str(&xml[cursor..after_tag]);
            cursor = after_tag;
            continue;
        }
        let Some(rel_p_gt) = xml[p_start..].find('>') else {
            break;
        };
        let p_gt = p_start + rel_p_gt;
        if xml.as_bytes()[p_gt - 1] == b'/' {
            result.push_str(&xml[cursor..=p_gt]);
            cursor = p_gt + 1;
            continue;
        }
        let Some(rel_p_end) = xml[p_gt + 1..].find("</w:p>") else {
            break;
        };
        let p_end = p_gt + 1 + rel_p_end + "</w:p>".len();

        result.push_str(&xml[cursor..p_start]);
        let para_slice = &xml[p_start..p_end];
        let (updated_para, count) = replace_inside_paragraph(para_slice, replacements);
        total_replaced += count;
        result.push_str(&updated_para);
        cursor = p_end;
    }

    result.push_str(&xml[cursor..]);
    (result, total_replaced)
}

fn ensure_xml_space_preserve(open_tag: &str) -> String {
    if open_tag.contains("xml:space") {
        open_tag.to_string()
    } else if let Some(prefix) = open_tag.strip_suffix('>') {
        format!(r#"{prefix} xml:space="preserve">"#)
    } else {
        open_tag.to_string()
    }
}

/// 在每个 `<w:p>` 内支持跨 `<w:r>` 匹配替换，但仅改写命中占位符所跨越的 `<w:t>`，
/// 完整保留同段落中所有未命中 Run 及边界未命中前后缀的原始 `<w:rPr>` 格式。
fn replace_inside_paragraph(para_xml: &str, replacements: &HashMap<String, String>) -> (String, usize) {
    let t_spans = find_tag_ranges(para_xml, "<w:t", "</w:t>");
    if t_spans.is_empty() {
        return (para_xml.to_string(), 0);
    }

    let original_segments: Vec<String> = t_spans
        .iter()
        .map(|span| {
            let raw_inner = &para_xml[span.open_end..span.close_start];
            unescape(raw_inner)
                .map(|c| c.into_owned())
                .unwrap_or_else(|_| raw_inner.to_string())
        })
        .collect();
    let mut segments = original_segments.clone();

    let mut ordered_rules: Vec<(&String, &String)> = replacements
        .iter()
        .filter(|(needle, _)| !needle.is_empty())
        .collect();
    ordered_rules.sort_by(|a, b| b.0.len().cmp(&a.0.len()).then_with(|| a.0.cmp(b.0)));

    let mut hits = 0usize;
    for (needle, val) in ordered_rules {
        let mut search_from = 0usize;
        loop {
            let mut combined = String::new();
            let mut offsets: Vec<(usize, usize)> = Vec::with_capacity(segments.len());
            for seg in &segments {
                let start = combined.len();
                combined.push_str(seg);
                let end = combined.len();
                offsets.push((start, end));
            }
            if search_from >= combined.len() {
                break;
            }
            let Some(rel) = combined[search_from..].find(needle.as_str()) else {
                break;
            };
            let match_start = search_from + rel;
            let match_end = match_start + needle.len();

            let Some(start_idx) = offsets
                .iter()
                .position(|&(s, e)| s <= match_start && match_start < e)
            else {
                break;
            };
            let Some(end_idx) = offsets
                .iter()
                .position(|&(s, e)| s < match_end && match_end <= e)
            else {
                break;
            };

            let prefix = segments[start_idx][..(match_start - offsets[start_idx].0)].to_string();
            let suffix = segments[end_idx][(match_end - offsets[end_idx].0)..].to_string();

            if start_idx == end_idx {
                segments[start_idx] = format!("{prefix}{val}{suffix}");
            } else {
                segments[start_idx] = format!("{prefix}{val}");
                for seg in &mut segments[(start_idx + 1)..end_idx] {
                    seg.clear();
                }
                segments[end_idx] = suffix;
            }

            hits += 1;
            search_from = match_start + val.len();
        }
    }

    if hits == 0 {
        return (para_xml.to_string(), 0);
    }

    let mut rebuilt = String::with_capacity(para_xml.len() + 64);
    let mut prev = 0usize;
    for (idx, span) in t_spans.iter().enumerate() {
        if segments[idx] == original_segments[idx] {
            continue;
        }
        rebuilt.push_str(&para_xml[prev..span.open_start]);
        let open_tag = &para_xml[span.open_start..span.open_end];
        if segments[idx].is_empty() {
            rebuilt.push_str(open_tag);
        } else {
            rebuilt.push_str(&ensure_xml_space_preserve(open_tag));
            rebuilt.push_str(&escape(&segments[idx]));
        }
        prev = span.close_start;
    }
    rebuilt.push_str(&para_xml[prev..]);
    (rebuilt, hits)
}

fn append_rows_to_table(xml: &str, rows: &[Vec<String>], table_index: Option<usize>) -> Result<(String, usize), String> {
    if rows.is_empty() {
        return Ok((xml.to_string(), 0));
    }

    let tbl_ranges = find_tag_ranges(xml, "<w:tbl", "</w:tbl>");
    if tbl_ranges.is_empty() {
        return Err("当前 Word 模板中未找到表格，无法追加表格行。".to_string());
    }
    let idx = table_index.unwrap_or(tbl_ranges.len() - 1);
    let target_tbl = tbl_ranges
        .get(idx)
        .ok_or_else(|| format!("指定的表格索引 {idx} 超出范围（共 {} 个表格）。", tbl_ranges.len()))?;

    let tbl_slice = &xml[target_tbl.open_start..target_tbl.close_start + "</w:tbl>".len()];
    let tr_ranges = find_tag_ranges(tbl_slice, "<w:tr", "</w:tr>");
    let template_tr_range = tr_ranges
        .last()
        .ok_or_else(|| "目标表格中缺少可复用的行模板。".to_string())?;
    let template_tr = &tbl_slice[template_tr_range.open_start..template_tr_range.close_start + "</w:tr>".len()];

    let mut appended_xml = String::new();
    for row_values in rows {
        appended_xml.push_str(&populate_tr_cells(template_tr, row_values));
    }

    let insert_pos = target_tbl.close_start;
    let mut out = String::with_capacity(xml.len() + appended_xml.len());
    out.push_str(&xml[..insert_pos]);
    out.push_str(&appended_xml);
    out.push_str(&xml[insert_pos..]);
    Ok((out, rows.len()))
}

fn populate_tr_cells(template_tr: &str, row_values: &[String]) -> String {
    let tc_ranges = find_tag_ranges(template_tr, "<w:tc", "</w:tc>");
    if tc_ranges.is_empty() {
        return template_tr.to_string();
    }

    let mut out = String::with_capacity(template_tr.len() + 128);
    let mut prev = 0usize;
    for (cell_idx, tc) in tc_ranges.iter().enumerate() {
        out.push_str(&template_tr[prev..tc.open_end]);
        let cell_inner = &template_tr[tc.open_end..tc.close_start];
        let val = row_values.get(cell_idx).map(String::as_str).unwrap_or("");
        out.push_str(&set_cell_text(cell_inner, val));
        prev = tc.close_start;
    }
    out.push_str(&template_tr[prev..]);
    out
}

fn set_cell_text(cell_inner: &str, value: &str) -> String {
    let t_spans = find_tag_ranges(cell_inner, "<w:t", "</w:t>");
    if t_spans.is_empty() {
        if let Some(p_end) = cell_inner.find("</w:p>") {
            let mut out = String::new();
            out.push_str(&cell_inner[..p_end]);
            out.push_str(r#"<w:r><w:t xml:space="preserve">"#);
            out.push_str(&escape(value));
            out.push_str("</w:t></w:r>");
            out.push_str(&cell_inner[p_end..]);
            return out;
        }
        return cell_inner.to_string();
    }

    let first = t_spans[0];
    let first_open = &cell_inner[first.open_start..first.open_end];
    let mut out = String::new();
    out.push_str(&cell_inner[..first.open_start]);
    if first_open.contains("xml:space") {
        out.push_str(first_open);
    } else {
        out.push_str(r#"<w:t xml:space="preserve">"#);
    }
    out.push_str(&escape(value));

    let mut prev = first.close_start;
    for span in &t_spans[1..] {
        out.push_str(&cell_inner[prev..span.open_end]);
        prev = span.close_start;
    }
    out.push_str(&cell_inner[prev..]);
    out
}

fn append_paragraphs_to_body(xml: &str, paragraphs: &[String]) -> Result<(String, usize), String> {
    if paragraphs.is_empty() {
        return Ok((xml.to_string(), 0));
    }
    let mut paras_xml = String::new();
    for para in paragraphs {
        paras_xml.push_str(r#"<w:p><w:r><w:t xml:space="preserve">"#);
        paras_xml.push_str(&escape(para));
        paras_xml.push_str("</w:t></w:r></w:p>");
    }

    // 若存在 <w:sectPr>，必须插在其前面以保持 OOXML Schema 合法
    let insert_pos = if let Some(sect_pos) = xml.rfind("<w:sectPr") {
        sect_pos
    } else if let Some(body_end) = xml.rfind("</w:body>") {
        body_end
    } else {
        return Err("Word 文档缺少 </w:body> 结束标签。".to_string());
    };

    let mut out = String::with_capacity(xml.len() + paras_xml.len());
    out.push_str(&xml[..insert_pos]);
    out.push_str(&paras_xml);
    out.push_str(&xml[insert_pos..]);
    Ok((out, paragraphs.len()))
}

pub fn fill_docx_template(
    source_path: &Path,
    output_path: &Path,
    replacements: &HashMap<String, String>,
    append_table_rows: &[Vec<String>],
    table_index: Option<usize>,
) -> Result<DocxWriteResult, String> {
    let xml = read_document_xml(source_path)?;
    let (after_replace, replaced_count) = replace_across_paragraphs(&xml, replacements);
    let (after_rows, appended_rows) = append_rows_to_table(&after_replace, append_table_rows, table_index)?;
    let actual_output = write_updated_docx(source_path, output_path, &after_rows)?;

    Ok(DocxWriteResult {
        source_path: source_path.to_string_lossy().to_string(),
        output_path: actual_output.to_string_lossy().to_string(),
        replaced_count,
        appended_rows,
        appended_paragraphs: 0,
    })
}

pub fn edit_docx(
    source_path: &Path,
    output_path: &Path,
    replacements: &HashMap<String, String>,
    append_paragraphs: &[String],
) -> Result<DocxWriteResult, String> {
    let xml = read_document_xml(source_path)?;
    let (after_replace, replaced_count) = replace_across_paragraphs(&xml, replacements);
    let (after_append, appended_paragraphs) = append_paragraphs_to_body(&after_replace, append_paragraphs)?;
    let actual_output = write_updated_docx(source_path, output_path, &after_append)?;

    Ok(DocxWriteResult {
        source_path: source_path.to_string_lossy().to_string(),
        output_path: actual_output.to_string_lossy().to_string(),
        replaced_count,
        appended_rows: 0,
        appended_paragraphs,
    })
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::fs;
    use std::path::PathBuf;
    use std::time::{SystemTime, UNIX_EPOCH};

    fn make_sample_docx(path: &Path) {
        let file = File::create(path).unwrap();
        let mut writer = ZipWriter::new(file);
        let opt = SimpleFileOptions::default().compression_method(CompressionMethod::Deflated);

        let ct = concat!(
            r#"<?xml version="1.0" encoding="UTF-8"?>"#,
            r#"<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">"#,
            r#"<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>"#,
            r#"<Default Extension="xml" ContentType="application/xml"/>"#,
            r#"<Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>"#,
            r#"</Types>"#
        );
        let rels = concat!(
            r#"<?xml version="1.0" encoding="UTF-8"?>"#,
            r#"<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">"#,
            r#"<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/>"#,
            r#"</Relationships>"#
        );
        // 故意将 {{customer_name}} 拆进两个 <w:r>，验证跨 Run 替换
        let doc = concat!(
            r#"<?xml version="1.0" encoding="UTF-8"?>"#,
            r#"<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body>"#,
            r#"<w:p><w:r><w:t>客户名称：{{customer_</w:t></w:r><w:r><w:t>name}}</w:t></w:r></w:p>"#,
            r#"<w:tbl><w:tr><w:tc><w:p><w:r><w:t>产品</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>单价</w:t></w:r></w:p></w:tc></w:tr>"#,
            r#"<w:tr><w:tc><w:p><w:r><w:t>占位产品</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>0</w:t></w:r></w:p></w:tc></w:tr></w:tbl>"#,
            r#"<w:sectPr/></w:body></w:document>"#
        );

        writer.start_file("[Content_Types].xml", opt).unwrap();
        writer.write_all(ct.as_bytes()).unwrap();
        writer.start_file("_rels/.rels", opt).unwrap();
        writer.write_all(rels.as_bytes()).unwrap();
        writer.start_file("word/document.xml", opt).unwrap();
        writer.write_all(doc.as_bytes()).unwrap();
        writer.finish().unwrap();
    }

    fn temp_dir(tag: &str) -> PathBuf {
        let nanos = SystemTime::now().duration_since(UNIX_EPOCH).unwrap().as_nanos();
        let dir = std::env::temp_dir().join(format!("ocu-docx-{tag}-{nanos}"));
        fs::create_dir_all(&dir).unwrap();
        dir
    }

    #[test]
    fn reads_fills_across_runs_and_appends_table_and_paragraphs() {
        let dir = temp_dir("rw");
        let src = dir.join("template.docx");
        let out_fill = dir.join("filled.docx");
        let out_edit = dir.join("edited.docx");
        make_sample_docx(&src);

        let read_res = read_docx(&src, 10_000).unwrap();
        assert_eq!(read_res.paragraph_count, 1);
        assert_eq!(read_res.table_count, 1);
        assert!(read_res.content.contains("客户名称：{{customer_name}}"));
        assert!(read_res.content.contains("| 产品 | 单价 |"));

        let mut map = HashMap::new();
        map.insert("{{customer_name}}".to_string(), "和成科技股份有限公司".to_string());
        let rows = vec![vec!["智能阀门".to_string(), "12800".to_string()]];
        let fill_res = fill_docx_template(&src, &out_fill, &map, &rows, None).unwrap();
        assert_eq!(fill_res.replaced_count, 1);
        assert_eq!(fill_res.appended_rows, 1);

        let after_fill = read_docx(&out_fill, 10_000).unwrap();
        assert!(after_fill.content.contains("客户名称：和成科技股份有限公司"));
        assert!(after_fill.content.contains("| 智能阀门 | 12800 |"));

        let mut edit_map = HashMap::new();
        edit_map.insert("和成科技股份有限公司".to_string(), "和成科技（VIP）".to_string());
        let extra_paras = vec!["备注：含税报价有效期 30 天。".to_string()];
        let edit_res = edit_docx(&out_fill, &out_edit, &edit_map, &extra_paras).unwrap();
        assert_eq!(edit_res.replaced_count, 1);
        assert_eq!(edit_res.appended_paragraphs, 1);

        let after_edit = read_docx(&out_edit, 10_000).unwrap();
        assert!(after_edit.content.contains("客户名称：和成科技（VIP）"));
        assert!(after_edit.content.contains("备注：含税报价有效期 30 天。"));

        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn atomic_docx_output_never_truncates_existing_or_source_under_name_and_concurrent_conflicts() {
        let dir = temp_dir("atomic-conflict");
        let src = dir.join("template.docx");
        let existing = dir.join("filled.docx");
        make_sample_docx(&src);
        let original_src_bytes = fs::read(&src).unwrap();
        fs::write(&existing, b"existing-file-must-stay-intact").unwrap();

        let mut map = HashMap::new();
        map.insert("{{customer_name}}".to_string(), "和成科技".to_string());

        // 同名冲突：指向已有目标文件，不能截断已有文件，而是原子生成新文件
        let single_res = fill_docx_template(&src, &existing, &map, &[], None).unwrap();
        assert_ne!(PathBuf::from(&single_res.output_path), existing);
        assert_eq!(fs::read(&existing).unwrap(), b"existing-file-must-stay-intact");
        assert_eq!(fs::read(&src).unwrap(), original_src_bytes);
        assert!(read_docx(Path::new(&single_res.output_path), 10_000)
            .unwrap()
            .content
            .contains("客户名称：和成科技"));

        // 即使直接传入源文件路径，也不能截断源文件
        let same_src_res = fill_docx_template(&src, &src, &map, &[], None).unwrap();
        assert_ne!(PathBuf::from(&same_src_res.output_path), src);
        assert_eq!(fs::read(&src).unwrap(), original_src_bytes);

        // 并发冲突：8 个线程同时写入同一首选输出路径，均成功且产出互不覆盖的独立文档
        let concurrent_target = dir.join("concurrent.docx");
        let handles: Vec<_> = (0..8)
            .map(|idx| {
                let src_c = src.clone();
                let target_c = concurrent_target.clone();
                std::thread::spawn(move || {
                    let mut m = HashMap::new();
                    m.insert("{{customer_name}}".to_string(), format!("并发客户{idx}"));
                    fill_docx_template(&src_c, &target_c, &m, &[], None).unwrap()
                })
            })
            .collect();

        let mut unique_paths = std::collections::HashSet::new();
        for handle in handles {
            let res = handle.join().unwrap();
            assert!(unique_paths.insert(res.output_path.clone()));
            let read_back = read_docx(Path::new(&res.output_path), 10_000).unwrap();
            assert!(read_back.content.contains("并发客户"));
        }
        assert_eq!(unique_paths.len(), 8);
        assert_eq!(fs::read(&src).unwrap(), original_src_bytes);
        assert_eq!(fs::read(&existing).unwrap(), b"existing-file-must-stay-intact");

        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn cross_run_replacement_preserves_unmatched_run_formatting() {
        let para = concat!(
            r#"<w:p>"#,
            r#"<w:r><w:rPr><w:b/></w:rPr><w:t>客户名称：</w:t></w:r>"#,
            r#"<w:r><w:rPr><w:color w:val="FF0000"/></w:rPr><w:t>甲方：{{customer_</w:t></w:r>"#,
            r#"<w:r><w:rPr><w:u w:val="single"/></w:rPr><w:t>name}}（保密）</w:t></w:r>"#,
            r#"<w:r><w:rPr><w:i/></w:rPr><w:t>——最终版</w:t></w:r>"#,
            r#"</w:p>"#
        );
        let mut map = HashMap::new();
        map.insert("{{customer_name}}".to_string(), "和成科技".to_string());

        let (updated, hits) = replace_across_paragraphs(para, &map);
        assert_eq!(hits, 1);
        // 未命中的首尾 Run 格式与内容完全原样保留
        assert!(updated.contains(r#"<w:r><w:rPr><w:b/></w:rPr><w:t>客户名称：</w:t></w:r>"#));
        assert!(updated.contains(r#"<w:r><w:rPr><w:i/></w:rPr><w:t>——最终版</w:t></w:r>"#));
        // 命中占位符落入起始 Run 并保留其红色格式，末尾 Run 保留未命中后缀及下划线格式
        assert!(updated.contains(r#"<w:r><w:rPr><w:color w:val="FF0000"/></w:rPr><w:t xml:space="preserve">甲方：和成科技</w:t></w:r>"#));
        assert!(updated.contains(r#"<w:r><w:rPr><w:u w:val="single"/></w:rPr><w:t xml:space="preserve">（保密）</w:t></w:r>"#));
    }
}
