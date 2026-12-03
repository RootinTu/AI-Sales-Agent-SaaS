use base64::{engine::general_purpose::STANDARD as BASE64, Engine as _};
use futures_util::StreamExt;
use minisign_verify::{PublicKey, Signature};
use reqwest::header::{ACCEPT, CONTENT_RANGE, CONTENT_TYPE, RANGE};
use reqwest::{Client, StatusCode};
use semver::Version;
use serde::{Deserialize, Serialize};
use std::collections::HashMap;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicUsize, Ordering};
use std::time::Duration;
use tauri::{AppHandle, Emitter, Manager};
use tokio::fs::{self, OpenOptions};
use tokio::io::AsyncWriteExt;

const TAURI_CONF_RAW: &str = include_str!("../tauri.conf.json");
const PROGRESS_EVENT_NAME: &str = "desktop-update-progress";
const CONNECT_TIMEOUT: Duration = Duration::from_secs(12);
const MANIFEST_TIMEOUT: Duration = Duration::from_secs(15);
const CHUNK_READ_TIMEOUT: Duration = Duration::from_secs(25);
const MAX_DOWNLOAD_ATTEMPTS: usize = 10;

/// 公共 GitHub Release 加速镜像列表（仅用于传输，所有安装包强制通过 Minisign 公钥验签）。
const GITHUB_MIRRORS: &[(&str, &str)] = &[
    ("加速节点 1", "https://gh-proxy.com/"),
    ("加速节点 2", "https://ghfast.top/"),
    ("加速节点 3", "https://ghproxy.net/"),
    ("加速节点 4", "https://mirror.ghproxy.com/"),
];

/// 记录上次最先连通的通道索引，后续检查与下载优先命中该通道。
static PREFERRED_SOURCE_INDEX: AtomicUsize = AtomicUsize::new(0);

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ResumableUpdateInfo {
    pub version: String,
    pub notes: Option<String>,
    pub pub_date: Option<String>,
    pub url: String,
    pub signature: String,
    pub source_label: String,
    pub resumed_bytes: u64,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct UpdateProgressEvent {
    pub version: String,
    pub phase: String,
    pub downloaded: u64,
    pub total: u64,
    pub percent: u8,
    pub attempt: usize,
    pub source: String,
    pub message: String,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct DownloadReadyResult {
    pub version: String,
    pub file_path: String,
    pub total_bytes: u64,
    pub source: String,
    pub resumed: bool,
}

#[derive(Debug, Deserialize)]
struct TauriConfigSubset {
    plugins: Option<PluginsSubset>,
}

#[derive(Debug, Deserialize)]
struct PluginsSubset {
    updater: Option<UpdaterConfigSubset>,
}

#[derive(Debug, Deserialize)]
struct UpdaterConfigSubset {
    pubkey: String,
    endpoints: Vec<String>,
}

#[derive(Debug, Deserialize)]
struct RemoteManifest {
    version: String,
    notes: Option<String>,
    pub_date: Option<String>,
    platforms: HashMap<String, PlatformEntry>,
}

#[derive(Debug, Deserialize)]
struct PlatformEntry {
    url: String,
    signature: String,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub(crate) struct DownloadSource {
    pub label: String,
    pub url: String,
}

fn load_updater_config() -> Result<UpdaterConfigSubset, String> {
    let parsed: TauriConfigSubset = serde_json::from_str(TAURI_CONF_RAW)
        .map_err(|err| format!("读取客户端更新配置失败：{err}"))?;
    parsed
        .plugins
        .and_then(|p| p.updater)
        .ok_or_else(|| "客户端未配置更新公钥与更新源".to_string())
}

fn build_http_client() -> Result<Client, String> {
    Client::builder()
        .connect_timeout(CONNECT_TIMEOUT)
        .user_agent("AI-Sales-Agent-Desktop-Updater/2")
        .build()
        .map_err(|err| format!("初始化下载客户端失败：{err}"))
}

/// 为原始 URL 构造多通道候选列表：如果是 GitHub URL，自动附加多个国内加速镜像并保留 GitHub 直连作为兜底。
pub(crate) fn build_candidate_sources(original_url: &str, preferred_index: usize) -> Vec<DownloadSource> {
    let trimmed = original_url.trim();
    let mut sources = Vec::new();
    if trimmed.starts_with("https://github.com/") || trimmed.starts_with("http://github.com/") {
        for (label, prefix) in GITHUB_MIRRORS {
            sources.push(DownloadSource {
                label: (*label).to_string(),
                url: format!("{prefix}{trimmed}"),
            });
        }
        sources.push(DownloadSource {
            label: "GitHub 直连".to_string(),
            url: trimmed.to_string(),
        });
    } else {
        sources.push(DownloadSource {
            label: "主更新源".to_string(),
            url: trimmed.to_string(),
        });
    }
    if !sources.is_empty() {
        let shift = preferred_index % sources.len();
        sources.rotate_left(shift);
    }
    sources
}

#[allow(unreachable_code)]
fn current_platform_keys() -> Vec<&'static str> {
    #[cfg(all(target_os = "windows", target_arch = "x86_64"))]
    return vec!["windows-x86_64-nsis", "windows-x86_64"];
    #[cfg(all(target_os = "windows", target_arch = "aarch64"))]
    return vec!["windows-aarch64-nsis", "windows-aarch64"];
    #[cfg(all(target_os = "macos", target_arch = "aarch64"))]
    return vec!["darwin-aarch64"];
    #[cfg(all(target_os = "macos", target_arch = "x86_64"))]
    return vec!["darwin-x86_64"];
    #[cfg(all(target_os = "linux", target_arch = "x86_64"))]
    return vec!["linux-x86_64"];
    vec!["windows-x86_64"]
}

fn select_platform_entry<'a>(platforms: &'a HashMap<String, PlatformEntry>) -> Option<&'a PlatformEntry> {
    for key in current_platform_keys() {
        if let Some(entry) = platforms.get(key) {
            return Some(entry);
        }
    }
    None
}

