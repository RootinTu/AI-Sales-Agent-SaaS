use std::sync::atomic::{AtomicBool, Ordering};
use std::time::Duration;
use tauri::Manager;

mod desktop_control;
mod resumable_updater;

#[cfg(target_os = "windows")]
const TASKBAR_ICON: tauri::image::Image<'static> = tauri::include_image!("icons/taskbar-dark.png");

static MAIN_WINDOW_CLOSING: AtomicBool = AtomicBool::new(false);

fn begin_shutdown(flag: &AtomicBool) -> bool {
    !flag.swap(true, Ordering::SeqCst)
}

#[cfg_attr(mobile, tauri::mobile_entry_point)]
pub fn run() {
    tauri::Builder::default()
        .plugin(tauri_plugin_opener::init())
        .plugin(tauri_plugin_process::init())
        .plugin(tauri_plugin_updater::Builder::new().build())
        .manage(desktop_control::DesktopControlState::default())
        .invoke_handler(tauri::generate_handler![
            resumable_updater::check_resumable_update,
            resumable_updater::download_resumable_update,
            resumable_updater::install_resumable_update,
            desktop_control::commands::desktop_control_get_policy,
            desktop_control::commands::desktop_control_save_policy,
            desktop_control::commands::desktop_control_health,
            desktop_control::commands::desktop_control_list_running_apps,
            desktop_control::commands::desktop_control_execute,
            desktop_control::commands::desktop_control_emergency_stop,
            desktop_control::commands::desktop_control_set_guard_status,
            desktop_control::commands::desktop_control_get_audit_logs,
        ])
        .setup(|app| {
            if let Some(window) = app.get_webview_window("main") {
                let _ = window.set_title("AI Sales Agent");
                #[cfg(target_os = "windows")]
                window.set_icon(TASKBAR_ICON)?;
            }
            Ok(())
        })
        .on_window_event(|window, event| {
            if window.label() == "main" {
                if let tauri::WindowEvent::CloseRequested { api, .. } = event {
                    // 拦截主窗口直接关闭：先急停清理侧车进程，再销毁包含隐藏 desktop-guard 在内的所有窗口并退出进程，
                    // 避免隐藏守护条窗口导致 Tauri 2 事件循环永不结束而残留后台僵尸进程。
                    api.prevent_close();
                    if !begin_shutdown(&MAIN_WINDOW_CLOSING) {
                        return;
                    }
                    let app_handle = window.app_handle().clone();
                    let state = window.state::<desktop_control::DesktopControlState>();
                    let sidecar = state.sidecar.clone();
                    tauri::async_runtime::spawn(async move {
                        let _ = tokio::time::timeout(
                            Duration::from_millis(800),
                            sidecar.emergency_stop(),
                        )
                        .await;
                        for (_, w) in app_handle.webview_windows() {
                            let _ = w.destroy();
                        }
                        app_handle.exit(0);
                    });
                }
            }
        })
        .run(tauri::generate_context!())
        .expect("AI Sales Agent 桌面端启动失败");
}

#[cfg(test)]
mod shutdown_tests {
    use super::*;

    #[test]
    fn begin_shutdown_triggers_once_and_prevents_duplicate_close_races() {
        let guard = AtomicBool::new(false);
        assert!(begin_shutdown(&guard));
        assert!(!begin_shutdown(&guard));
        assert!(!begin_shutdown(&guard));
    }
}

#[cfg(all(test, target_os = "windows"))]
mod tests {
    use super::TASKBAR_ICON;

    #[test]
    fn taskbar_icon_keeps_dark_background_and_transparent_corners() {
        assert_eq!((TASKBAR_ICON.width(), TASKBAR_ICON.height()), (128, 128));
        assert_eq!(TASKBAR_ICON.rgba()[3], 0);
        let offset = (16 * TASKBAR_ICON.width() as usize + 16) * 4;
        assert!(TASKBAR_ICON.rgba()[offset..offset + 3]
            .iter()
            .all(|&v| v < 80));
        assert!(TASKBAR_ICON.rgba()[offset + 3] >= 250);
    }
}
