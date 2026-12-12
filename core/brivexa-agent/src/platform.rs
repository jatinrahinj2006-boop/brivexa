//! Host environment probes that explain whether an emulator can see the
//! Brivexa virtual controller.
//!
//! On Ubuntu many users install emulators from the Snap Store. Snap apps are
//! confined and only receive `/dev/input` access through the `joystick`
//! interface. That interface is *not* auto-connected for third-party snaps, so
//! the emulator can see the DSU motion stream (plain UDP) but not the uinput
//! gamepad. These helpers detect that state so the desktop can offer a fix
//! instead of silently doing nothing.

use serde::Serialize;

/// Name prefix used by `linux_uinput::LinuxUinputGamepad`.
pub const VIRTUAL_GAMEPAD_PREFIX: &str = "Brivexa Virtual Controller";

/// Snap names that are emulators/game frontends and therefore need joystick
/// access to see Brivexa's virtual gamepads.
const EMULATOR_SNAP_HINTS: &[&str] = &[
    "eden",
    "eden-fresh",
    "yuzu",
    "citron",
    "sudachi",
    "ryujinx",
    "cemu",
    "dolphin",
    "rpcs3",
    "pcsx2",
    "retroarch",
    "ppsspp",
    "melonds",
    "duckstation",
    "lime3ds",
    "azahar",
    "sudachi-fresh",
    "citron-emu",
];

/// A virtual controller currently registered with the kernel.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct VirtualGamepad {
    pub name: String,
    pub event_nodes: Vec<String>,
}

/// Connection state of the `joystick` snap interface for one snap.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct SnapJoystickStatus {
    pub snap: String,
    pub connected: bool,
    /// True when the snap looks like an emulator/game frontend.
    pub emulator: bool,
}

/// True when `snap` matches one of the known emulator snap names.
pub fn snap_is_emulator(snap: &str) -> bool {
    let name = snap.to_ascii_lowercase();
    EMULATOR_SNAP_HINTS
        .iter()
        .any(|hint| name == *hint || name.starts_with(&format!("{hint}-")))
}

/// Lists the Brivexa uinput gamepads the kernel currently knows about.
///
/// This is the ground truth for "was a virtual pad actually created". Reading
/// sysfs cannot fail in a way worth reporting, so an empty vector simply means
/// the agent has not created any pads (or a different agent is running).
pub fn virtual_gamepads() -> Vec<VirtualGamepad> {
    #[cfg(target_os = "linux")]
    {
        let mut pads = Vec::new();
        let Ok(entries) = std::fs::read_dir("/sys/class/input") else {
            return pads;
        };
        for entry in entries.flatten() {
            let name = entry.file_name();
            let name = name.to_string_lossy();
            if !name.starts_with("input") {
                continue;
            }
            let Ok(raw_name) = std::fs::read_to_string(entry.path().join("name")) else {
                continue;
            };
            let raw_name = raw_name.trim();
            if !raw_name.starts_with(VIRTUAL_GAMEPAD_PREFIX) {
                continue;
            }

            // Joystick nodes (js0, js1, ...) live in /sys/class/input/jsN, so the
            // index is not derivable from the inputN directory. Report the
            // event nodes instead, which is enough for diagnostics.
            let mut event_nodes = Vec::new();
            if let Ok(children) = std::fs::read_dir(entry.path()) {
                for child in children.flatten() {
                    let child_name = child.file_name().to_string_lossy().to_string();
                    if child_name.starts_with("event") {
                        event_nodes.push(child_name);
                    }
                }
            }
            event_nodes.sort();

            pads.push(VirtualGamepad {
                name: raw_name.to_string(),
                event_nodes,
            });
        }
        pads.sort_by(|a, b| a.name.cmp(&b.name));
        pads
    }
    #[cfg(not(target_os = "linux"))]
    {
        Vec::new()
    }
}

