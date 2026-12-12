use brivexa_input::{InputProcessor, NormalizedOutputState};
use brivexa_outputs::dsu::DsuSharedState;
use brivexa_outputs::{
    create_adapter_for_slot, NullOrTestAdapter, OutputAdapter, UnavailableAdapter,
};
use brivexa_protocol::crypto::SessionCipher;
use brivexa_protocol::layout::LayoutSnapshot;
use brivexa_protocol::replay::ReplayWindow;
use brivexa_protocol::schema::{GameProfile, OutputAdapterKind};
use brivexa_protocol::wire::{PacketType, RawInputSnapshot, FLAG_HAS_MOTION};
use serde::{Deserialize, Serialize};
use std::net::SocketAddr;
use std::time::{Duration, Instant};

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct SlotStatus {
    pub player_slot: u8,
    pub connected: bool,
    pub device_id: Option<String>,
    pub device_name: Option<String>,
    pub profile_id: String,
    pub layout_id: Option<String>,
    pub layout: Option<LayoutSnapshot>,
    pub packets_received: u64,
    pub packets_dropped: u64,
    pub battery_pct: Option<u8>,
    pub adapter_ready: bool,
    pub adapter_detail: String,
    pub last_rtt_ms: Option<f32>,
    pub jitter_ms: Option<f32>,
    pub live_buttons: u32,
    pub live_lx: f32,
    pub live_ly: f32,
    pub live_rx: f32,
    pub live_ry: f32,
    /// Bias-corrected angular velocity reported by the phone (rad/s).
    pub live_gyro: [f32; 3],
    /// Linear acceleration reported by the phone (m/s^2, gravity included).
    pub live_accel: [f32; 3],
    /// True when the most recent input packet carried the motion flag.
    pub motion_active: bool,
    /// Screen rotation (0/90/180/270) reported by the phone.
    pub motion_rotation: u16,
    /// False when the desktop turned gyro/motion output off for this slot.
    pub motion_enabled: bool,
}

pub struct PlayerPipeline {
    pub player_slot: u8,
    pub session: Option<ActiveSession>,
    pub profile: GameProfile,
    /// Last layout snapshot reported by the phone (for desktop mirroring).
    pub layout: Option<LayoutSnapshot>,
    pub processor: InputProcessor,
    pub adapter: Box<dyn OutputAdapter>,
    pub last_output: NormalizedOutputState,
    /// Whether the most recent input snapshot carried live motion data.
    pub motion_active: bool,
    /// Screen rotation in degrees reported alongside the motion sample.
    pub motion_rotation: u16,
    /// Desktop-controlled gyro/motion kill switch for this slot.
    pub motion_enabled: bool,
}

pub struct ActiveSession {
    pub device_id: String,
    pub device_name: String,
    pub cipher: SessionCipher,
    pub replay: ReplayWindow,
    pub peer_addr: Option<SocketAddr>,
    pub last_packet_at: Instant,
    pub packets_received: u64,
    pub packets_dropped: u64,
    pub battery_pct: Option<u8>,
    pub server_seq: u64,
    pub timed_out_neutralized: bool,
    pub last_rtt_ms: Option<f32>,
    pub jitter_ms: Option<f32>,
}

impl PlayerPipeline {
    pub fn new(player_slot: u8, use_test_adapter: bool) -> Self {
        let default_kind = if cfg!(target_os = "linux") {
            OutputAdapterKind::LinuxUinput
        } else {
            OutputAdapterKind::WindowsXinput
        };
        let adapter: Box<dyn OutputAdapter> = if use_test_adapter {
            Box::new(NullOrTestAdapter::new(default_kind))
        } else {
            create_adapter_for_slot(player_slot, default_kind).unwrap_or_else(|error| {
                tracing::warn!(
                    player_slot,
                    kind = ?default_kind,
                    "virtual output adapter unavailable: {error}"
                );
                Box::new(UnavailableAdapter::new(default_kind, error.to_string()))
            })
        };
        Self {
            player_slot,
            session: None,
            profile: GameProfile::default_gamepad(default_kind),
            layout: None,
            processor: InputProcessor::new(),
            adapter,
            last_output: NormalizedOutputState::neutral(),
            motion_active: false,
            motion_rotation: 0,
            motion_enabled: true,
        }
    }

