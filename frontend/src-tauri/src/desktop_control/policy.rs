use crate::desktop_control::DesktopControlPolicy;
use chrono::Local;
use std::collections::HashSet;
use std::fs;
use std::path::{Component, Path, PathBuf};

const POLICY_FILE_NAME: &str = "desktop_control_policy.json";

/// 硬编码高危进程黑名单（小写、去 `.exe` 后缀比对），任何配置均不可放行。
const BLOCKED_APPS: &[&str] = &[
    "cmd",
    "powershell",
    "pwsh",
    "wt",
    "windowsterminal",
    "wsl",
    "bash",
    "sh",
    "regedit",
    "taskmgr",
    "mmc",
    "control",
    "systemsettings",
    "mstsc",
    "secpol",
    "gpedit",
    "1password",
    "bitwarden",
    "keepass",
    "keepassxc",
    "lastpass",
    "sechealthui",
    "defender",
];

/// 硬编码高危热键黑名单（规范化为小写 `+` 分隔）。
const BLOCKED_HOTKEYS: &[&str] = &[
    "win+r",
    "super+r",
    "win+x",
    "super+x",
    "win+l",
    "super+l",
    "alt+f4",
    "ctrl+alt+del",
    "ctrl+alt+delete",
    "ctrl+shift+esc",
    "shift+delete",
    "shift+del",
];

const ALLOWED_DOC_EXTENSIONS: &[&str] = &["docx", "xlsx", "csv", "pdf", "txt"];

pub fn policy_file_path(app_data_dir: &Path) -> PathBuf {
    app_data_dir.join(POLICY_FILE_NAME)
}

pub fn load_policy(app_data_dir: &Path) -> Result<DesktopControlPolicy, String> {
    let path = policy_file_path(app_data_dir);
    if !path.exists() {
        return Ok(DesktopControlPolicy::default());
    }
    let raw = fs::read_to_string(&path).map_err(|err| format!("读取桌面操作策略失败：{err}"))?;
    let mut parsed: DesktopControlPolicy =
        serde_json::from_str(&raw).map_err(|err| format!("解析桌面操作策略失败：{err}"))?;
    normalize_policy(&mut parsed);
    Ok(parsed)
}

pub fn save_policy(
    app_data_dir: &Path,
    mut policy: DesktopControlPolicy,
) -> Result<DesktopControlPolicy, String> {
    normalize_policy(&mut policy);
    fs::create_dir_all(app_data_dir).map_err(|err| format!("创建桌面配置目录失败：{err}"))?;
    let content =
        serde_json::to_string_pretty(&policy).map_err(|err| format!("序列化桌面策略失败：{err}"))?;
    fs::write(policy_file_path(app_data_dir), content)
        .map_err(|err| format!("保存桌面操作策略失败：{err}"))?;
    Ok(policy)
}

pub fn normalize_policy(policy: &mut DesktopControlPolicy) {
    let mut seen_apps = HashSet::new();
    policy.allowed_apps = policy
        .allowed_apps
        .drain(..)
        .map(|s| s.trim().to_string())
        .filter(|s| !s.is_empty() && !is_blocked_app(s))
        .filter(|s| seen_apps.insert(normalize_app_token(s)))
        .collect();

    let mut seen_dirs = HashSet::new();
    policy.allowed_directories = policy
        .allowed_directories
        .drain(..)
        .map(|s| s.trim().to_string())
        .filter(|s| !s.is_empty())
        .filter(|s| seen_dirs.insert(s.to_lowercase()))
        .collect();

    policy.approval_mode = match policy.approval_mode.trim().to_uppercase().as_str() {
        "SESSION_APP" => "SESSION_APP".to_string(),
        _ => "STRICT".to_string(),
    };
}

pub fn normalize_app_token(raw: &str) -> String {
    let trimmed = raw.trim().to_lowercase();
    let base = trimmed
        .rsplit(['\\', '/'])
        .next()
        .unwrap_or(&trimmed);
    base.strip_suffix(".exe").unwrap_or(base).to_string()
}

