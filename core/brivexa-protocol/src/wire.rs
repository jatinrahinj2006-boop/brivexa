use crate::{ProtocolError, MAGIC, PROTO_VERSION};
use bitflags::bitflags;

pub const HEADER_LEN: usize = 16;
pub const INPUT_PAYLOAD_LEN: usize = 56;
pub const PING_PONG_LEN: usize = 24;
pub const RUMBLE_LEN: usize = 6;

pub const FLAG_HAS_MOTION: u16 = 1 << 0;
pub const FLAG_HAS_TOUCH: u16 = 1 << 1;
pub const FLAG_NEUTRAL_RESET: u16 = 1 << 2;
/// Screen is rotated into landscape (90 or 270 degrees).
pub const FLAG_ROTATION_LANDSCAPE: u16 = 1 << 3;
/// Screen rotation is in the reversed half (180 or 270 degrees).
pub const FLAG_ROTATION_REVERSED: u16 = 1 << 4;

#[repr(u8)]
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum PacketType {
    InputState = 1,
    Ping = 2,
    Pong = 3,
    RumbleFeedback = 4,
    /// Phone-owned controller layout snapshot (JSON) for desktop mirroring.
    LayoutSync = 5,
    /// Desktop asks the phone to resend its current controller layout.
    LayoutRequest = 6,
}

impl TryFrom<u8> for PacketType {
    type Error = ProtocolError;

    fn try_from(value: u8) -> Result<Self, Self::Error> {
        match value {
            1 => Ok(Self::InputState),
            2 => Ok(Self::Ping),
            3 => Ok(Self::Pong),
            4 => Ok(Self::RumbleFeedback),
            5 => Ok(Self::LayoutSync),
            6 => Ok(Self::LayoutRequest),
            other => Err(ProtocolError::UnknownPacketType(other)),
        }
    }
}