    pub fn neutralize(&mut self) {
        self.processor.reset();
        self.last_output = NormalizedOutputState::neutral();
        self.motion_active = false;
        self.motion_rotation = 0;
        let _ = self.adapter.neutralize();
    }

    pub fn status(&self) -> SlotStatus {
        let health = self.adapter.health();
        match &self.session {
            Some(s) => SlotStatus {
                player_slot: self.player_slot,
                connected: !s.timed_out_neutralized,
                device_id: Some(s.device_id.clone()),
                device_name: Some(s.device_name.clone()),
                profile_id: self.profile.id.clone(),
                layout_id: self.profile.layout_id.clone(),
                layout: self.layout.clone(),
                packets_received: s.packets_received,
                packets_dropped: s.packets_dropped,
                battery_pct: s.battery_pct,
                adapter_ready: health.ready,
                adapter_detail: health.detail,
                last_rtt_ms: s.last_rtt_ms,
                jitter_ms: s.jitter_ms,
                live_buttons: self.last_output.buttons.bits(),
                live_lx: self.last_output.lx,
                live_ly: self.last_output.ly,
                live_rx: self.last_output.rx,
                live_ry: self.last_output.ry,
                live_gyro: self.last_output.gyro,
                live_accel: self.last_output.accel,
                motion_active: self.motion_active,
                motion_rotation: self.motion_rotation,
                motion_enabled: self.motion_enabled,
            },
            None => SlotStatus {
                player_slot: self.player_slot,
                connected: false,
                device_id: None,
                device_name: None,
                profile_id: self.profile.id.clone(),
                layout_id: self.profile.layout_id.clone(),
                layout: self.layout.clone(),
                packets_received: 0,
                packets_dropped: 0,
                battery_pct: None,
                adapter_ready: health.ready,
                adapter_detail: health.detail,
                last_rtt_ms: None,
                jitter_ms: None,
                live_buttons: 0,
                live_lx: 0.0,
                live_ly: 0.0,
                live_rx: 0.0,
                live_ry: 0.0,
                live_gyro: [0.0; 3],
                live_accel: [0.0; 3],
                motion_active: false,
                motion_rotation: 0,
                motion_enabled: self.motion_enabled,
            },
        }
    }
}

pub struct SlotManager {
    pub pipelines: [PlayerPipeline; 4],
    dsu: DsuSharedState,
}

impl SlotManager {
    pub fn new(dsu: DsuSharedState) -> Self {
        Self::new_with_mode(dsu, false)
    }

    pub fn new_for_tests(dsu: DsuSharedState) -> Self {
        Self::new_with_mode(dsu, true)
    }

    fn new_with_mode(dsu: DsuSharedState, use_test_adapter: bool) -> Self {
        Self {
            pipelines: [
                PlayerPipeline::new(1, use_test_adapter),
                PlayerPipeline::new(2, use_test_adapter),
                PlayerPipeline::new(3, use_test_adapter),
                PlayerPipeline::new(4, use_test_adapter),
            ],
            dsu,
        }
    }

    pub fn find_free_or_device_slot(&self, device_id: &str) -> Option<u8> {
        if let Some(p) = self
            .pipelines
            .iter()
            .find(|p| p.session.as_ref().is_some_and(|s| s.device_id == device_id))
        {
            return Some(p.player_slot);
        }
        self.pipelines
            .iter()
            .find(|p| p.session.is_none())
            .map(|p| p.player_slot)
    }

    pub fn set_layout(
        &mut self,
        player_slot: u8,
        layout_id: Option<String>,
        layout: Option<LayoutSnapshot>,
    ) {
        if let Some(p) = (player_slot as usize)
            .checked_sub(1)
            .and_then(|i| self.pipelines.get_mut(i))
        {
            if let Some(id) = layout_id {
                p.profile.layout_id = Some(id);
            }
            if layout.is_some() {
                p.layout = layout;
            }
        }
    }

