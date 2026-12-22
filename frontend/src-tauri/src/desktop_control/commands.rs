use crate::desktop_control::audit::{append_audit, now_iso, read_recent_audits, truncate_preview};
use crate::desktop_control::ax_trimmer::trim_ax_output;
use crate::desktop_control::docx_tools::{edit_docx, fill_docx_template, read_docx};
use crate::desktop_control::policy::{
    filter_list_apps_text, is_app_allowed, is_high_risk_tool, load_policy, resolve_docx_output_path,
    resolve_docx_read_path, resolve_open_file_path, save_policy, validate_hotkey,
};
use crate::desktop_control::sidecar::resolve_sidecar_path;
use crate::desktop_control::{
    DesktopAuditEntry, DesktopControlPolicy, DesktopControlState, DesktopGuardStatus,
    DesktopHealthInfo, DesktopToolExecutionRequest, DesktopToolExecutionResult,
};
use chrono::{DateTime, Utc};
use serde_json::{json, Value};
use std::collections::HashMap;
use std::path::PathBuf;
use std::time::Instant;
use tauri::{AppHandle, Emitter, Manager, State};
use tauri_plugin_opener::OpenerExt;

const MAX_TRIMMED_AX_CHARS: usize = 12_000;
const GUARD_EVENT_NAME: &str = "desktop-guard-status";
const EMERGENCY_STOP_EVENT_NAME: &str = "desktop-control-emergency-stopped";

fn app_data_dir(app: &AppHandle) -> Result<PathBuf, String> {
    app.path()
        .app_data_dir()
        .map_err(|err| format!("定位桌面端数据目录失败：{err}"))
}

fn require_string_arg(args: &Value, key: &str) -> Result<String, String> {
    args.get(key)
        .and_then(Value::as_str)
        .map(|s| s.trim().to_string())
        .filter(|s| !s.is_empty())
        .ok_or_else(|| format!("缺少必填参数：{key}"))
}

fn string_map_arg(args: &Value, key: &str) -> Result<HashMap<String, String>, String> {
    let Some(obj) = args.get(key).and_then(Value::as_object) else {
        return Ok(HashMap::new());
    };
    let mut map = HashMap::new();
    for (k, v) in obj {
        let val = match v {
            Value::String(s) => s.clone(),
            other => other.to_string(),
        };
        map.insert(k.clone(), val);
    }
    Ok(map)
}

fn string_list_arg(args: &Value, key: &str) -> Vec<String> {
    args.get(key)
        .and_then(Value::as_array)
        .map(|arr| {
            arr.iter()
                .filter_map(|v| v.as_str().map(ToString::to_string))
                .collect()
        })
        .unwrap_or_default()
}

fn table_rows_arg(args: &Value, key: &str) -> Vec<Vec<String>> {
    args.get(key)
        .and_then(Value::as_array)
        .map(|rows| {
            rows.iter()
                .filter_map(Value::as_array)
                .map(|row| {
                    row.iter()
                        .map(|cell| match cell {
                            Value::String(s) => s.clone(),
                            Value::Null => String::new(),
                            other => other.to_string(),
                        })
                        .collect()
                })
                .collect()
        })
        .unwrap_or_default()
}

fn map_ocu_tool_name(tool_name: &str) -> Option<&'static str> {
    match tool_name {
        "desktop.list_apps" => Some("list_apps"),
        "desktop.get_app_state" => Some("get_app_state"),
        "desktop.click" => Some("click"),
        "desktop.secondary_click" => Some("perform_secondary_action"),
        "desktop.type_text" => Some("type_text"),
        "desktop.set_value" => Some("set_value"),
        "desktop.press_key" => Some("press_key"),
        "desktop.scroll" => Some("scroll"),
        "desktop.drag" => Some("drag"),
        _ => None,
    }
}