fn normalize_semver(raw: &str) -> Result<Version, String> {
    let cleaned = raw.trim().trim_start_matches('v').trim_start_matches('V');
    Version::parse(cleaned).map_err(|err| format!("版本号格式无效（{raw}）：{err}"))
}

fn sanitize_version_for_filename(version: &str) -> String {
    version
        .chars()
        .map(|ch| {
            if ch.is_ascii_alphanumeric() || ch == '.' || ch == '-' || ch == '_' {
                ch
            } else {
                '_'
            }
        })
        .collect()
}

fn updates_dir(app: &AppHandle) -> Result<PathBuf, String> {
    let base = app
        .path()
        .app_cache_dir()
        .map_err(|err| format!("无法获取应用缓存目录：{err}"))?;
    Ok(base.join("updates"))
}

fn update_paths(dir: &Path, version: &str) -> (PathBuf, PathBuf) {
    let safe_ver = sanitize_version_for_filename(version);
    let final_path = dir.join(format!("AI.Sales.Agent_{safe_ver}_setup.exe"));
    let part_path = dir.join(format!("AI.Sales.Agent_{safe_ver}_setup.exe.part"));
    (final_path, part_path)
}

/// 解析 HTTP `Content-Range: bytes <start>-<end>/<total>` 响应头，返回 `(start, total)`。
pub(crate) fn parse_content_range(header_value: &str) -> Option<(u64, Option<u64>)> {
    let rest = header_value.trim().strip_prefix("bytes ")?;
    let (range_part, total_part) = rest.split_once('/')?;
    let (start_str, _end_str) = range_part.split_once('-')?;
    let start = start_str.trim().parse::<u64>().ok()?;
    let total = if total_part.trim() == "*" {
        None
    } else {
        total_part.trim().parse::<u64>().ok()
    };
    Some((start, total))
}

/// 使用 Tauri 配置中的 Minisign 公钥校验安装包完整字节签名，防止镜像篡改或下载残缺。
pub(crate) fn verify_minisign_bytes(
    pubkey_base64: &str,
    signature_base64: &str,
    payload: &[u8],
) -> Result<(), String> {
    let pubkey_text = decode_base64_utf8(pubkey_base64)
        .map_err(|err| format!("更新公钥解码失败：{err}"))?;
    let sig_text = decode_base64_utf8(signature_base64)
        .map_err(|err| format!("更新签名解码失败：{err}"))?;
    let public_key = PublicKey::decode(&pubkey_text)
        .map_err(|err| format!("解析 Minisign 公钥失败：{err}"))?;
    let signature = Signature::decode(&sig_text)
        .map_err(|err| format!("解析 Minisign 签名失败：{err}"))?;
    public_key
        .verify(payload, &signature, false)
        .map_err(|err| format!("安装包签名校验未通过：{err}"))
}

