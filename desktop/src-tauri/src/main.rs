#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

use brivexa_agent::ipc::{IpcRequest, IpcResponse};
use brivexa_agent::platform::{self, SnapJoystickStatus, VirtualGamepad};
use serde::Serialize;
use std::net::UdpSocket;
use std::path::PathBuf;
use std::process::{Command, Stdio};
use std::time::Duration;
use tauri::menu::{Menu, MenuItem};
use tauri::tray::TrayIconBuilder;
use tauri::{Manager, WindowEvent};
use tokio::io::{AsyncBufReadExt, AsyncWriteExt, BufReader};

#[derive(Debug, Serialize)]
struct SystemHealth {
    os: String,
    uinput_accessible: bool,
    uinput_detail: String,
    lan_ips: Vec<String>,
    virtual_gamepads: Vec<VirtualGamepad>,
    snap_joystick: Vec<SnapJoystickStatus>,
}

async fn send_ipc(req: IpcRequest) -> Result<IpcResponse, String> {
    #[cfg(unix)]
    {
        tokio::time::timeout(Duration::from_secs(3), async {
            let sock = brivexa_agent::default_ipc_socket_path();
            let stream = tokio::net::UnixStream::connect(&sock)
                .await
                .map_err(|e| format!("brivexa-agent IPC unavailable ({}): {e}", sock.display()))?;
            let (r, mut w) = stream.into_split();
            let mut line = serde_json::to_vec(&req).map_err(|e| e.to_string())?;
            line.push(b'\n');
            w.write_all(&line).await.map_err(|e| e.to_string())?;

            let mut reader = BufReader::new(r);
            let mut resp_line = String::new();
            reader
                .read_line(&mut resp_line)
                .await
                .map_err(|e| e.to_string())?;
            serde_json::from_str::<IpcResponse>(&resp_line).map_err(|e| e.to_string())
        })
        .await
        .map_err(|_| "brivexa-agent IPC timed out after 3 seconds".to_string())?
    }
    #[cfg(windows)]
    {
        tokio::time::timeout(Duration::from_secs(3), async {
            let stream = tokio::net::windows::named_pipe::ClientOptions::new()
                .open(brivexa_agent::default_ipc_pipe_name())
                .map_err(|e| format!("brivexa-agent IPC pipe unavailable: {e}"))?;
            let (r, mut w) = tokio::io::split(stream);
            let mut line = serde_json::to_vec(&req).map_err(|e| e.to_string())?;
            line.push(b'\n');
            w.write_all(&line).await.map_err(|e| e.to_string())?;

            let mut reader = BufReader::new(r);
            let mut resp_line = String::new();
            reader
                .read_line(&mut resp_line)
                .await
                .map_err(|e| e.to_string())?;
            serde_json::from_str::<IpcResponse>(&resp_line).map_err(|e| e.to_string())
        })
        .await
        .map_err(|_| "brivexa-agent IPC timed out after 3 seconds".to_string())?
    }
    #[cfg(not(any(unix, windows)))]
    {
        let _ = req;
        Err("Brivexa agent IPC is not supported on this platform".into())
    }
}

fn find_agent_binary(app: &tauri::AppHandle) -> Option<PathBuf> {
    let agent_name = if cfg!(windows) {
        "brivexa-agent.exe"
    } else {
        "brivexa-agent"
    };
    if let Ok(resource_dir) = app.path().resource_dir() {
        let bundled = resource_dir.join(agent_name);
        if bundled.is_file() {
            return Some(bundled);
        }
    }
    if let Ok(exe) = std::env::current_exe() {
        if let Some(dir) = exe.parent() {
            let sibling = dir.join(agent_name);
            if sibling.exists() {
                return Some(sibling);
            }
        }
    }
    let dev_bin = PathBuf::from(env!("CARGO_MANIFEST_DIR"))
        .join("../../core/target/debug")
        .join(agent_name);
    if dev_bin.exists() {
        return Some(dev_bin);
    }
    None
}

async fn wait_for_agent(timeout: Duration) -> bool {
    let deadline = tokio::time::Instant::now() + timeout;
    while tokio::time::Instant::now() < deadline {
        if send_ipc(IpcRequest::GetStatus).await.is_ok() {
            return true;
        }
        tokio::time::sleep(Duration::from_millis(100)).await;
    }
    false
}

async fn wait_for_agent_gone(timeout: Duration) -> bool {
    let deadline = tokio::time::Instant::now() + timeout;
    while tokio::time::Instant::now() < deadline {
        if send_ipc(IpcRequest::GetStatus).await.is_err() {
            return true;
        }
        tokio::time::sleep(Duration::from_millis(100)).await;
    }
    false
}

