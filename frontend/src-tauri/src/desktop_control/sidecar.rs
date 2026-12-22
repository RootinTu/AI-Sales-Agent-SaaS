use serde_json::{json, Value};
use std::collections::HashSet;
use std::path::PathBuf;
use std::process::Stdio;
use std::sync::atomic::{AtomicU32, AtomicU64, Ordering};
use std::sync::Mutex as StdMutex;
use std::time::Duration;
use tokio::io::{AsyncBufReadExt, AsyncWriteExt, BufReader};
use tokio::process::{Child, ChildStdin, ChildStdout, Command};
use tokio::sync::{watch, Mutex as AsyncMutex};
use tokio::time::timeout;

const RPC_TIMEOUT: Duration = Duration::from_secs(25);

#[cfg(target_os = "windows")]
const CREATE_NO_WINDOW: u32 = 0x08000000;

pub struct SidecarCallResult {
    pub is_error: bool,
    pub text: String,
    pub raw_content: Vec<Value>,
}

struct SidecarSession {
    child: Option<Child>,
    stdin: Option<ChildStdin>,
    stdout: Option<BufReader<ChildStdout>>,
    next_id: u64,
}

impl Default for SidecarSession {
    fn default() -> Self {
        Self {
            child: None,
            stdin: None,
            stdout: None,
            next_id: 1,
        }
    }
}

