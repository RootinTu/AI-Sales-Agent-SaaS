use serde_json::{json, Value};
use std::collections::HashSet;
use std::path::PathBuf;
use std::process::Stdio;
use std::time::Duration;
use tokio::io::{AsyncBufReadExt, AsyncWriteExt, BufReader};
use tokio::process::{Child, ChildStdin, ChildStdout, Command};
use tokio::time::timeout;

const RPC_TIMEOUT: Duration = Duration::from_secs(25);

#[cfg(target_os = "windows")]
const CREATE_NO_WINDOW: u32 = 0x08000000;

pub struct SidecarCallResult {
    pub is_error: bool,
    pub text: String,
    pub raw_content: Vec<Value>,
}

pub struct OcuSidecarManager {
    child: Option<Child>,
    stdin: Option<ChildStdin>,
    stdout: Option<BufReader<ChildStdout>>,
    next_id: u64,
    invalidated_apps: HashSet<String>,
}

impl Default for OcuSidecarManager {
    fn default() -> Self {
        Self {
            child: None,
            stdin: None,
            stdout: None,
            next_id: 1,
            invalidated_apps: HashSet::new(),
        }
    }
}

pub fn resolve_sidecar_path() -> Option<PathBuf> {
    let candidates_names: &[&str] = if cfg!(target_os = "windows") {
        &[
            "open-computer-use.exe",
            "open-computer-use-x86_64-pc-windows-msvc.exe",
        ]
    } else {
        &["open-computer-use"]
    };

    if let Ok(exe_path) = std::env::current_exe() {
        if let Some(dir) = exe_path.parent() {
            for name in candidates_names {
                let candidate = dir.join(name);
                if candidate.exists() {
                    return Some(candidate);
                }
            }
        }
    }

    let dev_dir = PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("binaries");
    for name in candidates_names {
        let candidate = dev_dir.join(name);
        if candidate.exists() {
            return Some(candidate);
        }
    }
    None
}

impl OcuSidecarManager {
    pub fn is_running(&mut self) -> bool {
        let Some(child) = self.child.as_mut() else {
            return false;
        };
        match child.try_wait() {
            Ok(None) => true,
            _ => {
                self.reset_handles();
                false
            }
        }
    }

    fn reset_handles(&mut self) {
        self.child = None;
        self.stdin = None;
        self.stdout = None;
        self.next_id = 1;
    }

    pub fn mark_app_invalidated(&mut self, app: &str) {
        self.invalidated_apps.insert(app.trim().to_lowercase());
    }

    pub fn clear_app_invalidated(&mut self, app: &str) {
        self.invalidated_apps.remove(&app.trim().to_lowercase());
    }

    pub fn is_app_invalidated(&self, app: &str) -> bool {
        self.invalidated_apps.contains(&app.trim().to_lowercase())
    }

    async fn ensure_started(&mut self) -> Result<(), String> {
        if self.is_running() {
            return Ok(());
        }
        let exe_path = resolve_sidecar_path().ok_or_else(|| {
            "未找到本机桌面操控引擎 (open-computer-use)，请重新安装桌面客户端或检查 binaries 目录。".to_string()
        })?;

        let mut cmd = Command::new(&exe_path);
        cmd.arg("mcp")
            .stdin(Stdio::piped())
            .stdout(Stdio::piped())
            .stderr(Stdio::null());
        #[cfg(target_os = "windows")]
        cmd.creation_flags(CREATE_NO_WINDOW);

        let mut child = cmd
            .spawn()
            .map_err(|err| format!("启动桌面操控引擎失败：{err}"))?;
        let stdin = child
            .stdin
            .take()
            .ok_or_else(|| "桌面操控引擎缺少 stdin 通道".to_string())?;
        let stdout = child
            .stdout
            .take()
            .ok_or_else(|| "桌面操控引擎缺少 stdout 通道".to_string())?;

        self.child = Some(child);
        self.stdin = Some(stdin);
        self.stdout = Some(BufReader::new(stdout));
        self.next_id = 1;

        let init_params = json!({
            "protocolVersion": "2024-11-05",
            "capabilities": {},
            "clientInfo": { "name": "ai-sales-agent-desktop", "version": env!("CARGO_PKG_VERSION") }
        });
        if let Err(err) = self.send_request("initialize", init_params).await {
            self.emergency_stop().await;
            return Err(format!("桌面操控引擎 MCP 握手失败：{err}"));
        }
        if let Err(err) = self.send_notification("notifications/initialized", json!({})).await {
            self.emergency_stop().await;
            return Err(format!("桌面操控引擎 MCP 初始化确认失败：{err}"));
        }
        Ok(())
    }