async fn ensure_agent_running(app: &tauri::AppHandle, force_restart: bool) {
    if force_restart {
        let _ = send_ipc(IpcRequest::ShutdownAgent).await;
        // Wait for the old agent to actually release the socket/ports instead
        // of sleeping a fixed 250 ms and racing a still-running process.
        let _ = wait_for_agent_gone(Duration::from_secs(3)).await;
    } else if send_ipc(IpcRequest::GetStatus).await.is_ok() {
        return;
    }

    if let Some(bin) = find_agent_binary(app) {
        let _ = Command::new(bin)
            .stdin(Stdio::null())
            .stdout(Stdio::null())
            .stderr(Stdio::null())
            .spawn();
        // Give the freshly spawned agent a chance to bind its ports and IPC
        // socket so the first dashboard poll does not race startup.
        let _ = wait_for_agent(Duration::from_secs(4)).await;
    }
}

#[tauri::command]
async fn agent_status() -> Result<IpcResponse, String> {
    send_ipc(IpcRequest::GetStatus).await
}

#[tauri::command]
async fn create_pairing_code() -> Result<IpcResponse, String> {
    send_ipc(IpcRequest::CreatePairingCode).await
}

#[tauri::command]
async fn approve_pairing(request_id: String, player_slot: u8) -> Result<IpcResponse, String> {
    send_ipc(IpcRequest::ApprovePairing {
        request_id,
        player_slot,
    })
    .await
}

#[tauri::command]
async fn reject_pairing(request_id: String) -> Result<IpcResponse, String> {
    send_ipc(IpcRequest::RejectPairing { request_id }).await
}

#[tauri::command]
async fn disconnect_slot(player_slot: u8) -> Result<IpcResponse, String> {
    send_ipc(IpcRequest::DisconnectSlot { player_slot }).await
}

#[tauri::command]
async fn identify_player(player_slot: u8) -> Result<IpcResponse, String> {
    send_ipc(IpcRequest::IdentifyPlayer { player_slot }).await
}

#[tauri::command]
async fn request_slot_layout(player_slot: u8) -> Result<IpcResponse, String> {
    send_ipc(IpcRequest::RequestSlotLayout { player_slot }).await
}

#[tauri::command]
async fn set_slot_motion(player_slot: u8, enabled: bool) -> Result<IpcResponse, String> {
    send_ipc(IpcRequest::SetSlotMotion {
        player_slot,
        enabled,
    })
    .await
}

#[tauri::command]
async fn pause_all_slots() -> Result<(), String> {
    for slot in 1..=4 {
        let _ = send_ipc(IpcRequest::DisconnectSlot { player_slot: slot }).await;
    }
    Ok(())
}

#[tauri::command]
async fn scan_running_processes() -> Result<Vec<String>, String> {
    let targets = [
        "yuzu",
        "ryujinx",
        "dolphin",
        "cemu",
        "rpcs3",
        "pcsx2",
        "retroarch",
        "citron",
    ];
    #[cfg(target_os = "linux")]
    let out = std::process::Command::new("ps")
        .args(["-eo", "comm="])
        .output();
    #[cfg(target_os = "windows")]
    let out = std::process::Command::new("tasklist")
        .args(["/FO", "CSV", "/NH"])
        .output();
    #[cfg(not(any(target_os = "linux", target_os = "windows")))]
    let out: std::io::Result<std::process::Output> = Err(std::io::Error::other("unsupported"));

    let Ok(output) = out else {
        return Ok(Vec::new());
    };
    let text = String::from_utf8_lossy(&output.stdout).to_lowercase();
    let mut found = Vec::new();
    for t in targets {
        if text.contains(t) {
            found.push(t.to_string());
        }
    }
    Ok(found)
}

#[tauri::command]
async fn revoke_device(device_id: String) -> Result<IpcResponse, String> {
    send_ipc(IpcRequest::RevokeDevice { device_id }).await
}

#[tauri::command]
async fn restart_agent(app: tauri::AppHandle) -> Result<(), String> {
    let _ = send_ipc(IpcRequest::ShutdownAgent).await;
    let _ = wait_for_agent_gone(Duration::from_secs(3)).await;
    ensure_agent_running(&app, false).await;
    Ok(())
}

#[tauri::command]
async fn check_system_health() -> SystemHealth {
    let (uinput_accessible, uinput_detail) = check_uinput();
    let mut lan_ips = Vec::new();
    if let Ok(sock) = UdpSocket::bind("0.0.0.0:0") {
        if sock.connect("8.8.8.8:80").is_ok() {
            if let Ok(addr) = sock.local_addr() {
                lan_ips.push(addr.ip().to_string());
            }
        }
    }
    SystemHealth {
        os: std::env::consts::OS.to_string(),
        uinput_accessible,
        uinput_detail,
        lan_ips,
        virtual_gamepads: platform::virtual_gamepads(),
        snap_joystick: platform::snap_joystick_status(),
    }
}