pub fn is_blocked_app(app: &str) -> bool {
    let token = normalize_app_token(app);
    BLOCKED_APPS.iter().any(|&blocked| blocked == token)
}

pub fn is_app_allowed(policy: &DesktopControlPolicy, app: &str) -> Result<(), String> {
    if !policy.enabled {
        return Err("本机电脑操作未开启，请先在桌面端设置中启用该功能。".to_string());
    }
    if is_blocked_app(app) {
        return Err(format!("安全策略禁止操作高危系统应用「{}」。", app));
    }
    let target_token = normalize_app_token(app);
    let matched = policy.allowed_apps.iter().any(|allowed| {
        let allowed_token = normalize_app_token(allowed);
        allowed_token == target_token
            || target_token.contains(&allowed_token)
            || allowed_token.contains(&target_token)
    });
    if !matched {
        return Err(format!(
            "应用「{}」不在当前授权白名单内，请先在桌面端设置中放行。",
            app
        ));
    }
    Ok(())
}

pub fn normalize_hotkey(raw: &str) -> String {
    let mut parts: Vec<String> = raw
        .split('+')
        .map(|part| part.trim().to_lowercase())
        .filter(|part| !part.is_empty())
        .map(|part| match part.as_str() {
            "control" | "ctrl" => "ctrl".to_string(),
            "meta" | "cmd" | "command" | "windows" | "win" => "win".to_string(),
            "del" | "delete" => "delete".to_string(),
            "escape" | "esc" => "esc".to_string(),
            other => other.to_string(),
        })
        .collect();
    if parts.len() > 1 {
        let last = parts.pop().unwrap_or_default();
        parts.sort();
        parts.push(last);
    }
    parts.join("+")
}

pub fn validate_hotkey(raw: &str) -> Result<(), String> {
    let normalized = normalize_hotkey(raw);
    for &blocked in BLOCKED_HOTKEYS {
        if normalize_hotkey(blocked) == normalized {
            return Err(format!("安全策略禁止触发系统级热键「{}」。", raw));
        }
    }
    Ok(())
}

/// 过滤 `list_apps` 返回行：剔除系统黑名单与未在白名单内的应用。
pub fn filter_list_apps_text(policy: &DesktopControlPolicy, raw_text: &str) -> String {
    let mut kept = Vec::new();
    for line in raw_text.lines() {
        let trimmed = line.trim();
        if trimmed.is_empty() {
            continue;
        }
        let app_name = trimmed.split(" -- ").next().unwrap_or(trimmed).trim();
        if is_blocked_app(app_name) {
            continue;
        }
        if is_app_allowed(policy, app_name).is_ok() {
            kept.push(trimmed.to_string());
        }
    }
    if kept.is_empty() {
        "当前白名单内没有正在运行的桌面应用。".to_string()
    } else {
        kept.join("\n")
    }
}

pub fn is_high_risk_tool(tool_name: &str) -> bool {
    !matches!(
        tool_name,
        "desktop.list_apps"
            | "desktop.get_app_state"
            | "desktop.docx_read"
            | "desktop.open_file"
    )
}

fn contains_parent_dir(path: &Path) -> bool {
    path.components()
        .any(|c| matches!(c, Component::ParentDir))
}

