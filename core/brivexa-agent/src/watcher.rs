use sysinfo::System;

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct DetectedProcess {
    pub name: String,
    pub pid: u32,
}

/// Lightweight non-invasive process scanner for auto-switching game/emulator profiles.
/// Never injects into processes or modifies game files.
pub struct ProcessWatcher {
    system: System,
}

impl Default for ProcessWatcher {
    fn default() -> Self {
        Self::new()
    }
}

impl ProcessWatcher {
    pub fn new() -> Self {
        Self {
            system: System::new(),
        }
    }

    pub fn scan_matching<'a>(&mut self, targets: &[&'a str]) -> Option<DetectedProcess> {
        self.system
            .refresh_processes(sysinfo::ProcessesToUpdate::All, true);
        for (pid, proc_info) in self.system.processes() {
            let pname = proc_info.name().to_string_lossy().to_lowercase();
            if targets.iter().any(|t| pname.contains(&t.to_lowercase())) {
                return Some(DetectedProcess {
                    name: proc_info.name().to_string_lossy().to_string(),
                    pid: pid.as_u32(),
                });
            }
        }
        None
    }
}