/// Grants the `joystick` snap interface to an emulator installed from the Snap
/// Store. Snap confinement hides `/dev/input` from the app until this is done,
/// which makes the virtual gamepad invisible even while DSU motion still works.
#[tauri::command]
async fn grant_snap_joystick(snap: String) -> Result<String, String> {
    if snap.is_empty()
        || !snap
            .chars()
            .all(|c| c.is_ascii_alphanumeric() || c == '-' || c == '_')
    {
        return Err("invalid snap name".into());
    }

    tokio::task::spawn_blocking(move || {
        let target = format!("{snap}:joystick");
        // `pkexec` raises the desktop authentication prompt; snapd still
        // enforces its own policy for the privileged `snap connect` call.
        let output = Command::new("pkexec")
            .args(["snap", "connect", &target])
            .output()
            .map_err(|e| {
                format!("could not launch pkexec ({e}); run `sudo snap connect {target}` manually")
            })?;
        if output.status.success() {
            Ok(format!("Joystick access granted to {snap}"))
        } else {
            let stderr = String::from_utf8_lossy(&output.stderr).trim().to_string();
            Err(if stderr.is_empty() {
                format!("snap connect failed; run `sudo snap connect {target}` manually")
            } else {
                format!("snap connect failed: {stderr}")
            })
        }
    })
    .await
    .map_err(|e| e.to_string())?
}

fn check_uinput() -> (bool, String) {
    #[cfg(target_os = "linux")]
    {
        use std::fs::OpenOptions;
        match OpenOptions::new()
            .read(true)
            .write(true)
            .open("/dev/uinput")
        {
            Ok(_) => (true, "/dev/uinput is accessible (rw)".into()),
            Err(e) => (false, format!("/dev/uinput unavailable: {e}")),
        }
    }
    #[cfg(not(target_os = "linux"))]
    {
        (false, "Not on Linux".into())
    }
}

fn main() {
    tauri::Builder::default()
        .setup(|app| {
            let app_handle = app.handle().clone();
            tauri::async_runtime::spawn(async move {
                // Reuse a healthy agent instead of killing it on every launch.
                // Force-restart is available from the tray menu / Driver Center.
                ensure_agent_running(&app_handle, false).await;
            });

            let open_item = MenuItem::with_id(app, "open", "Open Dashboard", true, None::<&str>)?;
            let pause_item =
                MenuItem::with_id(app, "pause", "Pause All Controllers", true, None::<&str>)?;
            let restart_item = MenuItem::with_id(
                app,
                "restart",
                "Restart Controller Agent",
                true,
                None::<&str>,
            )?;
            let exit_item = MenuItem::with_id(
                app,
                "exit",
                "Exit (Stops Controller Sessions)",
                true,
                None::<&str>,
            )?;
            let menu =
                Menu::with_items(app, &[&open_item, &pause_item, &restart_item, &exit_item])?;

            let mut tray_builder = TrayIconBuilder::new()
                .menu(&menu)
                .tooltip("Brivexa — Background Controller Agent Active")
                .on_menu_event(|app, event| match event.id.as_ref() {
                    "open" => {
                        if let Some(win) = app.get_webview_window("main") {
                            let _ = win.show();
                            let _ = win.set_focus();
                        }
                    }
                    "pause" => {
                        tauri::async_runtime::spawn(async {
                            let _ = pause_all_slots().await;
                        });
                    }
                    "restart" => {
                        let app = app.clone();
                        tauri::async_runtime::spawn(async move {
                            let _ = restart_agent(app).await;
                        });
                    }
                    "exit" => {
                        tauri::async_runtime::block_on(async {
                            let _ = send_ipc(IpcRequest::ShutdownAgent).await;
                        });
                        app.exit(0);
                    }
                    _ => {}
                });

            if let Some(icon) = app.default_window_icon() {
                tray_builder = tray_builder.icon(icon.clone());
            }
            let _tray = tray_builder.build(app)?;
            Ok(())
        })
        .on_window_event(|window, event| {
            if let WindowEvent::CloseRequested { api, .. } = event {
                // Spec §6.5: Close minimizes to tray while brivexa-agent continues running
                let _ = window.hide();
                api.prevent_close();
            }
        })
        .invoke_handler(tauri::generate_handler![
            agent_status,
            create_pairing_code,
            approve_pairing,
            reject_pairing,
            disconnect_slot,
            identify_player,
            request_slot_layout,
            set_slot_motion,
            pause_all_slots,
            scan_running_processes,
            revoke_device,
            restart_agent,
            check_system_health,
            grant_snap_joystick,
        ])
        .run(tauri::generate_context!())
        .expect("error running Brivexa desktop");
}