fn decode_base64_utf8(input: &str) -> Result<String, String> {
    let trimmed = input.trim();
    if trimmed.starts_with("untrusted comment:") {
        return Ok(trimmed.to_string());
    }
    let decoded = BASE64
        .decode(trimmed)
        .map_err(|err| format!("Base64 无效：{err}"))?;
    String::from_utf8(decoded).map_err(|err| format!("UTF-8 无效：{err}"))
}

async fn verify_file_signature(
    pubkey_base64: &str,
    signature_base64: &str,
    file_path: &Path,
) -> Result<u64, String> {
    let bytes = fs::read(file_path)
        .await
        .map_err(|err| format!("读取已下载安装包失败：{err}"))?;
    let len = bytes.len() as u64;
    let pubkey = pubkey_base64.to_string();
    let sig = signature_base64.to_string();
    tokio::task::spawn_blocking(move || verify_minisign_bytes(&pubkey, &sig, &bytes))
        .await
        .map_err(|err| format!("签名校验任务异常：{err}"))??;
    Ok(len)
}

fn calc_percent(downloaded: u64, total: u64) -> u8 {
    if total == 0 {
        return 0;
    }
    ((downloaded.saturating_mul(100)) / total).min(99) as u8
}

fn emit_progress(app: &AppHandle, payload: UpdateProgressEvent) {
    let _ = app.emit(PROGRESS_EVENT_NAME, payload);
}

fn is_html_content_type(response: &reqwest::Response) -> bool {
    response
        .headers()
        .get(CONTENT_TYPE)
        .and_then(|v| v.to_str().ok())
        .map(|ct| ct.to_ascii_lowercase().contains("text/html"))
        .unwrap_or(false)
}

async fn cleanup_stale_updates(dir: &Path, keep_version: &str) {
    let (keep_final, keep_part) = update_paths(dir, keep_version);
    if let Ok(mut entries) = fs::read_dir(dir).await {
        while let Ok(Some(entry)) = entries.next_entry().await {
            let path = entry.path();
            if path != keep_final && path != keep_part {
                let _ = fs::remove_file(&path).await;
            }
        }
    }
}

#[tauri::command]
pub async fn check_resumable_update(app: AppHandle) -> Result<Option<ResumableUpdateInfo>, String> {
    let config = load_updater_config()?;
    let current_version = app.package_info().version.clone();
    let client = build_http_client()?;
    let preferred = PREFERRED_SOURCE_INDEX.load(Ordering::Relaxed);

    let mut errors = Vec::new();
    for endpoint in &config.endpoints {
        let candidates = build_candidate_sources(endpoint, preferred);
        for (idx, source) in candidates.iter().enumerate() {
            let response = match client
                .get(&source.url)
                .header(ACCEPT, "application/json")
                .timeout(MANIFEST_TIMEOUT)
                .send()
                .await
            {
                Ok(resp) => resp,
                Err(err) => {
                    errors.push(format!("{} 连接失败：{}", source.label, err));
                    continue;
                }
            };

            if !response.status().is_success() || is_html_content_type(&response) {
                errors.push(format!("{} 返回状态 {}", source.label, response.status()));
                continue;
            }

            let manifest = match response.json::<RemoteManifest>().await {
                Ok(parsed) => parsed,
                Err(err) => {
                    errors.push(format!("{} 清单解析失败：{}", source.label, err));
                    continue;
                }
            };

            // 记住当前可用节点顺序，供后续下载优先命中
            if idx > 0 {
                let total_sources = candidates.len();
                PREFERRED_SOURCE_INDEX.store((preferred + idx) % total_sources, Ordering::Relaxed);
            }

            let remote_version = normalize_semver(&manifest.version)?;
            if remote_version <= current_version {
                return Ok(None);
            }

            let platform = select_platform_entry(&manifest.platforms)
                .ok_or_else(|| "当前系统平台暂无可用更新包".to_string())?;

            let dir = updates_dir(&app)?;
            let (_final_path, part_path) = update_paths(&dir, &manifest.version);
            let resumed_bytes = fs::metadata(&part_path).await.map(|m| m.len()).unwrap_or(0);

            return Ok(Some(ResumableUpdateInfo {
                version: manifest.version,
                notes: manifest.notes,
                pub_date: manifest.pub_date,
                url: platform.url.clone(),
                signature: platform.signature.clone(),
                source_label: source.label.clone(),
                resumed_bytes,
            }));
        }
    }

    Err(format!(
        "检查更新失败（已尝试全部加速节点与直连）：{}",
        errors.last().cloned().unwrap_or_else(|| "网络不可用".to_string())
    ))
}