fn build_approval_preview(tool_name: &str, args: &Value) -> Value {
    let target = args
        .get("app")
        .or_else(|| args.get("sourcePath"))
        .or_else(|| args.get("path"))
        .and_then(Value::as_str)
        .unwrap_or("本机目标");
    let detail = match tool_name {
        "desktop.click" => format!(
            "点击目标元素：{}",
            args.get("element_index")
                .and_then(Value::as_str)
                .unwrap_or("坐标点击")
        ),
        "desktop.set_value" => format!(
            "向控件写入值：{}",
            truncate_preview(args.get("value").and_then(Value::as_str).unwrap_or(""), 80)
        ),
        "desktop.type_text" => format!(
            "键盘输入文本：{}",
            truncate_preview(args.get("text").and_then(Value::as_str).unwrap_or(""), 80)
        ),
        "desktop.press_key" => format!(
            "发送按键：{}",
            args.get("key").and_then(Value::as_str).unwrap_or("")
        ),
        "desktop.docx_fill_template" => "基于模板填充 Word 文档并另存新文件（不覆盖原文件）".to_string(),
        "desktop.docx_edit" => "修改/追加 Word 文档内容并另存新文件（不覆盖原文件）".to_string(),
        _ => format!("执行本地桌面操作：{tool_name}"),
    };
    json!({
        "toolName": tool_name,
        "target": target,
        "detail": detail,
        "arguments": args
    })
}

#[tauri::command]
pub async fn desktop_control_get_policy(
    app: AppHandle,
    state: State<'_, DesktopControlState>,
) -> Result<DesktopControlPolicy, String> {
    let _guard = state.policy_lock.lock().await;
    let dir = app_data_dir(&app)?;
    load_policy(&dir)
}

#[tauri::command]
pub async fn desktop_control_save_policy(
    app: AppHandle,
    state: State<'_, DesktopControlState>,
    policy: DesktopControlPolicy,
) -> Result<DesktopControlPolicy, String> {
    let _guard = state.policy_lock.lock().await;
    let dir = app_data_dir(&app)?;
    save_policy(&dir, policy)
}

#[tauri::command]
pub async fn desktop_control_health(
    app: AppHandle,
    state: State<'_, DesktopControlState>,
) -> Result<DesktopHealthInfo, String> {
    let dir = app_data_dir(&app)?;
    let policy = load_policy(&dir)?;
    let sidecar_path = resolve_sidecar_path();
    let sidecar_running = state.sidecar.is_running();
    Ok(DesktopHealthInfo {
        sidecar_available: sidecar_path.is_some(),
        sidecar_path: sidecar_path.map(|p| p.to_string_lossy().to_string()),
        sidecar_running,
        policy_enabled: policy.enabled,
        allowed_app_count: policy.allowed_apps.len(),
        allowed_directory_count: policy.allowed_directories.len(),
        platform: std::env::consts::OS.to_string(),
    })
}

#[tauri::command]
pub async fn desktop_control_list_running_apps(
    state: State<'_, DesktopControlState>,
) -> Result<Vec<String>, String> {
    let call_res = state.sidecar.call_tool("list_apps", json!({})).await?;
    if call_res.is_error {
        return Err(call_res.text);
    }
    let items = call_res
        .text
        .lines()
        .map(str::trim)
        .filter(|l| !l.is_empty())
        .map(ToString::to_string)
        .collect();
    Ok(items)
}

#[tauri::command]
pub async fn desktop_control_set_guard_status(
    app: AppHandle,
    status: DesktopGuardStatus,
) -> Result<(), String> {
    if let Some(guard_win) = app.get_webview_window("desktop-guard") {
        if status.active {
            if let Ok(Some(monitor)) = guard_win.primary_monitor() {
                let size = monitor.size();
                let x = ((size.width as i32) - 440) / 2;
                let _ = guard_win.set_position(tauri::PhysicalPosition::new(x.max(12), 14));
            }
            let _ = guard_win.show();
        } else {
            let _ = guard_win.hide();
        }
    }
    let _ = app.emit(GUARD_EVENT_NAME, &status);
    Ok(())
}