bitflags! {
    #[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
    pub struct Buttons: u32 {
        const SOUTH       = 1 << 0;
        const EAST        = 1 << 1;
        const WEST        = 1 << 2;
        const NORTH       = 1 << 3;
        const LB          = 1 << 4;
        const RB          = 1 << 5;
        const LS          = 1 << 6;
        const RS          = 1 << 7;
        const START       = 1 << 8;
        const SELECT      = 1 << 9;
        const SYSTEM      = 1 << 10;
        const CAPTURE     = 1 << 11;
        const DPAD_UP     = 1 << 12;
        const DPAD_DOWN   = 1 << 13;
        const DPAD_LEFT   = 1 << 14;
        const DPAD_RIGHT  = 1 << 15;
        const LT_DIGITAL  = 1 << 16;
        const RT_DIGITAL  = 1 << 17;
        const MOTION_HOLD = 1 << 18;
        const SHIFT_L1    = 1 << 19;
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct PacketHeader {
    pub proto_ver: u8,
    pub packet_type: PacketType,
    pub session_id: u32,
    pub sequence: u64,
}

impl PacketHeader {
    pub fn encode(&self) -> [u8; HEADER_LEN] {
        let mut buf = [0u8; HEADER_LEN];
        buf[0..2].copy_from_slice(&MAGIC);
        buf[2] = self.proto_ver;
        buf[3] = self.packet_type as u8;
        buf[4..8].copy_from_slice(&self.session_id.to_le_bytes());
        buf[8..16].copy_from_slice(&self.sequence.to_le_bytes());
        buf
    }

    pub fn decode(bytes: &[u8]) -> Result<Self, ProtocolError> {
        if bytes.len() < HEADER_LEN {
            return Err(ProtocolError::PacketTooShort {
                expected: HEADER_LEN,
                actual: bytes.len(),
            });
        }
        if bytes[0..2] != MAGIC {
            return Err(ProtocolError::InvalidMagic);
        }
        let proto_ver = bytes[2];
        if proto_ver != PROTO_VERSION {
            return Err(ProtocolError::UnsupportedVersion(proto_ver));
        }
        let packet_type = PacketType::try_from(bytes[3])?;
        let session_id = u32::from_le_bytes(bytes[4..8].try_into().unwrap());
        let sequence = u64::from_le_bytes(bytes[8..16].try_into().unwrap());
        Ok(Self {
            proto_ver,
            packet_type,
            session_id,
            sequence,
        })
    }
}

/// Full-state snapshot transmitted over the real-time UDP channel.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct RawInputSnapshot {
    pub client_timestamp_us: u64,
    pub flags: u16,
    pub battery_pct: u8,
    pub buttons: Buttons,
    pub lx: f32,
    pub ly: f32,
    pub rx: f32,
    pub ry: f32,
    pub lt: f32,
    pub rt: f32,
    pub touch_x: f32,
    pub touch_y: f32,
    pub gyro: [f32; 3],
    pub accel: [f32; 3],
}

impl Default for RawInputSnapshot {
    fn default() -> Self {
        Self::neutral()
    }
}

impl RawInputSnapshot {
    pub fn neutral() -> Self {
        Self {
            client_timestamp_us: 0,
            flags: FLAG_NEUTRAL_RESET,
            battery_pct: 255,
            buttons: Buttons::empty(),
            lx: 0.0,
            ly: 0.0,
            rx: 0.0,
            ry: 0.0,
            lt: 0.0,
            rt: 0.0,
            touch_x: 0.0,
            touch_y: 0.0,
            gyro: [0.0; 3],
            accel: [0.0; 3],
        }
    }

    pub fn has_motion(&self) -> bool {
        (self.flags & FLAG_HAS_MOTION) != 0
    }

    pub fn has_touch(&self) -> bool {
        (self.flags & FLAG_HAS_TOUCH) != 0
    }

    /// Screen rotation in degrees (0, 90, 180, 270) reported by the phone.
    ///
    /// The phone rotates gyro/accelerometer samples into this screen frame, so
    /// the desktop can show orientation-aware values without extra math.
    pub fn screen_rotation(&self) -> u16 {
        let landscape = (self.flags & FLAG_ROTATION_LANDSCAPE) != 0;
        let reversed = (self.flags & FLAG_ROTATION_REVERSED) != 0;
        (if reversed { 180 } else { 0 }) + (if landscape { 90 } else { 0 })
    }

    pub fn is_landscape(&self) -> bool {
        let rotation = self.screen_rotation();
        rotation == 90 || rotation == 270
    }

    pub fn encode(&self) -> Result<[u8; INPUT_PAYLOAD_LEN], ProtocolError> {
        self.validate_finite()?;
        let mut buf = [0u8; INPUT_PAYLOAD_LEN];
        buf[0..8].copy_from_slice(&self.client_timestamp_us.to_le_bytes());
        buf[8..10].copy_from_slice(&self.flags.to_le_bytes());
        buf[10] = self.battery_pct;
        buf[11] = 0;
        buf[12..16].copy_from_slice(&self.buttons.bits().to_le_bytes());
        buf[16..18].copy_from_slice(&quantize_axis(self.lx).to_le_bytes());
        buf[18..20].copy_from_slice(&quantize_axis(self.ly).to_le_bytes());
        buf[20..22].copy_from_slice(&quantize_axis(self.rx).to_le_bytes());
        buf[22..24].copy_from_slice(&quantize_axis(self.ry).to_le_bytes());
        buf[24..26].copy_from_slice(&quantize_unit(self.lt).to_le_bytes());
        buf[26..28].copy_from_slice(&quantize_unit(self.rt).to_le_bytes());
        buf[28..30].copy_from_slice(&quantize_unit(self.touch_x).to_le_bytes());
        buf[30..32].copy_from_slice(&quantize_unit(self.touch_y).to_le_bytes());
        for i in 0..3 {
            let g_off = 32 + i * 4;
            let a_off = 44 + i * 4;
            buf[g_off..g_off + 4].copy_from_slice(&self.gyro[i].to_le_bytes());
            buf[a_off..a_off + 4].copy_from_slice(&self.accel[i].to_le_bytes());
        }
        Ok(buf)
    }

    pub fn decode(bytes: &[u8]) -> Result<Self, ProtocolError> {
        if bytes.len() != INPUT_PAYLOAD_LEN {
            return Err(ProtocolError::PacketTooShort {
                expected: INPUT_PAYLOAD_LEN,
                actual: bytes.len(),
            });
        }
        let client_timestamp_us = u64::from_le_bytes(bytes[0..8].try_into().unwrap());
        let flags = u16::from_le_bytes(bytes[8..10].try_into().unwrap());
        let battery_pct = bytes[10];
        let raw_buttons = u32::from_le_bytes(bytes[12..16].try_into().unwrap());
        let buttons = Buttons::from_bits_truncate(raw_buttons);

        let lx = dequantize_axis(i16::from_le_bytes(bytes[16..18].try_into().unwrap()));
        let ly = dequantize_axis(i16::from_le_bytes(bytes[18..20].try_into().unwrap()));
        let rx = dequantize_axis(i16::from_le_bytes(bytes[20..22].try_into().unwrap()));
        let ry = dequantize_axis(i16::from_le_bytes(bytes[22..24].try_into().unwrap()));
        let lt = dequantize_unit(u16::from_le_bytes(bytes[24..26].try_into().unwrap()));
        let rt = dequantize_unit(u16::from_le_bytes(bytes[26..28].try_into().unwrap()));
        let touch_x = dequantize_unit(u16::from_le_bytes(bytes[28..30].try_into().unwrap()));
        let touch_y = dequantize_unit(u16::from_le_bytes(bytes[30..32].try_into().unwrap()));

        let mut gyro = [0.0f32; 3];
        let mut accel = [0.0f32; 3];
        for i in 0..3 {
            let g_off = 32 + i * 4;
            let a_off = 44 + i * 4;
            gyro[i] = f32::from_le_bytes(bytes[g_off..g_off + 4].try_into().unwrap());
            accel[i] = f32::from_le_bytes(bytes[a_off..a_off + 4].try_into().unwrap());
        }

        let snap = Self {
            client_timestamp_us,
            flags,
            battery_pct,
            buttons,
            lx,
            ly,
            rx,
            ry,
            lt,
            rt,
            touch_x,
            touch_y,
            gyro,
            accel,
        };
        snap.validate_finite()?;
        Ok(snap)
    }

    fn validate_finite(&self) -> Result<(), ProtocolError> {
        let all = [
            self.lx,
            self.ly,
            self.rx,
            self.ry,
            self.lt,
            self.rt,
            self.touch_x,
            self.touch_y,
        ]
        .into_iter()
        .chain(self.gyro)
        .chain(self.accel);

        for v in all {
            if !v.is_finite() {
                return Err(ProtocolError::InvalidValue);
            }
        }
        // Reject impossible gyro/accel magnitudes (> 200 rad/s or > 500 m/s^2)
        if self.gyro.iter().any(|g| g.abs() > 200.0) || self.accel.iter().any(|a| a.abs() > 500.0) {
            return Err(ProtocolError::InvalidValue);
        }
        Ok(())
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct LatencyProbe {
    pub t1_client_send_us: u64,
    pub t2_server_recv_us: u64,
    pub t3_server_send_us: u64,
}

impl LatencyProbe {
    pub fn encode(&self) -> [u8; PING_PONG_LEN] {
        let mut buf = [0u8; PING_PONG_LEN];
        buf[0..8].copy_from_slice(&self.t1_client_send_us.to_le_bytes());
        buf[8..16].copy_from_slice(&self.t2_server_recv_us.to_le_bytes());
        buf[16..24].copy_from_slice(&self.t3_server_send_us.to_le_bytes());
        buf
    }

    pub fn decode(bytes: &[u8]) -> Result<Self, ProtocolError> {
        if bytes.len() != PING_PONG_LEN {
            return Err(ProtocolError::PacketTooShort {
                expected: PING_PONG_LEN,
                actual: bytes.len(),
            });
        }
        Ok(Self {
            t1_client_send_us: u64::from_le_bytes(bytes[0..8].try_into().unwrap()),
            t2_server_recv_us: u64::from_le_bytes(bytes[8..16].try_into().unwrap()),
            t3_server_send_us: u64::from_le_bytes(bytes[16..24].try_into().unwrap()),
        })
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct RumblePayload {
    pub low_freq: u16,
    pub high_freq: u16,
    pub duration_ms: u16,
}

impl RumblePayload {
    pub fn encode(&self) -> [u8; RUMBLE_LEN] {
        let mut buf = [0u8; RUMBLE_LEN];
        buf[0..2].copy_from_slice(&self.low_freq.to_le_bytes());
        buf[2..4].copy_from_slice(&self.high_freq.to_le_bytes());
        buf[4..6].copy_from_slice(&self.duration_ms.to_le_bytes());
        buf
    }

    pub fn decode(bytes: &[u8]) -> Result<Self, ProtocolError> {
        if bytes.len() != RUMBLE_LEN {
            return Err(ProtocolError::PacketTooShort {
                expected: RUMBLE_LEN,
                actual: bytes.len(),
            });
        }
        Ok(Self {
            low_freq: u16::from_le_bytes(bytes[0..2].try_into().unwrap()),
            high_freq: u16::from_le_bytes(bytes[2..4].try_into().unwrap()),
            duration_ms: u16::from_le_bytes(bytes[4..6].try_into().unwrap()),
        })
    }
}

fn quantize_axis(v: f32) -> i16 {
    (v.clamp(-1.0, 1.0) * 32767.0).round() as i16
}

fn dequantize_axis(v: i16) -> f32 {
    if v == i16::MIN {
        -1.0
    } else {
        (v as f32 / 32767.0).clamp(-1.0, 1.0)
    }
}

fn quantize_unit(v: f32) -> u16 {
    (v.clamp(0.0, 1.0) * 65535.0).round() as u16
}

fn dequantize_unit(v: u16) -> f32 {
    (v as f32 / 65535.0).clamp(0.0, 1.0)
}
