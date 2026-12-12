//! Cemuhook / DSU UDP server (`0.0.0.0:26760`) providing zero-driver
//! 6-axis motion and touch input to Yuzu, Ryujinx, Cemu, Dolphin, and RPCS3.

use brivexa_input::NormalizedOutputState;
use brivexa_protocol::wire::Buttons;
use std::net::SocketAddr;
use std::sync::{Arc, RwLock};
use std::time::{SystemTime, UNIX_EPOCH};
use tokio::net::UdpSocket;

pub const DEFAULT_DSU_ADDR: &str = "0.0.0.0:26760";
const DSU_PROTOCOL_VERSION: u16 = 1001;
const MSG_PROTOCOL_VERSION: u32 = 0x100000;
const MSG_CONTROLLER_INFO: u32 = 0x100001;
const MSG_CONTROLLER_DATA: u32 = 0x100002;

#[derive(Debug, Clone, Default)]
pub struct DsuSlotSnapshot {
    pub connected: bool,
    pub battery_pct: u8,
    pub state: NormalizedOutputState,
    pub packet_counter: u32,
}

#[derive(Clone, Default)]
pub struct DsuSharedState {
    pub slots: Arc<[RwLock<DsuSlotSnapshot>; 4]>,
}

impl DsuSharedState {
    pub fn update_slot(&self, slot_idx: usize, connected: bool, state: NormalizedOutputState) {
        if let Some(lock) = self.slots.get(slot_idx) {
            if let Ok(mut guard) = lock.write() {
                guard.connected = connected;
                guard.state = state;
                guard.packet_counter = guard.packet_counter.wrapping_add(1);
            }
        }
    }
}

pub async fn run_dsu_server(bind_addr: &str, shared: DsuSharedState) -> Result<(), std::io::Error> {
    use tokio::time::{interval, Duration, MissedTickBehavior};

    struct Subscriber {
        addr: SocketAddr,
        slot: u8,
        last_seen: std::time::Instant,
    }

    let socket = UdpSocket::bind(bind_addr).await?;
    let mut buf = [0u8; 256];
    let mut subscribers: Vec<Subscriber> = Vec::new();
    // Cemuhook clients register with one data request and then expect the
    // server to keep streaming. The reference server pushes every 5 ms, so do
    // the same for registered peers (one-shot replies are still sent below for
    // polling clients such as Yuzu/Eden).
    let mut ticker = interval(Duration::from_millis(5));
    ticker.set_missed_tick_behavior(MissedTickBehavior::Delay);

    loop {
        tokio::select! {
            _ = ticker.tick() => {
                subscribers.retain(|s| s.last_seen.elapsed() < Duration::from_secs(5));
                for sub in &subscribers {
                    let Some(lock) = shared.slots.get(sub.slot as usize) else {
                        continue;
                    };
                    let Ok(snap) = lock.read().map(|g| g.clone()) else {
                        continue;
                    };
                    if snap.connected {
                        let pkt = build_data_packet(sub.slot, &snap);
                        let _ = socket.send_to(&pkt, sub.addr).await;
                    }
                }
            }
            res = socket.recv_from(&mut buf) => {
                let Ok((len, peer)) = res else { break };
                if len < 20 || &buf[0..4] != b"DSUC" {
                    continue;
                }
                let msg_type = u32::from_le_bytes(buf[16..20].try_into().unwrap());
                match msg_type {
                    MSG_PROTOCOL_VERSION => {
                        let pkt = build_version_packet();
                        let _ = socket.send_to(&pkt, peer).await;
                    }
                    MSG_CONTROLLER_INFO if len >= 20 => {
                        let count = buf[20].min(4) as usize;
                        if count == 0 {
                            for slot in 0..4u8 {
                                let snap = shared.slots[slot as usize].read().unwrap().clone();
                                let pkt = build_info_packet(slot, snap.connected);
                                let _ = socket.send_to(&pkt, peer).await;
                            }
                        } else if len >= 24 + count {
                            for i in 0..count {
                                let slot = buf[24 + i];
                                if slot < 4 {
                                    let snap = shared.slots[slot as usize].read().unwrap().clone();
                                    let pkt = build_info_packet(slot, snap.connected);
                                    let _ = socket.send_to(&pkt, peer).await;
                                }
                            }
                        }
                    }
                    MSG_CONTROLLER_DATA if len >= 28 => {
                        let flags = buf[20];
                        let slot = buf[21];
                        let target_slots: Vec<u8> = if flags == 0 {
                            vec![0, 1, 2, 3]
                        } else if slot < 4 {
                            vec![slot]
                        } else {
                            Vec::new()
                        };
                        for s in target_slots {
                            if let Some(existing) = subscribers
                                .iter_mut()
                                .find(|sub| sub.addr == peer && sub.slot == s)
                            {
                                existing.last_seen = std::time::Instant::now();
                            } else {
                                subscribers.push(Subscriber {
                                    addr: peer,
                                    slot: s,
                                    last_seen: std::time::Instant::now(),
                                });
                            }
                            let snap = shared.slots[s as usize].read().unwrap().clone();
                            if snap.connected {
                                let pkt = build_data_packet(s, &snap);
                                let _ = socket.send_to(&pkt, peer).await;
                            }
                        }
                    }
                    _ => {}
                }
            }
        }
    }
    Ok(())
}