#[tauri::command]
pub async fn desktop_control_emergency_stop(
    app: AppHandle,
    state: State<'_, DesktopControlState>,
) -> Result<(), String> {
    state.sidecar.emergency_stop().await;
    if let Some(guard_win) = app.get_webview_window("desktop-guard") {
        let _ = guard_win.hide();
    }
    let _ = app.emit(
        GUARD_EVENT_NAME,
        DesktopGuardStatus {
            active: false,
            app: None,
            step: None,
            max_steps: None,
            message: "已紧急停止本机桌面操控".to_string(),
        },
    );
    let _ = app.emit(EMERGENCY_STOP_EVENT_NAME, json!({ "stoppedAt": now_iso() }));
    Ok(())
}

#[tauri::command]
pub async fn desktop_control_get_audit_logs(
    app: AppHandle,
    limit: Option<usize>,
) -> Result<Vec<DesktopAuditEntry>, String> {
    let dir = app_data_dir(&app)?;
    Ok(read_recent_audits(&dir, limit.unwrap_or(50).min(200)))
}

fn is_request_expired(expires_at: Option<&str>, now: DateTime<Utc>) -> bool {
    let Some(raw) = expires_at.map(str::trim).filter(|s| !s.is_empty()) else {
        return false;
    };
    DateTime::parse_from_rfc3339(raw)
        .map(|dt| dt.with_timezone(&Utc) <= now)
        .unwrap_or(false)
}

#[tauri::command]
pub async fn desktop_control_execute(
    app: AppHandle,
    state: State<'_, DesktopControlState>,
    request: DesktopToolExecutionRequest,
) -> Result<DesktopToolExecutionResult, String> {
    let started = Instant::now();
    let dir = app_data_dir(&app)?;
    let policy = load_policy(&dir)?;

    if !policy.enabled {
        return Ok(DesktopToolExecutionResult {
            status: "FAILED".to_string(),
            summary: "本机电脑操作尚未开启，请先在桌面端设置中开启开关并配置白名单。".to_string(),
            output: json!({ "error": "desktop_control_disabled" }),
            requires_approval: false,
            approval_preview: None,
            opened_path: None,
            elapsed_ms: started.elapsed().as_millis() as u64,
            state_invalidated: false,
        });
    }

    if is_request_expired(request.expires_at.as_deref(), Utc::now()) {
        return Ok(DesktopToolExecutionResult {
            status: "FAILED".to_string(),
            summary: "该本机操作请求已超过有效期，已拒绝执行。".to_string(),
            output: json!({ "error": "desktop_request_expired" }),
            requires_approval: false,
            approval_preview: None,
            opened_path: None,
            elapsed_ms: started.elapsed().as_millis() as u64,
            state_invalidated: false,
        });
    }

    if is_high_risk_tool(&request.tool_name) && !request.approved {
        return Ok(DesktopToolExecutionResult {
            status: "NEED_APPROVAL".to_string(),
            summary: "该本地操作需要人工确认后才可执行。".to_string(),
            output: json!({}),
            requires_approval: true,
            approval_preview: Some(build_approval_preview(&request.tool_name, &request.arguments)),
            opened_path: None,
            elapsed_ms: started.elapsed().as_millis() as u64,
            state_invalidated: false,
        });
    }

    let result = match request.tool_name.as_str() {
        "desktop.docx_read" => execute_docx_read(&policy, &request.arguments),
        "desktop.docx_fill_template" => execute_docx_fill(&app, &policy, &request.arguments),
        "desktop.docx_edit" => execute_docx_edit(&app, &policy, &request.arguments),
        "desktop.open_file" => execute_open_file(&app, &policy, &request.arguments),
        _ => execute_ocu_tool(&state, &policy, &request.tool_name, &request.arguments).await,
    };

    let elapsed_ms = started.elapsed().as_millis() as u64;
    let final_res = match result {
        Ok(mut res) => {
            res.elapsed_ms = elapsed_ms;
            res
        }
        Err(err) => DesktopToolExecutionResult {
            status: "FAILED".to_string(),
            summary: err.clone(),
            output: json!({ "error": err }),
            requires_approval: false,
            approval_preview: None,
            opened_path: None,
            elapsed_ms,
            state_invalidated: false,
        },
    };

    let target = request
        .arguments
        .get("app")
        .or_else(|| request.arguments.get("sourcePath"))
        .or_else(|| request.arguments.get("path"))
        .and_then(Value::as_str)
        .map(ToString::to_string);

    append_audit(
        &dir,
        &DesktopAuditEntry {
            timestamp: now_iso(),
            run_id: request.run_id,
            call_id: request.call_id,
            tool_name: request.tool_name,
            target,
            status: final_res.status.clone(),
            summary: truncate_preview(&final_res.summary, 160),
            elapsed_ms,
        },
    );

    Ok(final_res)
}

