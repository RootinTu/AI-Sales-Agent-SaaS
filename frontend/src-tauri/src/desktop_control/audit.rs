use crate::desktop_control::DesktopAuditEntry;
use chrono::Local;
use std::fs::{self, OpenOptions};
use std::io::Write;
use std::path::{Path, PathBuf};

fn audit_log_path(app_data_dir: &Path) -> PathBuf {
    app_data_dir.join("logs").join("desktop_audit.jsonl")
}

pub fn truncate_preview(input: &str, max_chars: usize) -> String {
    let count = input.chars().count();
    if count <= max_chars {
        return input.to_string();
    }
    let head: String = input.chars().take(max_chars).collect();
    format!("{head}...(共{count}字符)")
}

pub fn append_audit(app_data_dir: &Path, entry: &DesktopAuditEntry) {
    let path = audit_log_path(app_data_dir);
    if let Some(parent) = path.parent() {
        let _ = fs::create_dir_all(parent);
    }
    let Ok(line) = serde_json::to_string(entry) else {
        return;
    };
    if let Ok(mut file) = OpenOptions::new().create(true).append(true).open(path) {
        let _ = writeln!(file, "{line}");
    }
}

pub fn read_recent_audits(app_data_dir: &Path, limit: usize) -> Vec<DesktopAuditEntry> {
    let path = audit_log_path(app_data_dir);
    let Ok(raw) = fs::read_to_string(path) else {
        return Vec::new();
    };
    let mut entries: Vec<DesktopAuditEntry> = raw
        .lines()
        .filter_map(|line| serde_json::from_str::<DesktopAuditEntry>(line).ok())
        .collect();
    if entries.len() > limit {
        entries = entries.split_off(entries.len() - limit);
    }
    entries.reverse();
    entries
}

pub fn now_iso() -> String {
    Local::now().to_rfc3339()
}
