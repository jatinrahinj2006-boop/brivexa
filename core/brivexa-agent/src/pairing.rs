use serde::{Deserialize, Serialize};
use std::collections::HashMap;
use std::path::Path;
use std::time::{Duration, Instant};

const OTP_TTL: Duration = Duration::from_secs(120);
const MAX_OTP_ATTEMPTS: u32 = 5;

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct TrustedDevice {
    pub device_id: String,
    pub device_name: String,
    pub ed25519_pubkey: [u8; 32],
    pub has_gyro: bool,
    pub has_accel: bool,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct TrustedDeviceStore {
    pub devices: HashMap<String, TrustedDevice>,
    #[serde(skip)]
    path: Option<std::path::PathBuf>,
}

impl TrustedDeviceStore {
    pub fn load_or_default(path: &Path) -> Self {
        let mut store = std::fs::read(path)
            .ok()
            .and_then(|b| serde_json::from_slice::<Self>(&b).ok())
            .unwrap_or_default();
        store.path = Some(path.to_path_buf());
        store
    }

    pub fn get(&self, device_id: &str) -> Option<&TrustedDevice> {
        self.devices.get(device_id)
    }

    pub fn upsert_device(
        &mut self,
        device_id: String,
        device_name: String,
        ed25519_pubkey: [u8; 32],
        has_gyro: bool,
        has_accel: bool,
    ) {
        self.devices.insert(
            device_id.clone(),
            TrustedDevice {
                device_id,
                device_name,
                ed25519_pubkey,
                has_gyro,
                has_accel,
            },
        );
        self.save();
    }

    pub fn revoke(&mut self, device_id: &str) -> bool {
        let removed = self.devices.remove(device_id).is_some();
        if removed {
            self.save();
        }
        removed
    }

    fn save(&self) {
        let Some(path) = &self.path else {
            return;
        };
        if let Some(parent) = path.parent() {
            let _ = std::fs::create_dir_all(parent);
        }
        if let Ok(json) = serde_json::to_vec_pretty(self) {
            let _ = std::fs::write(path, json);
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct PendingApproval {
    pub request_id: String,
    pub device_id: String,
    pub device_name: String,
    pub has_gyro: bool,
    pub has_accel: bool,
}

pub struct PairingManager {
    active_otp: Option<(String, Instant)>,
    failed_attempts: u32,
    pending: HashMap<String, PendingApproval>,
    decisions: HashMap<String, Result<u8, String>>,
}

impl Default for PairingManager {
    fn default() -> Self {
        Self::new()
    }
}

impl PairingManager {
    pub fn new() -> Self {
        Self {
            active_otp: None,
            failed_attempts: 0,
            pending: HashMap::new(),
            decisions: HashMap::new(),
        }
    }

    pub fn issue_pairing_code(&mut self) -> String {
        let code_num: u32 = rand::random::<u32>() % 1_000_000;
        let code = format!("{code_num:06}");
        self.active_otp = Some((code.clone(), Instant::now()));
        self.failed_attempts = 0;
        code
    }

    pub fn verify_otp_and_request_approval(
        &mut self,
        device_id: String,
        device_name: String,
        _pubkey: [u8; 32],
        has_gyro: bool,
        has_accel: bool,
        submitted_otp: &str,
    ) -> Result<String, String> {
        if self.failed_attempts >= MAX_OTP_ATTEMPTS {
            return Err("too many failed pairing attempts; generate a new pairing code".into());
        }
        let Some((expected, created_at)) = &self.active_otp else {
            self.failed_attempts += 1;
            return Err("no active pairing code on desktop".into());
        };
        if created_at.elapsed() > OTP_TTL {
            self.active_otp = None;
            return Err("pairing code expired".into());
        }
        if expected != submitted_otp {
            self.failed_attempts += 1;
            return Err("invalid pairing code".into());
        }

        // Consume OTP after single successful verification
        self.active_otp = None;
        let req_id = format!("req_{:08x}", rand::random::<u32>());
        self.pending.insert(
            req_id.clone(),
            PendingApproval {
                request_id: req_id.clone(),
                device_id,
                device_name,
                has_gyro,
                has_accel,
            },
        );
        Ok(req_id)
    }

    pub fn pending_approvals(&self) -> Vec<PendingApproval> {
        self.pending.values().cloned().collect()
    }

    pub fn approve(&mut self, request_id: &str, player_slot: u8) -> Result<(), String> {
        if !(1..=4).contains(&player_slot) {
            return Err("player_slot must be 1..=4".into());
        }
        if self.pending.remove(request_id).is_none() {
            return Err("unknown pairing request".into());
        }
        self.decisions
            .insert(request_id.to_string(), Ok(player_slot));
        Ok(())
    }

    pub fn reject(&mut self, request_id: &str, reason: &str) -> Result<(), String> {
        if self.pending.remove(request_id).is_none() {
            return Err("unknown pairing request".into());
        }
        self.decisions
            .insert(request_id.to_string(), Err(reason.to_string()));
        Ok(())
    }

    pub fn take_decision(&mut self, request_id: &str) -> Option<Result<u8, String>> {
        self.decisions.remove(request_id)
    }
}