fn finalize_dsu_packet(mut pkt: Vec<u8>, msg_type: u32) -> Vec<u8> {
    pkt[0..4].copy_from_slice(b"DSUS");
    pkt[4..6].copy_from_slice(&DSU_PROTOCOL_VERSION.to_le_bytes());
    let payload_len = (pkt.len() - 16) as u16;
    pkt[6..8].copy_from_slice(&payload_len.to_le_bytes());
    pkt[8..12].copy_from_slice(&[0u8; 4]); // CRC placeholder
    pkt[12..16].copy_from_slice(&0x4258_0001u32.to_le_bytes()); // Server ID
    pkt[16..20].copy_from_slice(&msg_type.to_le_bytes());

    let crc = crc32fast::hash(&pkt);
    pkt[8..12].copy_from_slice(&crc.to_le_bytes());
    pkt
}

pub fn build_version_packet() -> Vec<u8> {
    let mut pkt = vec![0u8; 24];
    pkt[20..22].copy_from_slice(&DSU_PROTOCOL_VERSION.to_le_bytes());
    finalize_dsu_packet(pkt, MSG_PROTOCOL_VERSION)
}

pub fn build_info_packet(slot: u8, connected: bool) -> Vec<u8> {
    let mut pkt = vec![0u8; 100];
    pkt[20] = slot;
    pkt[21] = if connected { 2 } else { 0 }; // 2 = connected
    pkt[22] = 2; // Dual gyro model
    pkt[23] = if connected { 2 } else { 0 }; // Wi-Fi / LAN connection state
    pkt[24..30].copy_from_slice(&[0x42, 0x58, 0x00, 0x00, 0x00, slot + 1]);
    pkt[30] = 0x05; // Full battery
    pkt[31] = u8::from(connected); // Slot active flag
    finalize_dsu_packet(pkt, MSG_CONTROLLER_INFO)
}

pub fn build_data_packet(slot: u8, snap: &DsuSlotSnapshot) -> Vec<u8> {
    let mut pkt = vec![0u8; 100];
    pkt[20] = slot;
    pkt[21] = if snap.connected { 2 } else { 0 };
    pkt[22] = 2;
    pkt[23] = 2;
    pkt[24..30].copy_from_slice(&[0x42, 0x58, 0x00, 0x00, 0x00, slot + 1]);
    pkt[30] = 0x05;
    pkt[31] = u8::from(snap.connected);
    pkt[32..36].copy_from_slice(&snap.packet_counter.to_le_bytes());

    let b = snap.state.buttons;
    let mut mask1 = 0u8;
    if b.contains(Buttons::SELECT) {
        mask1 |= 1 << 0;
    }
    if b.contains(Buttons::LS) {
        mask1 |= 1 << 1;
    }
    if b.contains(Buttons::RS) {
        mask1 |= 1 << 2;
    }
    if b.contains(Buttons::START) {
        mask1 |= 1 << 3;
    }
    if b.contains(Buttons::DPAD_UP) {
        mask1 |= 1 << 4;
    }
    if b.contains(Buttons::DPAD_RIGHT) {
        mask1 |= 1 << 5;
    }
    if b.contains(Buttons::DPAD_DOWN) {
        mask1 |= 1 << 6;
    }
    if b.contains(Buttons::DPAD_LEFT) {
        mask1 |= 1 << 7;
    }

    let mut mask2 = 0u8;
    if b.contains(Buttons::LT_DIGITAL) {
        mask2 |= 1 << 0;
    }
    if b.contains(Buttons::RT_DIGITAL) {
        mask2 |= 1 << 1;
    }
    if b.contains(Buttons::LB) {
        mask2 |= 1 << 2;
    }
    if b.contains(Buttons::RB) {
        mask2 |= 1 << 3;
    }
    if b.contains(Buttons::NORTH) {
        mask2 |= 1 << 4;
    }
    if b.contains(Buttons::EAST) {
        mask2 |= 1 << 5;
    }
    if b.contains(Buttons::SOUTH) {
        mask2 |= 1 << 6;
    }
    if b.contains(Buttons::WEST) {
        mask2 |= 1 << 7;
    }

    pkt[36] = mask1;
    pkt[37] = mask2;
    pkt[38] = u8::from(b.contains(Buttons::SYSTEM));
    pkt[39] = u8::from(b.contains(Buttons::CAPTURE));

    let to_u8 = |v: f32| -> u8 { ((v.clamp(-1.0, 1.0) * 127.0) + 128.0).round() as u8 };
    pkt[40] = to_u8(snap.state.lx);
    pkt[41] = to_u8(-snap.state.ly);
    pkt[42] = to_u8(snap.state.rx);
    pkt[43] = to_u8(-snap.state.ry);

    // Touchpad slot 1 (bytes 56..62)
    pkt[56] = u8::from(snap.state.touch_active);
    pkt[57] = 1;
    let tx = (snap.state.touch_x.clamp(0.0, 1.0) * 1920.0).round() as u16;
    let ty = (snap.state.touch_y.clamp(0.0, 1.0) * 1080.0).round() as u16;
    pkt[58..60].copy_from_slice(&tx.to_le_bytes());
    pkt[60..62].copy_from_slice(&ty.to_le_bytes());

    let ts_us = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_micros() as u64)
        .unwrap_or(0);
    pkt[68..76].copy_from_slice(&ts_us.to_le_bytes());

    // Accel in G (9.80665 m/s^2)
    let g = 9.80665f32;
    for i in 0..3 {
        let off = 76 + i * 4;
        pkt[off..off + 4].copy_from_slice(&(snap.state.accel[i] / g).to_le_bytes());
    }
    // Gyro in deg/s
    let rad_to_deg = 180.0 / std::f32::consts::PI;
    for i in 0..3 {
        let off = 88 + i * 4;
        pkt[off..off + 4].copy_from_slice(&(snap.state.gyro[i] * rad_to_deg).to_le_bytes());
    }

    finalize_dsu_packet(pkt, MSG_CONTROLLER_DATA)
}