    async fn send_notification(&mut self, method: &str, params: Value) -> Result<(), String> {
        let stdin = self
            .stdin
            .as_mut()
            .ok_or_else(|| "桌面操控引擎未连接".to_string())?;
        let payload = format!(
            "{}\n",
            json!({ "jsonrpc": "2.0", "method": method, "params": params })
        );
        stdin
            .write_all(payload.as_bytes())
            .await
            .map_err(|err| format!("发送 MCP 通知失败：{err}"))?;
        stdin
            .flush()
            .await
            .map_err(|err| format!("刷新 MCP 通道失败：{err}"))?;
        Ok(())
    }

    async fn send_request(&mut self, method: &str, params: Value) -> Result<Value, String> {
        let id = self.next_id;
        self.next_id += 1;

        let payload = format!(
            "{}\n",
            json!({ "jsonrpc": "2.0", "id": id, "method": method, "params": params })
        );
        {
            let stdin = self
                .stdin
                .as_mut()
                .ok_or_else(|| "桌面操控引擎未连接".to_string())?;
            stdin
                .write_all(payload.as_bytes())
                .await
                .map_err(|err| format!("写入 MCP 请求失败：{err}"))?;
            stdin
                .flush()
                .await
                .map_err(|err| format!("刷新 MCP 请求失败：{err}"))?;
        }

        let stdout = self
            .stdout
            .as_mut()
            .ok_or_else(|| "桌面操控引擎 stdout 不可用".to_string())?;

        let read_fut = async {
            let mut line = String::new();
            loop {
                line.clear();
                let n = stdout
                    .read_line(&mut line)
                    .await
                    .map_err(|err| format!("读取 MCP 响应失败：{err}"))?;
                if n == 0 {
                    return Err("桌面操控引擎意外退出，请重试。".to_string());
                }
                let trimmed = line.trim();
                if trimmed.is_empty() {
                    continue;
                }
                let Ok(msg) = serde_json::from_str::<Value>(trimmed) else {
                    continue;
                };
                if msg.get("id").and_then(Value::as_u64) == Some(id) {
                    if let Some(err_obj) = msg.get("error") {
                        let msg_text = err_obj
                            .get("message")
                            .and_then(Value::as_str)
                            .unwrap_or("未知 RPC 错误");
                        return Err(format!("MCP 调用错误：{msg_text}"));
                    }
                    return Ok(msg.get("result").cloned().unwrap_or(Value::Null));
                }
            }
        };

        match timeout(RPC_TIMEOUT, read_fut).await {
            Ok(res) => {
                if res.is_err() && !self.is_running() {
                    self.reset_handles();
                }
                res
            }
            Err(_) => {
                self.emergency_stop().await;
                Err(format!("桌面操控引擎执行 {method} 超时（超过 25 秒），已终止进程以保护桌面状态。"))
            }
        }
    }

    pub async fn call_tool(&mut self, name: &str, arguments: Value) -> Result<SidecarCallResult, String> {
        self.ensure_started().await?;
        let res = self
            .send_request(
                "tools/call",
                json!({
                    "name": name,
                    "arguments": arguments
                }),
            )
            .await?;

        let is_error = res.get("isError").and_then(Value::as_bool).unwrap_or(false);
        let content = res
            .get("content")
            .and_then(Value::as_array)
            .cloned()
            .unwrap_or_default();

        let text = content
            .iter()
            .filter(|item| item.get("type").and_then(Value::as_str) == Some("text"))
            .filter_map(|item| item.get("text").and_then(Value::as_str))
            .collect::<Vec<_>>()
            .join("\n");

        Ok(SidecarCallResult {
            is_error,
            text,
            raw_content: content,
        })
    }

    pub async fn emergency_stop(&mut self) {
        if let Some(mut child) = self.child.take() {
            let pid = child.id();
            #[cfg(target_os = "windows")]
            if let Some(pid_val) = pid {
                use std::os::windows::process::CommandExt;
                let mut kill_cmd = std::process::Command::new("taskkill");
                kill_cmd
                    .args(["/PID", &pid_val.to_string(), "/T", "/F"])
                    .creation_flags(CREATE_NO_WINDOW)
                    .stdin(Stdio::null())
                    .stdout(Stdio::null())
                    .stderr(Stdio::null());
                let _ = kill_cmd.status();
            }
            let _ = child.kill().await;
            let _ = child.wait().await;
        }
        self.reset_handles();
        self.invalidated_apps.clear();
    }
}
