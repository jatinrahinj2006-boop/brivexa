use crate::layout::LayoutSnapshot;
use crate::schema::{ControllerLayout, GameProfile};
use serde::{Deserialize, Serialize};

/// Messages exchanged over the reliable TCP control channel (including USB ADB reverse).
#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
#[serde(tag = "type", rename_all = "snake_case")]
pub enum ControlMessage {
    PairHello {
        proto_ver: u8,
        device_id: String,
        device_name: String,
        ed25519_pubkey: [u8; 32],
        x25519_ephemeral: [u8; 32],
        has_gyro: bool,
        has_accel: bool,
        #[serde(default)]
        layout_id: Option<String>,
        #[serde(default)]
        layout: Option<LayoutSnapshot>,
    },
    PairChallenge {
        proto_ver: u8,
        host_name: String,
        host_ed25519_pubkey: [u8; 32],
        host_x25519_ephemeral: [u8; 32],
        sas_code: String,
    },
    PairVerify {
        otp_hmac_or_code: String,
        signature: Vec<u8>,
    },
    PairResult {
        approved: bool,
        session_id: u32,
        udp_port: u16,
        player_slot: Option<u8>,
        reason: Option<String>,
    },
    ReconnectHello {
        proto_ver: u8,
        device_id: String,
        x25519_ephemeral: [u8; 32],
        timestamp_us: u64,
        signature: Vec<u8>,
        #[serde(default)]
        layout_id: Option<String>,
        #[serde(default)]
        layout: Option<LayoutSnapshot>,
    },
    ReconnectAck {
        accepted: bool,
        session_id: u32,
        udp_port: u16,
        player_slot: u8,
        host_x25519_ephemeral: [u8; 32],
        reason: Option<String>,
    },
    PlayerAssigned {
        player_slot: u8,
    },
    SyncProfile {
        profile: GameProfile,
    },
    SyncLayout {
        layout: ControllerLayout,
    },
    Disconnect {
        reason: String,
    },
    Error {
        code: String,
        message: String,
    },
}