fn execute_docx_read(
    policy: &DesktopControlPolicy,
    args: &Value,
) -> Result<DesktopToolExecutionResult, String> {
    let raw_path = require_string_arg(args, "path")?;
    let resolved = resolve_docx_read_path(policy, &raw_path)?;
    let max_chars = args
        .get("maxChars")
        .and_then(Value::as_u64)
        .map(|n| n as usize)
        .unwrap_or(16_000)
        .clamp(1_000, 40_000);
    let read_res = read_docx(&resolved, max_chars)?;
    let summary = format!(
        "已读取 Word 文档（{} 段，{} 个表格{}）",
        read_res.paragraph_count,
        read_res.table_count,
        if read_res.truncated { "，超长已截断" } else { "" }
    );
    Ok(DesktopToolExecutionResult {
        status: "SUCCEEDED".to_string(),
        summary,
        output: serde_json::to_value(&read_res).unwrap_or(Value::Null),
        requires_approval: false,
        approval_preview: None,
        opened_path: None,
        elapsed_ms: 0,
        state_invalidated: false,
    })
}

fn maybe_open_local_file(app: &AppHandle, path: &PathBuf, open_after_save: bool) -> (Option<String>, Option<String>) {
    if !open_after_save {
        return (None, None);
    }
    let path_str = path.to_string_lossy().to_string();
    match app.opener().open_path(&path_str, None::<&str>) {
        Ok(()) => (Some(path_str), None),
        Err(err) => (None, Some(format!("文件已生成，但本机自动打开失败：{err}"))),
    }
}

fn execute_docx_fill(
    app: &AppHandle,
    policy: &DesktopControlPolicy,
    args: &Value,
) -> Result<DesktopToolExecutionResult, String> {
    let raw_source = require_string_arg(args, "sourcePath")?;
    let source = resolve_docx_read_path(policy, &raw_source)?;
    let output = resolve_docx_output_path(
        policy,
        &source,
        args.get("outputPath").and_then(Value::as_str),
    )?;
    let replacements = string_map_arg(args, "replacements")?;
    let append_rows = table_rows_arg(args, "appendTableRows");
    let table_index = args.get("tableIndex").and_then(Value::as_u64).map(|n| n as usize);
    let open_after_save = args
        .get("openAfterSave")
        .and_then(Value::as_bool)
        .unwrap_or(true);

    let write_res = fill_docx_template(&source, &output, &replacements, &append_rows, table_index)?;
    let actual_output = PathBuf::from(&write_res.output_path);
    let (opened_path, open_error) = maybe_open_local_file(app, &actual_output, open_after_save);
    let mut output_json = serde_json::to_value(&write_res).unwrap_or(Value::Null);
    if let Some(obj) = output_json.as_object_mut() {
        obj.insert("openedInLocalApp".to_string(), Value::Bool(opened_path.is_some()));
        if let Some(err) = &open_error {
            obj.insert("openError".to_string(), Value::String(err.clone()));
        }
    }
    let summary = format!(
        "已基于模板生成 Word 文档 {}（替换 {} 处，追加 {} 行{}）",
        actual_output.file_name().and_then(|s| s.to_str()).unwrap_or("新文档"),
        write_res.replaced_count,
        write_res.appended_rows,
        if opened_path.is_some() { "，已在本机 Word 打开" } else { "" }
    );
    Ok(DesktopToolExecutionResult {
        status: "SUCCEEDED".to_string(),
        summary,
        output: output_json,
        requires_approval: false,
        approval_preview: None,
        opened_path,
        elapsed_ms: 0,
        state_invalidated: false,
    })
}