fn normalize_path_for_prefix(path: &Path) -> PathBuf {
    let raw = path.to_string_lossy().to_string();
    let stripped = raw.strip_prefix(r"\\?\").unwrap_or(&raw);
    PathBuf::from(stripped)
}

/// 校验文件路径必须位于已授权目录沙箱内，且扩展名受白名单约束。
pub fn resolve_sandboxed_file(
    policy: &DesktopControlPolicy,
    raw_path: &str,
    must_exist: bool,
    allowed_exts: &[&str],
) -> Result<PathBuf, String> {
    if !policy.enabled {
        return Err("本机电脑操作未开启，请先在桌面端设置中启用该功能。".to_string());
    }
    if policy.allowed_directories.is_empty() {
        return Err("尚未配置授权文档目录白名单，禁止访问本机文件。".to_string());
    }
    let input = PathBuf::from(raw_path.trim());
    if raw_path.trim().is_empty() || contains_parent_dir(&input) || !input.is_absolute() {
        return Err("文件路径无效：必须为绝对路径且不能包含 `..` 上级目录跳转。".to_string());
    }

    let ext = input
        .extension()
        .and_then(|s| s.to_str())
        .map(|s| s.to_lowercase())
        .unwrap_or_default();
    if !allowed_exts.iter().any(|&allowed| allowed == ext) {
        return Err(format!("不允许操作扩展名为 .{ext} 的文件。"));
    }

    let resolved = if must_exist {
        if !input.exists() {
            return Err(format!("文件不存在：{}", input.display()));
        }
        normalize_path_for_prefix(
            &fs::canonicalize(&input).map_err(|err| format!("解析文件路径失败：{err}"))?,
        )
    } else {
        let parent = input
            .parent()
            .ok_or_else(|| "输出路径缺少父目录。".to_string())?;
        if !parent.exists() {
            return Err(format!("输出父目录不存在：{}", parent.display()));
        }
        let canon_parent = normalize_path_for_prefix(
            &fs::canonicalize(parent).map_err(|err| format!("解析输出父目录失败：{err}"))?,
        );
        let file_name = input
            .file_name()
            .ok_or_else(|| "输出路径缺少文件名。".to_string())?;
        canon_parent.join(file_name)
    };

    let resolved_lower = resolved.to_string_lossy().to_lowercase();
    let in_sandbox = policy.allowed_directories.iter().any(|dir| {
        let dir_path = PathBuf::from(dir);
        if let Ok(canon_dir) = fs::canonicalize(&dir_path) {
            let norm_dir = normalize_path_for_prefix(&canon_dir);
            let dir_lower = norm_dir.to_string_lossy().to_lowercase();
            resolved_lower == dir_lower || resolved_lower.starts_with(&format!("{dir_lower}\\")) || resolved_lower.starts_with(&format!("{dir_lower}/"))
        } else {
            false
        }
    });

    if !in_sandbox {
        return Err(format!(
            "安全策略拒绝访问未授权目录中的文件：{}",
            resolved.display()
        ));
    }
    Ok(resolved)
}

pub fn resolve_docx_read_path(policy: &DesktopControlPolicy, raw_path: &str) -> Result<PathBuf, String> {
    resolve_sandboxed_file(policy, raw_path, true, &["docx"])
}

pub fn resolve_open_file_path(policy: &DesktopControlPolicy, raw_path: &str) -> Result<PathBuf, String> {
    resolve_sandboxed_file(policy, raw_path, true, ALLOWED_DOC_EXTENSIONS)
}

/// 解析写入型 `.docx` 的输出路径：绝不覆盖原文件，未指定输出路径时自动生成 `*_AI生成.docx`。
pub fn resolve_docx_output_path(
    policy: &DesktopControlPolicy,
    source_path: &Path,
    requested_output: Option<&str>,
) -> Result<PathBuf, String> {
    let candidate = match requested_output.map(str::trim).filter(|s| !s.is_empty()) {
        Some(custom) => resolve_sandboxed_file(policy, custom, false, &["docx"])?,
        None => {
            let parent = source_path
                .parent()
                .ok_or_else(|| "源文件缺少父目录。".to_string())?;
            let stem = source_path
                .file_stem()
                .and_then(|s| s.to_str())
                .unwrap_or("document");
            let mut target = parent.join(format!("{stem}_AI生成.docx"));
            if target.exists() {
                let stamp = Local::now().format("%Y%m%d_%H%M%S");
                target = parent.join(format!("{stem}_AI生成_{stamp}.docx"));
            }
            target
        }
    };

    let same_as_source = candidate
        .to_string_lossy()
        .eq_ignore_ascii_case(&source_path.to_string_lossy())
        || (candidate.exists()
            && fs::canonicalize(&candidate)
                .ok()
                .zip(fs::canonicalize(source_path).ok())
                .map(|(a, b)| normalize_path_for_prefix(&a) == normalize_path_for_prefix(&b))
                .unwrap_or(false));
    if same_as_source {
        return Err("安全策略禁止覆盖原始 Word 文档，请使用另存新路径。".to_string());
    }
    Ok(candidate)
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::time::{SystemTime, UNIX_EPOCH};

    fn temp_test_dir(tag: &str) -> PathBuf {
        let nanos = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .unwrap()
            .as_nanos();
        let dir = std::env::temp_dir().join(format!("ocu-policy-{tag}-{nanos}"));
        fs::create_dir_all(&dir).unwrap();
        dir
    }

    #[test]
    fn blocks_high_risk_processes_and_hotkeys() {
        assert!(is_blocked_app("powershell.exe"));
        assert!(is_blocked_app("C:\\Windows\\System32\\cmd.exe"));
        assert!(is_blocked_app("1Password.exe"));
        assert!(!is_blocked_app("EXCEL.EXE"));

        assert!(validate_hotkey("Alt+F4").is_err());
        assert!(validate_hotkey("Win+R").is_err());
        assert!(validate_hotkey("Ctrl+Shift+Esc").is_err());
        assert!(validate_hotkey("Ctrl+C").is_ok());
    }

    #[test]
    fn enforces_app_whitelist_and_filters_list_apps() {
        let policy = DesktopControlPolicy {
            enabled: true,
            allowed_apps: vec!["msedge.exe".to_string(), "EXCEL.EXE".to_string()],
            ..Default::default()
        };
        assert!(is_app_allowed(&policy, "msedge").is_ok());
        assert!(is_app_allowed(&policy, "EXCEL").is_ok());
        assert!(is_app_allowed(&policy, "WeChat").is_err());
        assert!(is_app_allowed(&policy, "powershell").is_err());

        let raw = "Antigravity -- Antigravity [running]\ncmd -- cmd [running]\nmsedge -- msedge [running]\nEXCEL -- EXCEL [running]";
        let filtered = filter_list_apps_text(&policy, raw);
        assert!(filtered.contains("msedge"));
        assert!(filtered.contains("EXCEL"));
        assert!(!filtered.contains("cmd"));
        assert!(!filtered.contains("Antigravity"));
    }

    #[test]
    fn enforces_directory_sandbox_and_never_overwrites_source() {
        let sandbox = temp_test_dir("sandbox");
        let outside = temp_test_dir("outside");
        let source = sandbox.join("报价模板.docx");
        let outside_file = outside.join("secret.docx");
        fs::write(&source, b"stub").unwrap();
        fs::write(&outside_file, b"secret").unwrap();

        let policy = DesktopControlPolicy {
            enabled: true,
            allowed_directories: vec![sandbox.to_string_lossy().to_string()],
            ..Default::default()
        };

        assert!(resolve_docx_read_path(&policy, source.to_str().unwrap()).is_ok());
        assert!(resolve_docx_read_path(&policy, outside_file.to_str().unwrap()).is_err());
        assert!(resolve_docx_read_path(&policy, r"C:\temp\..\secret.docx").is_err());

        let derived = resolve_docx_output_path(&policy, &source, None).unwrap();
        assert!(derived.file_name().unwrap().to_string_lossy().contains("_AI生成"));
        assert!(resolve_docx_output_path(&policy, &source, source.to_str()).is_err());

        let _ = fs::remove_dir_all(&sandbox);
        let _ = fs::remove_dir_all(&outside);
    }
}