impl SidecarSession {
    fn is_running(&mut self) -> bool {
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

    async fn terminate_handles(&mut self) {
        if let Some(mut child) = self.child.take() {
            let _ = child.kill().await;
            let _ = child.wait().await;
        }
        self.reset_handles();
    }
}

pub struct OcuSidecarManager {
    rpc_lock: AsyncMutex<SidecarSession>,
    active_pid: AtomicU32,
    stop_epoch: AtomicU64,
    stop_tx: watch::Sender<u64>,
    invalidated_apps: StdMutex<HashSet<String>>,
}

impl Default for OcuSidecarManager {
    fn default() -> Self {
        let (stop_tx, _) = watch::channel(0u64);
        Self {
            rpc_lock: AsyncMutex::new(SidecarSession::default()),
            active_pid: AtomicU32::new(0),
            stop_epoch: AtomicU64::new(0),
            stop_tx,
            invalidated_apps: StdMutex::new(HashSet::new()),
        }
    }
}

async fn kill_pid_force(pid: u32) {
    if pid == 0 {
        return;
    }
    #[cfg(target_os = "windows")]
    {
        let mut kill_cmd = Command::new("taskkill");
        kill_cmd
            .args(["/PID", &pid.to_string(), "/T", "/F"])
            .creation_flags(CREATE_NO_WINDOW)
            .stdin(Stdio::null())
            .stdout(Stdio::null())
            .stderr(Stdio::null());
        let _ = kill_cmd.status().await;
    }
    #[cfg(not(target_os = "windows"))]
    {
        let mut kill_cmd = Command::new("kill");
        kill_cmd
            .args(["-9", &pid.to_string()])
            .stdin(Stdio::null())
            .stdout(Stdio::null())
            .stderr(Stdio::null());
        let _ = kill_cmd.status().await;
    }
}

async fn wait_for_stop(stop_rx: &mut watch::Receiver<u64>, start_epoch: u64) {
    loop {
        if *stop_rx.borrow() != start_epoch {
            return;
        }
        if stop_rx.changed().await.is_err() {
            return;
        }
    }
}

async fn race_with_stop<F, T>(
    stop_rx: &mut watch::Receiver<u64>,
    start_epoch: u64,
    fut: F,
) -> Option<T>
where
    F: std::future::Future<Output = T>,
{
    if *stop_rx.borrow() != start_epoch {
        return None;
    }
    let stop_fut = std::pin::pin!(wait_for_stop(stop_rx, start_epoch));
    let work_fut = std::pin::pin!(fut);
    match futures_util::future::select(stop_fut, work_fut).await {
        futures_util::future::Either::Left(_) => None,
        futures_util::future::Either::Right((val, _)) => Some(val),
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
    pub fn is_running(&self) -> bool {
        if let Ok(mut session) = self.rpc_lock.try_lock() {
            let running = session.is_running();
            if !running {
                self.active_pid.store(0, Ordering::SeqCst);
            }
            return running;
        }
        self.active_pid.load(Ordering::SeqCst) != 0
    }

    pub fn mark_app_invalidated(&self, app: &str) {
        if let Ok(mut apps) = self.invalidated_apps.lock() {
            apps.insert(app.trim().to_lowercase());
        }
    }

    pub fn clear_app_invalidated(&self, app: &str) {
        if let Ok(mut apps) = self.invalidated_apps.lock() {
            apps.remove(&app.trim().to_lowercase());
        }
    }

    pub fn is_app_invalidated(&self, app: &str) -> bool {
        self.invalidated_apps
            .lock()
            .map(|apps| apps.contains(&app.trim().to_lowercase()))
            .unwrap_or(false)
    }

    fn clear_all_invalidated(&self) {
        if let Ok(mut apps) = self.invalidated_apps.lock() {
            apps.clear();
        }
    }

    async fn abort_session(&self, session: &mut SidecarSession) {
        let pid = self.active_pid.swap(0, Ordering::SeqCst);
        if pid != 0 {
            kill_pid_force(pid).await;
        }
        session.terminate_handles().await;
        self.clear_all_invalidated();
    }

    async fn ensure_started(
        &self,
        session: &mut SidecarSession,
        stop_rx: &mut watch::Receiver<u64>,
        start_epoch: u64,
    ) -> Result<(), String> {
        if session.is_running() {
            return Ok(());
        }
        self.active_pid.store(0, Ordering::SeqCst);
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
        let spawned_pid = child.id().unwrap_or(0);
        self.active_pid.store(spawned_pid, Ordering::SeqCst);

        if self.stop_epoch.load(Ordering::SeqCst) != start_epoch {
            self.active_pid.swap(0, Ordering::SeqCst);
            if spawned_pid != 0 {
                kill_pid_force(spawned_pid).await;
            }
            let _ = child.kill().await;
            let _ = child.wait().await;
            return Err("桌面操控已被紧急停止。".to_string());
        }

        let stdin = child
            .stdin
            .take()
            .ok_or_else(|| "桌面操控引擎缺少 stdin 通道".to_string())?;
        let stdout = child
            .stdout
            .take()
            .ok_or_else(|| "桌面操控引擎缺少 stdout 通道".to_string())?;

        session.child = Some(child);
        session.stdin = Some(stdin);
        session.stdout = Some(BufReader::new(stdout));
        session.next_id = 1;

        let init_params = json!({
            "protocolVersion": "2024-11-05",
            "capabilities": {},
            "clientInfo": { "name": "ai-sales-agent-desktop", "version": env!("CARGO_PKG_VERSION") }
        });
        if let Err(err) = self
            .send_request(session, "initialize", init_params, stop_rx, start_epoch)
            .await
        {
            self.abort_session(session).await;
            return Err(format!("桌面操控引擎 MCP 握手失败：{err}"));
        }
        if let Err(err) = self
            .send_notification(session, "notifications/initialized", json!({}), stop_rx, start_epoch)
            .await
        {
            self.abort_session(session).await;
            return Err(format!("桌面操控引擎 MCP 初始化确认失败：{err}"));
        }
        Ok(())
    }

    async fn send_notification(
        &self,
        session: &mut SidecarSession,
        method: &str,
        params: Value,
        stop_rx: &mut watch::Receiver<u64>,
        start_epoch: u64,
    ) -> Result<(), String> {
        let stdin = session
            .stdin
            .as_mut()
            .ok_or_else(|| "桌面操控引擎未连接".to_string())?;
        let payload = format!(
            "{}\n",
            json!({ "jsonrpc": "2.0", "method": method, "params": params })
        );
        let write_fut = async {
            stdin
                .write_all(payload.as_bytes())
                .await
                .map_err(|err| format!("发送 MCP 通知失败：{err}"))?;
            stdin
                .flush()
                .await
                .map_err(|err| format!("刷新 MCP 通道失败：{err}"))?;
            Ok::<(), String>(())
        };
        race_with_stop(stop_rx, start_epoch, write_fut)
            .await
            .unwrap_or_else(|| Err("桌面操控已被紧急停止。".to_string()))
    }

    async fn send_request(
        &self,
        session: &mut SidecarSession,
        method: &str,
        params: Value,
        stop_rx: &mut watch::Receiver<u64>,
        start_epoch: u64,
    ) -> Result<Value, String> {
        if *stop_rx.borrow() != start_epoch {
            self.abort_session(session).await;
            return Err("桌面操控已被紧急停止。".to_string());
        }

        let id = session.next_id;
        session.next_id += 1;

        let payload = format!(
            "{}\n",
            json!({ "jsonrpc": "2.0", "id": id, "method": method, "params": params })
        );
        {
            let stdin = session
                .stdin
                .as_mut()
                .ok_or_else(|| "桌面操控引擎未连接".to_string())?;
            let write_fut = async {
                stdin
                    .write_all(payload.as_bytes())
                    .await
                    .map_err(|err| format!("写入 MCP 请求失败：{err}"))?;
                stdin
                    .flush()
                    .await
                    .map_err(|err| format!("刷新 MCP 请求失败：{err}"))?;
                Ok::<(), String>(())
            };
            let write_res = race_with_stop(stop_rx, start_epoch, write_fut)
                .await
                .unwrap_or_else(|| Err("桌面操控已被紧急停止。".to_string()));
            if let Err(err) = write_res {
                if *stop_rx.borrow() != start_epoch {
                    self.abort_session(session).await;
                }
                return Err(err);
            }
        }

        let read_outcome = {
            let stdout = session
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

            race_with_stop(stop_rx, start_epoch, timeout(RPC_TIMEOUT, read_fut)).await
        };

        match read_outcome {
            None => {
                self.abort_session(session).await;
                Err("桌面操控已被紧急停止。".to_string())
            }
            Some(Ok(res)) => {
                if res.is_err() && !session.is_running() {
                    self.active_pid.store(0, Ordering::SeqCst);
                    session.reset_handles();
                }
                res
            }
            Some(Err(_)) => {
                self.abort_session(session).await;
                Err(format!("桌面操控引擎执行 {method} 超时（超过 25 秒），已终止进程以保护桌面状态。"))
            }
        }
    }

    pub async fn call_tool(&self, name: &str, arguments: Value) -> Result<SidecarCallResult, String> {
        let mut session = self.rpc_lock.lock().await;
        let start_epoch = self.stop_epoch.load(Ordering::SeqCst);
        let mut stop_rx = self.stop_tx.subscribe();

        self.ensure_started(&mut session, &mut stop_rx, start_epoch).await?;
        let res = self
            .send_request(
                &mut session,
                "tools/call",
                json!({
                    "name": name,
                    "arguments": arguments
                }),
                &mut stop_rx,
                start_epoch,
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

    /// 紧急停止与普通 RPC 锁解耦：即使当前有慢 RPC 持有 `rpc_lock`，也会立即信号中断并强杀 Sidecar 进程树。
    pub async fn emergency_stop(&self) {
        let next_epoch = self.stop_epoch.fetch_add(1, Ordering::SeqCst) + 1;
        let _ = self.stop_tx.send(next_epoch);

        let pid = self.active_pid.swap(0, Ordering::SeqCst);

        if let Ok(mut session) = self.rpc_lock.try_lock() {
            session.terminate_handles().await;
        }

        if pid != 0 {
            // 异步执行进程树清理（taskkill /T /F 或 kill -9），避免系统高负载下外部命令启动耗时拖慢急停响应。
            // 直接子进程由上面的 terminate_handles 或被 stop_tx 立即唤醒的 RPC 任务通过 OS 原生 kill API 毫秒级终止。
            tokio::spawn(async move {
                kill_pid_force(pid).await;
            });
        }

        self.clear_all_invalidated();
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::sync::Arc;
    use std::time::Instant;

    fn spawn_blocking_dummy_process() -> Child {
        #[cfg(target_os = "windows")]
        {
            let mut cmd = Command::new("cmd");
            cmd.args(["/C", "ping -n 30 127.0.0.1 > nul"])
                .creation_flags(CREATE_NO_WINDOW)
                .stdin(Stdio::piped())
                .stdout(Stdio::piped())
                .stderr(Stdio::null());
            cmd.spawn().expect("spawn blocking dummy process on windows")
        }
        #[cfg(not(target_os = "windows"))]
        {
            let mut cmd = Command::new("sleep");
            cmd.arg("30")
                .stdin(Stdio::piped())
                .stdout(Stdio::piped())
                .stderr(Stdio::null());
            cmd.spawn().expect("spawn blocking dummy process on unix")
        }
    }

    #[test]
    fn emergency_stop_interrupts_blocked_rpc_within_one_second() {
        tauri::async_runtime::block_on(async {
            let mgr = Arc::new(OcuSidecarManager::default());
            let mut child = spawn_blocking_dummy_process();
            let pid = child.id().expect("child pid");
            let stdin = child.stdin.take().expect("stdin");
            let stdout = child.stdout.take().expect("stdout");
            {
                let mut session = mgr.rpc_lock.lock().await;
                session.child = Some(child);
                session.stdin = Some(stdin);
                session.stdout = Some(BufReader::new(stdout));
                session.next_id = 1;
                mgr.active_pid.store(pid, Ordering::SeqCst);
            }
            mgr.mark_app_invalidated("EXCEL.EXE");

            let mgr_rpc = mgr.clone();
            let rpc_task = tokio::spawn(async move {
                mgr_rpc.call_tool("get_app_state", json!({ "app": "EXCEL.EXE" })).await
            });

            // 等待 rpc_task 拿到 rpc_lock 并阻塞在 stdout.read_line 上
            let wait_lock_start = Instant::now();
            while mgr.rpc_lock.try_lock().is_ok() {
                assert!(
                    wait_lock_start.elapsed() < Duration::from_secs(2),
                    "rpc task did not acquire rpc_lock in time"
                );
                tokio::time::sleep(Duration::from_millis(10)).await;
            }
            assert!(mgr.is_running());

            let stop_started = Instant::now();
            mgr.emergency_stop().await;
            let stop_elapsed = stop_started.elapsed();
            assert!(
                stop_elapsed < Duration::from_secs(1),
                "emergency_stop took too long: {stop_elapsed:?}"
            );

            let rpc_res = timeout(Duration::from_secs(1), rpc_task)
                .await
                .expect("blocked RPC should abort within 1s after emergency_stop")
                .expect("rpc task join");
            assert!(rpc_res.is_err());
            assert!(!mgr.is_running());
            assert!(!mgr.is_app_invalidated("EXCEL.EXE"));
        });
    }
}