fn execute_docx_edit(
    app: &AppHandle,
    policy: &DesktopControlPolicy,
    args: &Value,
) -> Result<DesktopToolExecutionResult, String> {
    let raw_source = require_string_arg(args, "sourcePath")?;
    let source = resolve_docx_read_path(policy, &raw_source)?;
    let output = resolve_docx_output_path(
        policy,
        &source,
        args.get("outputPath").and_then(Value::as_str),
    )?;
    let replacements = string_map_arg(args, "replacements")?;
    let append_paragraphs = string_list_arg(args, "appendParagraphs");
    let open_after_save = args
        .get("openAfterSave")
        .and_then(Value::as_bool)
        .unwrap_or(true);

    let write_res = edit_docx(&source, &output, &replacements, &append_paragraphs)?;
    let actual_output = PathBuf::from(&write_res.output_path);
    let (opened_path, open_error) = maybe_open_local_file(app, &actual_output, open_after_save);
    let mut output_json = serde_json::to_value(&write_res).unwrap_or(Value::Null);
    if let Some(obj) = output_json.as_object_mut() {
        obj.insert("openedInLocalApp".to_string(), Value::Bool(opened_path.is_some()));
        if let Some(err) = &open_error {
            obj.insert("openError".to_string(), Value::String(err.clone()));
        }
    }
    let summary = format!(
        "已另存编辑后的 Word 文档 {}（替换 {} 处，追加 {} 段{}）",
        actual_output.file_name().and_then(|s| s.to_str()).unwrap_or("新文档"),
        write_res.replaced_count,
        write_res.appended_paragraphs,
        if opened_path.is_some() { "，已在本机 Word 打开" } else { "" }
    );
    Ok(DesktopToolExecutionResult {
        status: "SUCCEEDED".to_string(),
        summary,
        output: output_json,
        requires_approval: false,
        approval_preview: None,
        opened_path,
        elapsed_ms: 0,
        state_invalidated: false,
    })
}

fn execute_open_file(
    app: &AppHandle,
    policy: &DesktopControlPolicy,
    args: &Value,
) -> Result<DesktopToolExecutionResult, String> {
    let raw_path = require_string_arg(args, "path")?;
    let resolved = resolve_open_file_path(policy, &raw_path)?;
    let path_str = resolved.to_string_lossy().to_string();
    app.opener()
        .open_path(&path_str, None::<&str>)
        .map_err(|err| format!("本机打开文件失败：{err}"))?;
    Ok(DesktopToolExecutionResult {
        status: "SUCCEEDED".to_string(),
        summary: format!(
            "已在本机默认应用中打开 {}",
            resolved.file_name().and_then(|s| s.to_str()).unwrap_or(&path_str)
        ),
        output: json!({ "path": path_str, "openedInLocalApp": true }),
        requires_approval: false,
        approval_preview: None,
        opened_path: Some(path_str),
        elapsed_ms: 0,
        state_invalidated: false,
    })
}

