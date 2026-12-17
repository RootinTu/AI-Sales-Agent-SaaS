use tauri::Manager;

mod desktop_control;
mod resumable_updater;

#[cfg(target_os = "windows")]
const TASKBAR_ICON: tauri::image::Image<'static> = tauri::include_image!("icons/taskbar-dark.png");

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
                if let tauri::WindowEvent::CloseRequested { .. } = event {
                    let state = window.state::<desktop_control::DesktopControlState>();
                    let sidecar = state.sidecar.clone();
                    tauri::async_runtime::spawn(async move {
                        let mut mgr = sidecar.lock().await;
                        mgr.emergency_stop().await;
                    });
                }
            }
        })
        .run(tauri::generate_context!())
        .expect("AI Sales Agent 桌面端启动失败");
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