#[tauri::command]
pub async fn download_resumable_update(
    app: AppHandle,
    version: String,
    url: String,
    signature: String,
) -> Result<DownloadReadyResult, String> {
    let config = load_updater_config()?;
    let dir = updates_dir(&app)?;
    fs::create_dir_all(&dir)
        .await
        .map_err(|err| format!("创建更新缓存目录失败：{err}"))?;
    cleanup_stale_updates(&dir, &version).await;

    let (final_path, part_path) = update_paths(&dir, &version);

    // 若已完整下载且验签通过，直接秒返就绪
    if final_path.exists() {
        if let Ok(len) = verify_file_signature(&config.pubkey, &signature, &final_path).await {
            emit_progress(
                &app,
                UpdateProgressEvent {
                    version: version.clone(),
                    phase: "ready".to_string(),
                    downloaded: len,
                    total: len,
                    percent: 100,
                    attempt: 1,
                    source: "本地已校验缓存".to_string(),
                    message: "更新包已下载并完成签名校验".to_string(),
                },
            );
            return Ok(DownloadReadyResult {
                version,
                file_path: final_path.to_string_lossy().to_string(),
                total_bytes: len,
                source: "本地缓存".to_string(),
                resumed: true,
            });
        }
        let _ = fs::remove_file(&final_path).await;
    }

    let client = build_http_client()?;
    let preferred = PREFERRED_SOURCE_INDEX.load(Ordering::Relaxed);
    let candidates = build_candidate_sources(&url, preferred);
    let mut last_error = String::from("下载更新包失败，请检查网络后重试。");
    let mut known_total: u64 = 0;
    let initial_bytes = fs::metadata(&part_path).await.map(|m| m.len()).unwrap_or(0);

    for attempt in 1..=MAX_DOWNLOAD_ATTEMPTS {
        let source = &candidates[(attempt - 1) % candidates.len()];
        let mut downloaded = fs::metadata(&part_path).await.map(|m| m.len()).unwrap_or(0);

        if attempt > 1 {
            let backoff_secs = (attempt as u64).min(4);
            emit_progress(
                &app,
                UpdateProgressEvent {
                    version: version.clone(),
                    phase: "retrying".to_string(),
                    downloaded,
                    total: known_total,
                    percent: calc_percent(downloaded, known_total),
                    attempt,
                    source: source.label.clone(),
                    message: if downloaded > 0 {
                        format!(
                            "网络波动，{} 秒后切换至「{}」从 {}% 断点续传（第 {attempt}/{MAX_DOWNLOAD_ATTEMPTS} 次）…",
                            backoff_secs,
                            source.label,
                            calc_percent(downloaded, known_total)
                        )
                    } else {
                        format!(
                            "连接超时，{} 秒后切换至「{}」重试（第 {attempt}/{MAX_DOWNLOAD_ATTEMPTS} 次）…",
                            backoff_secs, source.label
                        )
                    },
                },
            );
            tokio::time::sleep(Duration::from_secs(backoff_secs)).await;
        }

        let mut req = client.get(&source.url);
        if downloaded > 0 {
            req = req.header(RANGE, format!("bytes={downloaded}-"));
        }

        let response = match req.send().await {
            Ok(resp) => resp,
            Err(err) => {
                last_error = format!("{} 连接中断：{err}", source.label);
                continue;
            }
        };

        let status = response.status();

        // 若服务器返回 416，说明本地 .part 可能已下载完毕或越界：先验签，不通过再清空重下
        if status == StatusCode::RANGE_NOT_SATISFIABLE && downloaded > 0 {
            if let Ok(len) = verify_file_signature(&config.pubkey, &signature, &part_path).await {
                fs::rename(&part_path, &final_path)
                    .await
                    .map_err(|err| format!("保存安装包失败：{err}"))?;
                emit_progress(
                    &app,
                    UpdateProgressEvent {
                        version: version.clone(),
                        phase: "ready".to_string(),
                        downloaded: len,
                        total: len,
                        percent: 100,
                        attempt,
                        source: source.label.clone(),
                        message: "更新包已断点续传完成并校验通过".to_string(),
                    },
                );
                return Ok(DownloadReadyResult {
                    version,
                    file_path: final_path.to_string_lossy().to_string(),
                    total_bytes: len,
                    source: source.label.clone(),
                    resumed: true,
                });
            }
            let _ = fs::remove_file(&part_path).await;
            last_error = "本地断点文件已过期，正在重新下载。".to_string();
            continue;
        }

        if !status.is_success() || is_html_content_type(&response) {
            last_error = format!("{} 返回异常响应（HTTP {}）", source.label, status.as_u16());
            continue;
        }

        let mut append_mode = false;
        if status == StatusCode::PARTIAL_CONTENT && downloaded > 0 {
            let range_header = response
                .headers()
                .get(CONTENT_RANGE)
                .and_then(|v| v.to_str().ok())
                .and_then(parse_content_range);
            match range_header {
                Some((start, total_opt)) if start == downloaded => {
                    append_mode = true;
                    if let Some(total) = total_opt {
                        known_total = total;
                    } else if let Some(remaining) = response.content_length() {
                        known_total = downloaded.saturating_add(remaining);
                    }
                }
                _ => {
                    // Range 起点不匹配，安全起见切换节点或重新从 0 写入
                    last_error = format!("{} 返回了不匹配的断点范围", source.label);
                    continue;
                }
            }
        } else {
            // HTTP 200 OK：该源不支持 Range 或首次下载，从头覆盖写入
            downloaded = 0;
            if let Some(len) = response.content_length() {
                known_total = len;
            }
        }

        let mut file = if append_mode {
            OpenOptions::new()
                .create(true)
                .append(true)
                .open(&part_path)
                .await
                .map_err(|err| format!("打开断点缓存文件失败：{err}"))?
        } else {
            OpenOptions::new()
                .create(true)
                .write(true)
                .truncate(true)
                .open(&part_path)
                .await
                .map_err(|err| format!("创建更新缓存文件失败：{err}"))?
        };

        emit_progress(
            &app,
            UpdateProgressEvent {
                version: version.clone(),
                phase: "downloading".to_string(),
                downloaded,
                total: known_total,
                percent: calc_percent(downloaded, known_total),
                attempt,
                source: source.label.clone(),
                message: if append_mode {
                    format!("已通过「{}」从断点继续下载…", source.label)
                } else {
                    format!("正在通过「{}」下载更新包…", source.label)
                },
            },
        );

        let mut stream = response.bytes_stream();
        let mut last_emitted_bytes = downloaded;
        let mut stream_failed = false;

        loop {
            let next_chunk = tokio::time::timeout(CHUNK_READ_TIMEOUT, stream.next()).await;
            match next_chunk {
                Ok(Some(Ok(chunk))) => {
                    if let Err(err) = file.write_all(&chunk).await {
                        last_error = format!("写入缓存文件失败：{err}");
                        stream_failed = true;
                        break;
                    }
                    downloaded = downloaded.saturating_add(chunk.len() as u64);
                    // 每增长 >= 64KB 或完成时推送一次进度，避免事件风暴
                    if downloaded.saturating_sub(last_emitted_bytes) >= 65_536
                        || (known_total > 0 && downloaded >= known_total)
                    {
                        last_emitted_bytes = downloaded;
                        emit_progress(
                            &app,
                            UpdateProgressEvent {
                                version: version.clone(),
                                phase: "downloading".to_string(),
                                downloaded,
                                total: known_total,
                                percent: calc_percent(downloaded, known_total),
                                attempt,
                                source: source.label.clone(),
                                message: format!("正在通过「{}」下载更新包…", source.label),
                            },
                        );
                    }
                }
                Ok(Some(Err(err))) => {
                    last_error = format!("{} 下载流中断：{err}", source.label);
                    stream_failed = true;
                    break;
                }
                Ok(None) => break,
                Err(_) => {
                    last_error = format!("{} 读取超时，准备自动断点重连", source.label);
                    stream_failed = true;
                    break;
                }
            }
        }

        let _ = file.flush().await;
        drop(file);

        if stream_failed {
            continue;
        }

        if known_total > 0 && downloaded < known_total {
            last_error = format!(
                "{} 连接提前结束（已收到 {}/{} 字节），继续断点续传",
                source.label, downloaded, known_total
            );
            continue;
        }

        emit_progress(
            &app,
            UpdateProgressEvent {
                version: version.clone(),
                phase: "verifying".to_string(),
                downloaded,
                total: known_total.max(downloaded),
                percent: 99,
                attempt,
                source: source.label.clone(),
                message: "下载完成，正在进行安全签名校验…".to_string(),
            },
        );

        match verify_file_signature(&config.pubkey, &signature, &part_path).await {
            Ok(verified_len) => {
                fs::rename(&part_path, &final_path)
                    .await
                    .map_err(|err| format!("保存已校验安装包失败：{err}"))?;
                emit_progress(
                    &app,
                    UpdateProgressEvent {
                        version: version.clone(),
                        phase: "ready".to_string(),
                        downloaded: verified_len,
                        total: verified_len,
                        percent: 100,
                        attempt,
                        source: source.label.clone(),
                        message: "更新包已下载并校验通过".to_string(),
                    },
                );
                return Ok(DownloadReadyResult {
                    version,
                    file_path: final_path.to_string_lossy().to_string(),
                    total_bytes: verified_len,
                    source: source.label.clone(),
                    resumed: initial_bytes > 0 || attempt > 1,
                });
            }
            Err(verify_err) => {
                // 验签失败说明文件损坏或被非预期响应污染，删除 .part 后切源重下
                let _ = fs::remove_file(&part_path).await;
                last_error = format!("{} {}", source.label, verify_err);
                continue;
            }
        }
    }

    let kept_bytes = fs::metadata(&part_path).await.map(|m| m.len()).unwrap_or(0);
    if kept_bytes > 0 {
        let kept_mb = (kept_bytes as f64) / (1024.0 * 1024.0);
        Err(format!(
            "{last_error}（已自动保留 {kept_mb:.1} MB 断点，点击重试或恢复网络后将继续续传）"
        ))
    } else {
        Err(last_error)
    }
}

