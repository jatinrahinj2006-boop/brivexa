# Brivexa Wire Protocol & Normalized Input Specification (v1)

- **Protocol Version:** `1` (`PROTO_VERSION = 1`)
- **Discovery:** mDNS service `_brivexa._tcp.local` (control) + `_brivexa._udp.local` (real-time)
- **USB Fallback:** `adb reverse tcp:<tcp_port> tcp:<tcp_port>` and `adb forward` / TCP-encapsulated input frame fallback when UDP over ADB is unavailable.

## 1. Coordinate Frames, Ranges, and Units
- **Logical Face Buttons:** `south` (A/Cross), `east` (B/Circle), `west` (X/Square), `north` (Y/Triangle) — independent of visual artwork.
- **Digital Controls Bitmask (`u32`):**
  - `0`: `south`, `1`: `east`, `2`: `west`, `3`: `north`
  - `4`: `lb` (L1), `5`: `rb` (R1), `6`: `ls` (L3), `7`: `rs` (R3)
  - `8`: `start` (Options/+), `9`: `select` (View/-), `10`: `system` (Home/Guide), `11`: `capture`
  - `12`: `dpad_up`, `13`: `dpad_down`, `14`: `dpad_left`, `15`: `dpad_right`
  - `16`: `lt_digital`, `17`: `rt_digital`, `18`: `motion_active`, `19`: `shift_layer_1`
- **Sticks (`lx`, `ly`, `rx`, `ry`):** Normalized `f32` in `[-1.0, 1.0]`. Right is `+X`, Up is `+Y` (normalized mathematical Cartesian; output adapters invert `Y` if target OS/driver expects down-positive). Wire encoding: `i16` (`round(v * 32767.0)` clamped to `[-32767, 32767]`, `0` = exact neutral).
- **Triggers (`lt`, `rt`):** Normalized `f32` in `[0.0, 1.0]`. Wire encoding: `u16` (`round(v * 65535.0)`, `0` = neutral).
- **Touchpad (`touch_active: bool`, `touch_x: f32 [0.0, 1.0]`, `touch_y: f32 [0.0, 1.0]`):** Used for emulator touchscreens (Wii U / DS / 3DS / Switch) and PC touchpad mode.
- **Motion (Android Sensor Coordinate Frame, Right-Handed):**
  - `+X`: right edge of phone in portrait; `+Y`: top edge; `+Z`: out of screen toward user.
  - `gyro[3]`: angular velocity in **rad/s** `(gx, gy, gz)`.
  - `accel[3]`: linear acceleration including gravity in **m/s²** `(ax, ay, az)`.

## 2. Encrypted UDP Real-Time Packet (`BrivexaUdpFrame`)
Every UDP packet is authenticated and encrypted using **ChaCha20-Poly1305**:
- **Outer Header (16 bytes, unencrypted AAD):**
  - `magic[2]`: `"BX"` (`0x42, 0x58`)
  - `proto_ver`: `u8` (`1`)
  - `packet_type`: `u8` (`1 = InputState`, `2 = Ping`, `3 = Pong`, `4 = RumbleFeedback`)
  - `session_id`: `u32` (random per authenticated session)
  - `sequence`: `u64` (strictly monotonic per direction; forms 12-byte ChaCha20 nonce `[0u8; 4] || sequence.to_le_bytes()`)
- **Ciphertext + 16-byte Poly1305 Tag:**
  - `InputState` plaintext (**52 bytes** fixed little-endian):
    - `client_timestamp_us`: `u64`
    - `flags`: `u16` (`bit 0 = has_motion`, `bit 1 = has_touch`, `bit 2 = neutral_reset`)
    - `battery_pct`: `u8` (`0..=100`, `255 = unavailable`)
    - `reserved`: `u8`
    - `buttons`: `u32`
    - `lx`: `i16`, `ly`: `i16`, `rx`: `i16`, `ry`: `i16`
    - `lt`: `u16`, `rt`: `u16`
    - `touch_x`: `u16` (`0..=65535`), `touch_y`: `u16` (`0..=65535`)
    - `gyro`: `[f32; 3]` (12 bytes)
    - `accel`: `[f32; 3]` (12 bytes)
  - **Total decrypted payload:** `8 + 2 + 1 + 1 + 4 + 8 + 4 + 4 + 12 + 12 = 56 bytes`.
  - **Total UDP datagram:** `16 (AAD) + 56 (payload) + 16 (tag) = 88 bytes`.

## 3. Anti-Replay, Freshness, and Fail-Safe Rules
- Receiver maintains a **64-packet sliding replay window** per `session_id`. Duplicate, replayed, or stale (>64 behind max) packets are dropped before touching `OutputAdapter`.
- **Watchdog Timeout (`200 ms` default):** If no valid authenticated input/heartbeat packet arrives for a connected player slot within `200 ms`, the slot transitions to **Neutral State** (`buttons = 0`, sticks `0.0`, triggers `0.0`, touch inactive, motion zeroed) and applies neutral state to its `OutputAdapter`.
- **Reconnect / Rotation Hygiene:** Every reconnect or orientation switch resets button latches to neutral on both ends before streaming resumes.

## 4. TCP Control Channel (`Length-Prefixed Encrypted JSON`)
- Handshake uses **X25519 ephemeral key exchange + Ed25519 identity signature**, bound during first pairing by a **6-digit short-lived OTP** (120s TTL, max 5 tries with rate limiting) + explicit desktop user approval.
- After key agreement, control frames (`Hello`, `PairRequest`, `PairDecision`, `AssignPlayer`, `SyncProfile`, `SyncLayout`, `LatencyProbe`, `Disconnect`) are encrypted with the derived session key.