    /// Updates the mirrored layout for whichever session owns `session_id`.
    pub fn set_layout_for_session(&mut self, session_id: u32, layout: LayoutSnapshot) {
        for p in &mut self.pipelines {
            if p.session
                .as_ref()
                .is_some_and(|s| s.cipher.session_id() == session_id)
            {
                p.profile.layout_id = Some(layout.id.clone());
                p.layout = Some(layout);
                break;
            }
        }
    }

    /// Toggles desktop-side gyro/motion output for a player slot.
    pub fn set_motion_enabled(&mut self, player_slot: u8, enabled: bool) {
        let Some(idx) = (player_slot as usize).checked_sub(1).filter(|&i| i < 4) else {
            return;
        };
        let p = &mut self.pipelines[idx];
        p.motion_enabled = enabled;
        if !enabled {
            p.motion_active = false;
            p.last_output.gyro = [0.0; 3];
            p.last_output.accel = [0.0; 3];
            let connected = p.session.is_some();
            let state = p.last_output;
            let _ = p.adapter.apply_state(&state);
            self.dsu.update_slot(idx, connected, state);
        }
    }

    /// Builds an encrypted control datagram addressed to the phone in `player_slot`.
    /// Used for desktop-initiated actions such as asking the phone to resend its layout.
    pub fn control_datagram_for_slot(
        &mut self,
        player_slot: u8,
        packet_type: PacketType,
        payload: &[u8],
    ) -> Option<(Vec<u8>, SocketAddr)> {
        let idx = (player_slot as usize).checked_sub(1)?;
        let pipeline = self.pipelines.get_mut(idx)?;
        let session = pipeline.session.as_mut()?;
        let peer = session.peer_addr?;
        session.server_seq = session.server_seq.wrapping_add(1);
        let seq = session.server_seq;
        let datagram = session
            .cipher
            .seal_datagram(packet_type, seq, payload)
            .ok()?;
        Some((datagram, peer))
    }

    pub fn attach_session(
        &mut self,
        player_slot: u8,
        device_id: String,
        device_name: String,
        cipher: SessionCipher,
    ) -> Result<(), String> {
        let idx = (player_slot as usize)
            .checked_sub(1)
            .filter(|&i| i < 4)
            .ok_or_else(|| "player_slot must be 1..=4".to_string())?;
        // Reset before attaching so a reconnect never inherits held controls
        self.pipelines[idx].neutralize();
        self.pipelines[idx].session = Some(ActiveSession {
            device_id,
            device_name,
            cipher,
            replay: ReplayWindow::new(),
            peer_addr: None,
            last_packet_at: Instant::now(),
            packets_received: 0,
            packets_dropped: 0,
            battery_pct: None,
            server_seq: 0,
            timed_out_neutralized: false,
            last_rtt_ms: None,
            jitter_ms: None,
        });
        self.dsu
            .update_slot(idx, true, NormalizedOutputState::neutral());
        Ok(())
    }

    pub fn disconnect_slot(&mut self, player_slot: u8) {
        if let Some(idx) = (player_slot as usize).checked_sub(1).filter(|&i| i < 4) {
            self.pipelines[idx].neutralize();
            self.pipelines[idx].session = None;
            self.dsu
                .update_slot(idx, false, NormalizedOutputState::neutral());
        }
    }

    pub fn neutralize_all(&mut self) {
        for idx in 0..4 {
            self.pipelines[idx].neutralize();
            self.dsu
                .update_slot(idx, false, NormalizedOutputState::neutral());
        }
    }