async fn execute_ocu_tool(
    state: &DesktopControlState,
    policy: &DesktopControlPolicy,
    tool_name: &str,
    args: &Value,
) -> Result<DesktopToolExecutionResult, String> {
    let Some(ocu_tool) = map_ocu_tool_name(tool_name) else {
        return Err(format!("不支持的桌面控制工具：{tool_name}"));
    };

    let mut forward_args = args.as_object().cloned().unwrap_or_default();
    let app_name = if ocu_tool != "list_apps" {
        let app = require_string_arg(args, "app")?;
        is_app_allowed(policy, &app)?;
        Some(app)
    } else {
        None
    };

    if ocu_tool == "press_key" {
        let key = require_string_arg(args, "key")?;
        validate_hotkey(&key)?;
    }

    if ocu_tool == "get_app_state" {
        forward_args
            .entry("include_ax".to_string())
            .or_insert(Value::Bool(true));
        if !policy.vision_enabled {
            forward_args.insert("include_screenshot".to_string(), Value::Bool(false));
        } else {
            forward_args
                .entry("include_screenshot".to_string())
                .or_insert(Value::Bool(false));
        }
    }

    if let Some(app) = &app_name {
        if ocu_tool != "get_app_state" && state.sidecar.is_app_invalidated(app) {
            return Err(format!(
                "应用「{app}」上次动作失败导致状态缓存失效，请先重新调用 desktop.get_app_state。"
            ));
        }
    }
    let call_res = state
        .sidecar
        .call_tool(ocu_tool, Value::Object(forward_args))
        .await?;
    let mut was_invalidated = false;
    if let Some(app) = &app_name {
        if call_res.is_error {
            state.sidecar.mark_app_invalidated(app);
            was_invalidated = true;
        } else if ocu_tool == "get_app_state" {
            state.sidecar.clear_app_invalidated(app);
        }
    }

    if call_res.is_error {
        return Ok(DesktopToolExecutionResult {
            status: "FAILED".to_string(),
            summary: call_res.text.clone(),
            output: json!({
                "error": call_res.text,
                "stateInvalidated": was_invalidated
            }),
            requires_approval: false,
            approval_preview: None,
            opened_path: None,
            elapsed_ms: 0,
            state_invalidated: was_invalidated,
        });
    }

    if ocu_tool == "list_apps" {
        let filtered = filter_list_apps_text(policy, &call_res.text);
        return Ok(DesktopToolExecutionResult {
            status: "SUCCEEDED".to_string(),
            summary: "已获取白名单内的运行中桌面应用列表".to_string(),
            output: json!({ "appsText": filtered }),
            requires_approval: false,
            approval_preview: None,
            opened_path: None,
            elapsed_ms: 0,
            state_invalidated: false,
        });
    }

    let target_app = app_name.as_deref().unwrap_or("");
    let (trimmed_text, trim_stats) = trim_ax_output(target_app, &call_res.text, MAX_TRIMMED_AX_CHARS);
    let image_base64 = if policy.vision_enabled {
        call_res
            .raw_content
            .iter()
            .find(|item| item.get("type").and_then(Value::as_str) == Some("image"))
            .and_then(|item| item.get("data").and_then(Value::as_str))
            .map(ToString::to_string)
    } else {
        None
    };

    let summary = if ocu_tool == "get_app_state" {
        format!(
            "已读取「{target_app}」界面状态（{} 字符{}）",
            trimmed_text.len(),
            if trim_stats.trimmed { "，已智能裁剪" } else { "" }
        )
    } else {
        format!("已在「{target_app}」执行 {tool_name}")
    };

    Ok(DesktopToolExecutionResult {
        status: "SUCCEEDED".to_string(),
        summary,
        output: json!({
            "app": target_app,
            "axState": trimmed_text,
            "trimStats": trim_stats,
            "screenshotBase64": image_base64
        }),
        requires_approval: false,
        approval_preview: None,
        opened_path: None,
        elapsed_ms: 0,
        state_invalidated: false,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn detects_expired_desktop_requests() {
        let now = DateTime::parse_from_rfc3339("2026-12-22T12:00:00Z")
            .unwrap()
            .with_timezone(&Utc);
        assert!(is_request_expired(Some("2026-12-22T11:59:59Z"), now));
        assert!(is_request_expired(Some("2026-12-22T12:00:00Z"), now));
        assert!(!is_request_expired(Some("2026-12-22T12:00:01Z"), now));
        assert!(!is_request_expired(None, now));
    }
}
