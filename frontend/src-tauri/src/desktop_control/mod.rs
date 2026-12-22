pub mod audit;
pub mod ax_trimmer;
pub mod commands;
pub mod docx_tools;
pub mod policy;
pub mod sidecar;

use serde::{Deserialize, Serialize};
use serde_json::Value;
use std::sync::Arc;
use tokio::sync::Mutex;

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct DesktopControlPolicy {
    pub enabled: bool,
    pub allowed_apps: Vec<String>,
    pub allowed_directories: Vec<String>,
    pub approval_mode: String,
    pub vision_enabled: bool,
}

impl Default for DesktopControlPolicy {
    fn default() -> Self {
        Self {
            enabled: false,
            allowed_apps: Vec::new(),
            allowed_directories: Vec::new(),
            approval_mode: "STRICT".to_string(),
            vision_enabled: false,
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DesktopToolExecutionRequest {
    pub run_id: Option<String>,
    pub call_id: Option<String>,
    pub tool_name: String,
    #[serde(default)]
    pub arguments: Value,
    #[serde(default)]
    pub approved: bool,
    #[serde(default)]
    pub expires_at: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DesktopToolExecutionResult {
    pub status: String,
    pub summary: String,
    pub output: Value,
    pub requires_approval: bool,
    pub approval_preview: Option<Value>,
    pub opened_path: Option<String>,
    pub elapsed_ms: u64,
    pub state_invalidated: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DesktopHealthInfo {
    pub sidecar_available: bool,
    pub sidecar_path: Option<String>,
    pub sidecar_running: bool,
    pub policy_enabled: bool,
    pub allowed_app_count: usize,
    pub allowed_directory_count: usize,
    pub platform: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DesktopGuardStatus {
    pub active: bool,
    pub app: Option<String>,
    pub step: Option<u32>,
    pub max_steps: Option<u32>,
    pub message: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DesktopAuditEntry {
    pub timestamp: String,
    pub run_id: Option<String>,
    pub call_id: Option<String>,
    pub tool_name: String,
    pub target: Option<String>,
    pub status: String,
    pub summary: String,
    pub elapsed_ms: u64,
}

#[derive(Default)]
pub struct DesktopControlState {
    pub sidecar: Arc<sidecar::OcuSidecarManager>,
    pub policy_lock: Arc<Mutex<()>>,
}