    pub fn process_udp_datagram(
        &mut self,
        datagram: &[u8],
        peer: SocketAddr,
    ) -> Option<(PacketType, Vec<u8>, SessionCipher, u64)> {
        if datagram.len() < 16 {
            return None;
        }
        let session_id = u32::from_le_bytes(datagram[4..8].try_into().ok()?);
        for idx in 0..4 {
            let p = &mut self.pipelines[idx];
            let Some(session) = p.session.as_mut() else {
                continue;
            };
            if session.cipher.session_id() != session_id {
                continue;
            }
            let Ok((hdr, plaintext)) = session.cipher.open_datagram(datagram) else {
                session.packets_dropped += 1;
                return None;
            };
            if !session.replay.check_and_accept(hdr.sequence) {
                session.packets_dropped += 1;
                return None;
            }
            session.peer_addr = Some(peer);
            session.last_packet_at = Instant::now();
            session.packets_received += 1;
            session.timed_out_neutralized = false;

            if hdr.packet_type == PacketType::InputState {
                match RawInputSnapshot::decode(&plaintext) {
                    Ok(mut raw) => {
                        // The desktop Settings toggle mutes gyro/motion before it
                        // reaches the output adapter or the DSU motion server.
                        if !p.motion_enabled {
                            raw.flags &= !FLAG_HAS_MOTION;
                            raw.gyro = [0.0; 3];
                            raw.accel = [0.0; 3];
                        }
                        session.battery_pct = if raw.battery_pct <= 100 {
                            Some(raw.battery_pct)
                        } else {
                            None
                        };
                        p.motion_active = raw.has_motion();
                        p.motion_rotation = raw.screen_rotation();
                        let normalized = p.processor.process(&raw, &p.profile);
                        p.last_output = normalized;
                        let _ = p.adapter.apply_state(&normalized);
                        if p.profile.dsu_motion_enabled {
                            self.dsu.update_slot(idx, true, normalized);
                        }
                    }
                    Err(_) => {
                        session.packets_dropped += 1;
                    }
                }
                return None;
            } else {
                session.server_seq += 1;
                return Some((
                    hdr.packet_type,
                    plaintext,
                    session.cipher.clone(),
                    session.server_seq,
                ));
            }
        }
        None
    }

    pub fn tick_watchdogs(&mut self, timeout: Duration) {
        let now = Instant::now();
        for idx in 0..4 {
            let p = &mut self.pipelines[idx];
            let should_neutralize = p.session.as_ref().is_some_and(|s| {
                !s.timed_out_neutralized && now.duration_since(s.last_packet_at) >= timeout
            });
            if should_neutralize {
                p.neutralize();
                if let Some(s) = p.session.as_mut() {
                    s.timed_out_neutralized = true;
                }
                self.dsu
                    .update_slot(idx, true, NormalizedOutputState::neutral());
            }
        }
    }

    pub fn build_rumble_for_slot(
        &mut self,
        player_slot: u8,
        low_freq: u16,
        high_freq: u16,
        duration_ms: u16,
    ) -> Option<(SocketAddr, Vec<u8>)> {
        let idx = (player_slot as usize).checked_sub(1).filter(|&i| i < 4)?;
        let session = self.pipelines[idx].session.as_mut()?;
        let peer = session.peer_addr?;
        session.server_seq += 1;
        let payload = brivexa_protocol::wire::RumblePayload {
            low_freq,
            high_freq,
            duration_ms,
        }
        .encode();
        let pkt = session
            .cipher
            .seal_datagram(PacketType::RumbleFeedback, session.server_seq, &payload)
            .ok()?;
        Some((peer, pkt))
    }

    pub fn record_rtt_sample(&mut self, session_id: u32, rtt_ms: f32) {
        for p in &mut self.pipelines {
            if let Some(s) = p.session.as_mut() {
                if s.cipher.session_id() == session_id {
                    if let Some(prev) = s.last_rtt_ms {
                        let diff = (rtt_ms - prev).abs();
                        s.jitter_ms = Some(s.jitter_ms.map_or(diff, |j| j * 0.8 + diff * 0.2));
                    }
                    s.last_rtt_ms = Some(rtt_ms);
                    break;
                }
            }
        }
    }

    pub fn statuses(&self) -> Vec<SlotStatus> {
        self.pipelines.iter().map(PlayerPipeline::status).collect()
    }
}
