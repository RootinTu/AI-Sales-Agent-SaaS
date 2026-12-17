use serde::Serialize;

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct AxTrimStats {
    pub original_chars: usize,
    pub trimmed_chars: usize,
    pub dropped_empty_cells: usize,
    pub dropped_excess_lines: usize,
    pub trimmed: bool,
}

fn is_excel_context(app: &str, raw_text: &str) -> bool {
    let lower_app = app.to_lowercase();
    lower_app.contains("excel") || raw_text.contains("App: EXCEL.") || raw_text.contains(" - Excel")
}

fn is_empty_excel_cell_line(trimmed_line: &str) -> bool {
    if trimmed_line.contains("Value:") {
        return false;
    }
    if !trimmed_line.contains("Secondary Actions: Invoke, Select, SetValue") {
        return false;
    }
    let mut parts = trimmed_line.split_whitespace();
    let Some(idx) = parts.next() else {
        return false;
    };
    let Some(role) = parts.next() else {
        return false;
    };
    let Some(coord) = parts.next() else {
        return false;
    };
    if !idx.chars().all(|c| c.is_ascii_digit()) || role != "项" {
        return false;
    }
    // 典型 Excel 单元格坐标格式：1-3 个大写字母 + 1-7 位数字（如 A4 / B29 / AA102）
    let letters_end = coord.bytes().take_while(|b| b.is_ascii_uppercase()).count();
    letters_end >= 1
        && letters_end <= 3
        && coord.len() > letters_end
        && coord[letters_end..].bytes().all(|b| b.is_ascii_digit())
}

/// 对 `get_app_state` 返回的巨大 UIA 控件树做智能瘦身，尤其避免 Excel 空白网格撑爆上下文。
pub fn trim_ax_output(app: &str, raw_text: &str, max_chars: usize) -> (String, AxTrimStats) {
    let original_chars = raw_text.len();
    let excel = is_excel_context(app, raw_text);

    if original_chars <= max_chars && !excel {
        return (
            raw_text.to_string(),
            AxTrimStats {
                original_chars,
                trimmed_chars: original_chars,
                dropped_empty_cells: 0,
                dropped_excess_lines: 0,
                trimmed: false,
            },
        );
    }

    let mut header_lines = Vec::new();
    let mut tail_markers = Vec::new();
    let mut body_lines = Vec::new();
    let mut dropped_empty_cells = 0usize;
    let mut empty_cell_samples = Vec::new();

    for (idx, line) in raw_text.lines().enumerate() {
        let trimmed = line.trim();
        if idx < 3 {
            header_lines.push(line.to_string());
            continue;
        }
        if trimmed.starts_with("The focused UI element is ")
            || trimmed.starts_with("Screenshot ")
        {
            tail_markers.push(line.to_string());
            continue;
        }
        if excel && is_empty_excel_cell_line(trimmed) {
            dropped_empty_cells += 1;
            if empty_cell_samples.len() < 8 {
                empty_cell_samples.push(line.to_string());
            }
            continue;
        }
        body_lines.push(line.to_string());
    }

    let mut result = String::new();
    for h in &header_lines {
        result.push_str(h);
        result.push('\n');
    }

    let reserve = 700;
    let budget = max_chars.saturating_sub(reserve);
    let mut dropped_excess_lines = 0usize;
    for line in &body_lines {
        if result.len() + line.len() + 1 <= budget {
            result.push_str(line);
            result.push('\n');
        } else {
            dropped_excess_lines += 1;
        }
    }

    if !empty_cell_samples.is_empty() {
        result.push_str("\n[已保留少量空白单元格定位样本，其余空白单元格已折叠]:\n");
        for sample in &empty_cell_samples {
            result.push_str(sample);
            result.push('\n');
        }
    }

    for marker in &tail_markers {
        result.push('\n');
        result.push_str(marker);
    }

    let trimmed_flag = dropped_empty_cells > 0 || dropped_excess_lines > 0;
    if trimmed_flag {
        result.push_str(&format!(
            "\n\n[AX树已智能裁剪: 原 {} 字符 -> 现 {} 字符，折叠空白单元格 {} 行，截断冗余节点 {} 行]",
            original_chars,
            result.len(),
            dropped_empty_cells,
            dropped_excess_lines
        ));
    }

    let trimmed_chars = result.len();
    (
        result,
        AxTrimStats {
            original_chars,
            trimmed_chars,
            dropped_empty_cells,
            dropped_excess_lines,
            trimmed: trimmed_flag,
        },
    )
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn trims_excel_empty_cells_while_preserving_values_and_formula_bar() {
        let mut raw = String::from(
            "App=EXCEL (pid 100)\nWindow: \"poc_quote.xlsx - Excel\", App: EXCEL.\n\t0 窗口 poc_quote.xlsx - Excel\n",
        );
        raw.push_str("\t202 编辑 编辑栏 Frame: {x: 209, y: 181, width: 1710, height: 43}\n");
        raw.push_str("\t285 项 A2 Value: SKU-001 Secondary Actions: Invoke, Select, SetValue Frame: {x: 30, y: 262, width: 72, height: 19}\n");
        for n in 300..500 {
            raw.push_str(&format!(
                "\t{n} 项 B{n} Secondary Actions: Invoke, Select, SetValue Frame: {{x: 102, y: 600, width: 72, height: 19}}\n"
            ));
        }
        raw.push_str("\nThe focused UI element is 项 A1.\n");

        let (trimmed, stats) = trim_ax_output("EXCEL", &raw, 12_000);
        assert!(stats.trimmed);
        assert_eq!(stats.dropped_empty_cells, 200);
        assert!(trimmed.contains("编辑 编辑栏"));
        assert!(trimmed.contains("Value: SKU-001"));
        assert!(trimmed.contains("The focused UI element is 项 A1."));
        assert!(trimmed.len() < raw.len());
    }
}