/// Reads the snaps that declare the `joystick` plug, then checks whether each
/// one is actually connected to the `:joystick` slot.
#[cfg(target_os = "linux")]
pub fn snap_joystick_status() -> Vec<SnapJoystickStatus> {
    let mut statuses = Vec::new();
    let output = std::process::Command::new("snap")
        .args(["interface", "joystick"])
        .output();
    let Ok(output) = output else {
        return statuses;
    };
    if !output.status.success() {
        return statuses;
    }
    let plugs = parse_snap_interface_plugs(&String::from_utf8_lossy(&output.stdout));
    for snap in plugs {
        let connections = std::process::Command::new("snap")
            .args(["connections", &snap])
            .output();
        let connected = connections
            .ok()
            .filter(|out| out.status.success())
            .and_then(|out| {
                let text = String::from_utf8_lossy(&out.stdout).into_owned();
                parse_snap_joystick_connection(&text, &snap)
            })
            .unwrap_or(false);
        statuses.push(SnapJoystickStatus {
            emulator: snap_is_emulator(&snap),
            snap,
            connected,
        });
    }
    statuses
}

#[cfg(not(target_os = "linux"))]
pub fn snap_joystick_status() -> Vec<SnapJoystickStatus> {
    Vec::new()
}

/// Parses the `plugs:` section of `snap interface joystick`.
pub fn parse_snap_interface_plugs(text: &str) -> Vec<String> {
    let mut plugs = Vec::new();
    let mut in_plugs = false;
    for line in text.lines() {
        let trimmed = line.trim();
        if trimmed == "plugs:" {
            in_plugs = true;
            continue;
        }
        if trimmed.ends_with(':') && !trimmed.starts_with('-') {
            // Reached `slots:` or any other section.
            in_plugs = false;
            continue;
        }
        if in_plugs {
            if let Some(name) = trimmed.strip_prefix("- ") {
                let name = name.trim();
                if !name.is_empty() {
                    plugs.push(name.to_string());
                }
            }
        }
    }
    plugs
}

/// Parses `snap connections <snap>` and returns whether the joystick plug for
/// that snap is connected to a slot.
pub fn parse_snap_joystick_connection(text: &str, snap: &str) -> Option<bool> {
    for line in text.lines().skip(1) {
        let mut fields = line.split_whitespace();
        if fields.next() != Some("joystick") {
            continue;
        }
        let Some(plug) = fields.next() else {
            continue;
        };
        let Some((plug_snap, plug_iface)) = plug.split_once(':') else {
            continue;
        };
        if plug_snap != snap || plug_iface != "joystick" {
            continue;
        }
        let slot = fields.next().unwrap_or("-");
        return Some(slot != "-");
    }
    None
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_snap_interface_plugs() {
        let text = "\
name:          joystick
summary:       allows access to joystick devices
plugs:
  - brave
  - eden-fresh
slots:
  - snapd
";
        assert_eq!(
            parse_snap_interface_plugs(text),
            vec!["brave".to_string(), "eden-fresh".to_string()]
        );
    }

    #[test]
    fn detects_disconnected_joystick_plug() {
        let text = "\
Interface               Plug                               Slot                     Notes
joystick                eden-fresh:joystick                -                        -
";
        assert_eq!(
            parse_snap_joystick_connection(text, "eden-fresh"),
            Some(false)
        );
    }

    #[test]
    fn detects_connected_joystick_plug() {
        let text = "\
Interface               Plug                               Slot                     Notes
joystick                eden-fresh:joystick                :joystick                -
";
        assert_eq!(
            parse_snap_joystick_connection(text, "eden-fresh"),
            Some(true)
        );
    }

    #[test]
    fn ignores_other_snaps_joystick_lines() {
        let text = "\
Interface               Plug                               Slot                     Notes
joystick                brave:joystick                     -                        -
";
        assert_eq!(parse_snap_joystick_connection(text, "eden-fresh"), None);
    }

    #[test]
    fn emulator_hint_matching() {
        assert!(snap_is_emulator("eden-fresh"));
        assert!(snap_is_emulator("yuzu"));
        assert!(snap_is_emulator("retroarch"));
        assert!(!snap_is_emulator("brave"));
    }
}