#[tauri::command]
pub async fn install_resumable_update(
    app: AppHandle,
    version: String,
    signature: String,
) -> Result<(), String> {
    let config = load_updater_config()?;
    let dir = updates_dir(&app)?;
    let (final_path, _part_path) = update_paths(&dir, &version);
    if !final_path.exists() {
        return Err("更新安装包不存在，请重新下载。".to_string());
    }

    // 安装前二次验签，确保磁盘上的安装包未被外部改动
    verify_file_signature(&config.pubkey, &signature, &final_path).await?;

    #[cfg(target_os = "windows")]
    {
        std::process::Command::new(&final_path)
            .arg("/P")
            .spawn()
            .map_err(|err| format!("启动安装程序失败：{err}"))?;
        app.exit(0);
        Ok(())
    }

    #[cfg(not(target_os = "windows"))]
    {
        let _ = (&app, &final_path);
        Err("当前平台暂不支持自定义 NSIS 断点安装包安装".to_string())
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn builds_mirror_candidates_before_github_direct_and_rotates() {
        let url = "https://github.com/RootinTu/AI-Sales-Agent-SaaS/releases/download/desktop-v1.6.8/AI.Sales.Agent_1.6.8_x64-setup.exe";
        let list = build_candidate_sources(url, 0);
        assert_eq!(list.len(), GITHUB_MIRRORS.len() + 1);
        assert_eq!(list[0].label, "加速节点 1");
        assert!(list[0].url.starts_with("https://gh-proxy.com/https://github.com/"));
        assert_eq!(list.last().unwrap().label, "GitHub 直连");
        assert_eq!(list.last().unwrap().url, url);

        let rotated = build_candidate_sources(url, 2);
        assert_eq!(rotated[0].label, "加速节点 3");
    }

    #[test]
    fn parses_http_content_range_headers() {
        assert_eq!(parse_content_range("bytes 1024-2047/4096"), Some((1024, Some(4096))));
        assert_eq!(parse_content_range("bytes 0-99/*"), Some((0, None)));
        assert_eq!(parse_content_range("invalid"), None);
    }

    #[test]
    fn rejects_invalid_minisign_payload() {
        let config = load_updater_config().expect("tauri.conf.json updater config should parse");
        assert!(!config.pubkey.is_empty());
        assert!(!config.endpoints.is_empty());
        let result = verify_minisign_bytes(&config.pubkey, "not-a-valid-signature", b"hello");
        assert!(result.is_err());
    }
}
