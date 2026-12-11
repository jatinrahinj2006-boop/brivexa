use brivexa_agent::pairing::PairingManager;
use brivexa_agent::slots::SlotManager;
use brivexa_outputs::dsu::DsuSharedState;
use brivexa_protocol::crypto::{DeviceIdentity, EphemeralKeypair, SessionCipher};
use brivexa_protocol::wire::{Buttons, PacketType, RawInputSnapshot};
use std::net::{IpAddr, Ipv4Addr, SocketAddr};
use std::time::Duration;

fn dummy_cipher(sid: u32) -> SessionCipher {
    let a = EphemeralKeypair::generate();
    let b = EphemeralKeypair::generate();
    let pb = b.public_bytes();
    let key = a.derive_session_key(pb, sid, b"test");
    SessionCipher::new(sid, &key)
}

#[test]
fn pairing_requires_valid_otp_rate_limits_and_explicit_approval() {
    let mut pm = PairingManager::new();
    let id = DeviceIdentity::generate();
    let code = pm.issue_pairing_code();

    // Wrong codes rate-limit after 5 tries
    for _ in 0..5 {
        assert!(pm
            .verify_otp_and_request_approval(
                "dev1".into(),
                "Pixel".into(),
                id.public_key_bytes(),
                true,
                true,
                "000000"
            )
            .is_err());
    }
    let locked = pm.verify_otp_and_request_approval(
        "dev1".into(),
        "Pixel".into(),
        id.public_key_bytes(),
        true,
        true,
        &code,
    );
    assert!(locked.is_err());

    // Re-issue fresh code and succeed with explicit desktop approval
    let fresh = pm.issue_pairing_code();
    let req_id = pm
        .verify_otp_and_request_approval(
            "dev1".into(),
            "Pixel".into(),
            id.public_key_bytes(),
            true,
            true,
            &fresh,
        )
        .expect("otp valid");
    assert_eq!(pm.pending_approvals().len(), 1);
    pm.approve(&req_id, 2).expect("approved slot 2");
    assert_eq!(pm.take_decision(&req_id), Some(Ok(2)));
}

#[test]
fn four_player_isolation_and_watchdog_neutralization() {
    let dsu = DsuSharedState::default();
    let mut slots = SlotManager::new_for_tests(dsu.clone());

    let c1 = dummy_cipher(101);
    let c2 = dummy_cipher(202);
    slots
        .attach_session(1, "phone1".into(), "Phone 1".into(), c1.clone())
        .unwrap();
    slots
        .attach_session(2, "phone2".into(), "Phone 2".into(), c2.clone())
        .unwrap();

    let peer1 = SocketAddr::new(IpAddr::V4(Ipv4Addr::LOCALHOST), 50001);
    let peer2 = SocketAddr::new(IpAddr::V4(Ipv4Addr::LOCALHOST), 50002);

    let p1_pkt = c1
        .seal_datagram(
            PacketType::InputState,
            1,
            &RawInputSnapshot {
                buttons: Buttons::SOUTH,
                lx: 0.8,
                ..RawInputSnapshot::neutral()
            }
            .encode()
            .unwrap(),
        )
        .unwrap();
    let p2_pkt = c2
        .seal_datagram(
            PacketType::InputState,
            1,
            &RawInputSnapshot {
                buttons: Buttons::NORTH,
                rx: -0.6,
                ..RawInputSnapshot::neutral()
            }
            .encode()
            .unwrap(),
        )
        .unwrap();

    slots.process_udp_datagram(&p1_pkt, peer1);
    slots.process_udp_datagram(&p2_pkt, peer2);

    assert_eq!(slots.statuses()[0].packets_received, 1);
    assert_eq!(slots.statuses()[1].packets_received, 1);

    // Wait 30ms so timeout=20ms expires for slot 1 if we refresh slot 2 right before tick
    std::thread::sleep(Duration::from_millis(30));
    let p2_pkt2 = c2
        .seal_datagram(
            PacketType::InputState,
            2,
            &RawInputSnapshot {
                buttons: Buttons::NORTH,
                rx: -0.6,
                ..RawInputSnapshot::neutral()
            }
            .encode()
            .unwrap(),
        )
        .unwrap();
    slots.process_udp_datagram(&p2_pkt2, peer2);

    slots.tick_watchdogs(Duration::from_millis(20));

    let st = slots.statuses();
    assert!(!st[0].connected, "slot 1 should be timed out & neutralized");
    assert!(st[1].connected, "slot 2 must remain active and undisturbed");
}
