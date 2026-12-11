use brivexa_protocol::crypto::{
    verify_device_signature, DeviceIdentity, EphemeralKeypair, SessionCipher,
};
use brivexa_protocol::replay::ReplayWindow;
use brivexa_protocol::schema::{ControllerLayout, GameProfile};
use brivexa_protocol::wire::{
    Buttons, PacketType, RawInputSnapshot, FLAG_HAS_MOTION, FLAG_ROTATION_LANDSCAPE,
    FLAG_ROTATION_REVERSED, INPUT_PAYLOAD_LEN,
};
use brivexa_protocol::ProtocolError;

#[test]
fn screen_rotation_flags_decode_to_degrees() {
    let mut snap = RawInputSnapshot::neutral();
    assert_eq!(snap.screen_rotation(), 0);
    assert!(!snap.is_landscape());

    snap.flags = FLAG_ROTATION_LANDSCAPE;
    assert_eq!(snap.screen_rotation(), 90);
    assert!(snap.is_landscape());

    snap.flags = FLAG_ROTATION_REVERSED;
    assert_eq!(snap.screen_rotation(), 180);
    assert!(!snap.is_landscape());

    snap.flags = FLAG_ROTATION_LANDSCAPE | FLAG_ROTATION_REVERSED;
    assert_eq!(snap.screen_rotation(), 270);
    assert!(snap.is_landscape());
}

#[test]
fn raw_input_roundtrip_and_neutral_safety() {
    let snap = RawInputSnapshot {
        client_timestamp_us: 123_456_789,
        flags: FLAG_HAS_MOTION,
        battery_pct: 84,
        buttons: Buttons::SOUTH | Buttons::RB | Buttons::DPAD_LEFT,
        lx: -0.75,
        ly: 0.5,
        rx: 1.0,
        ry: -1.0,
        lt: 0.25,
        rt: 0.99,
        touch_x: 0.5,
        touch_y: 0.5,
        gyro: [0.12, -0.45, 0.01],
        accel: [0.0, 9.81, 0.1],
    };

    let bytes = snap.encode().expect("encode");
    assert_eq!(bytes.len(), INPUT_PAYLOAD_LEN);
    let decoded = RawInputSnapshot::decode(&bytes).expect("decode");
    assert_eq!(decoded.buttons, snap.buttons);
    assert!((decoded.lx - snap.lx).abs() < 1e-4);
    assert!((decoded.rt - snap.rt).abs() < 1e-4);
    assert_eq!(decoded.gyro, snap.gyro);
    assert_eq!(decoded.battery_pct, 84);
}

#[test]
fn rejects_nan_and_impossible_sensor_values() {
    let mut bad = RawInputSnapshot::neutral();
    bad.lx = f32::NAN;
    assert!(matches!(bad.encode(), Err(ProtocolError::InvalidValue)));

    let mut bad_gyro = RawInputSnapshot::neutral();
    bad_gyro.gyro[0] = 5000.0;
    assert!(matches!(
        bad_gyro.encode(),
        Err(ProtocolError::InvalidValue)
    ));
}

#[test]
fn encrypted_datagram_auth_and_replay_window() {
    let phone_id = DeviceIdentity::generate();
    let msg = b"brivexa-pair-check";
    let sig = phone_id.sign(msg);
    verify_device_signature(&phone_id.public_key_bytes(), msg, &sig).expect("valid sig");

    let eph_a = EphemeralKeypair::generate();
    let eph_b = EphemeralKeypair::generate();
    let pub_a = eph_a.public_bytes();
    let pub_b = eph_b.public_bytes();
    let sid = 0xCAFE_BEEF;

    let key_a = eph_a.derive_session_key(pub_b, sid, b"otp123");
    let key_b = eph_b.derive_session_key(pub_a, sid, b"otp123");
    assert_eq!(key_a, key_b);

    let tx = SessionCipher::new(sid, &key_a);
    let rx = SessionCipher::new(sid, &key_b);
    let mut replay = ReplayWindow::new();

    let payload = RawInputSnapshot {
        buttons: Buttons::NORTH,
        lx: 0.4,
        ..RawInputSnapshot::neutral()
    }
    .encode()
    .unwrap();

    let mut dgram = tx
        .seal_datagram(PacketType::InputState, 1, &payload)
        .unwrap();
    let (hdr, pt) = rx.open_datagram(&dgram).unwrap();
    assert_eq!(pt, payload);
    assert_eq!(hdr.sequence, 1);
    assert!(replay.check_and_accept(hdr.sequence));
    // Replay rejected
    assert!(!replay.check_and_accept(hdr.sequence));

    // Tampered ciphertext rejected
    let last = dgram.len() - 1;
    dgram[last] ^= 0xFF;
    assert!(matches!(
        rx.open_datagram(&dgram),
        Err(ProtocolError::DecryptionFailed)
    ));
}

#[test]
fn replay_window_handles_out_of_order_and_stale() {
    let mut w = ReplayWindow::new();
    assert!(!w.check_and_accept(0));
    assert!(w.check_and_accept(10));
    assert!(w.check_and_accept(8)); // out-of-order within window
    assert!(!w.check_and_accept(8)); // duplicate
    assert!(w.check_and_accept(100));
    assert!(!w.check_and_accept(10)); // stale (> 64 behind)
}

#[test]
fn rejects_malformed_and_oversized_schemas() {
    let bad_layout = br#"{"schema_version": 99, "id": "bad!", "name": "Test", "orientation": "landscape", "landscape_widgets": []}"#;
    assert!(ControllerLayout::parse_and_validate(bad_layout).is_err());

    let oversized = vec![b' '; 600 * 1024];
    assert!(GameProfile::parse_and_validate(&oversized).is_err());
}
