use brivexa_agent::ipc::{handle_ipc_request, IpcRequest, IpcResponse};
use brivexa_agent::{AgentConfig, AgentRuntime};
use brivexa_protocol::control::ControlMessage;
use brivexa_protocol::crypto::{DeviceIdentity, EphemeralKeypair, SessionCipher};
use brivexa_protocol::wire::{
    Buttons, LatencyProbe, PacketType, RawInputSnapshot, FLAG_HAS_MOTION, FLAG_ROTATION_LANDSCAPE,
};
use brivexa_protocol::PROTO_VERSION;
use std::net::TcpListener as StdTcpListener;
use std::sync::Arc;
use std::time::Duration;
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::net::{TcpStream, UdpSocket};
use tokio::sync::watch;

fn free_port() -> u16 {
    StdTcpListener::bind("127.0.0.1:0")
        .unwrap()
        .local_addr()
        .unwrap()
        .port()
}

async fn write_msg(stream: &mut TcpStream, msg: &ControlMessage) {
    let data = serde_json::to_vec(msg).unwrap();
    stream
        .write_all(&(data.len() as u32).to_be_bytes())
        .await
        .unwrap();
    stream.write_all(&data).await.unwrap();
}

async fn read_msg(stream: &mut TcpStream) -> ControlMessage {
    let mut len_buf = [0u8; 4];
    stream.read_exact(&mut len_buf).await.unwrap();
    let len = u32::from_be_bytes(len_buf) as usize;
    let mut buf = vec![0u8; len];
    stream.read_exact(&mut buf).await.unwrap();
    serde_json::from_slice(&buf).unwrap()
}

#[tokio::test]
async fn end_to_end_tcp_pairing_and_encrypted_udp_input_plus_ping() {
    let tcp_port = free_port();
    let udp_port = free_port();
    let dsu_port = free_port();
    let tmp_dir = std::env::temp_dir().join(format!("brivexa-e2e-{tcp_port}"));

    let cfg = AgentConfig {
        host_name: "Brivexa-TestPC".into(),
        tcp_port,
        udp_port,
        dsu_port,
        watchdog_timeout_ms: 500,
        config_dir: tmp_dir.clone(),
        ..AgentConfig::default()
    };
    // Isolate the test's IPC socket so a test run can never unlink the socket
    // of a live production agent (which made the desktop app lose its link).
    #[cfg(unix)]
    let cfg = {
        let mut cfg = cfg;
        cfg.ipc_socket_path = Some(tmp_dir.join("agent.sock"));
        cfg
    };

    let rt = Arc::new(AgentRuntime::new(cfg));
    let (tx, rx) = watch::channel(false);
    let rt_run = rt.clone();
    let tx_run = tx.clone();
    let server = tokio::spawn(async move {
        let _ = rt_run.run_until_shutdown(tx_run, rx).await;
    });

    tokio::time::sleep(Duration::from_millis(50)).await;

    let otp = rt.pairing.lock().await.issue_pairing_code();
    let phone_id = DeviceIdentity::generate();
    let phone_eph = EphemeralKeypair::generate();
    let phone_eph_pub = phone_eph.public_bytes();

    let mut tcp = TcpStream::connect(("127.0.0.1", tcp_port)).await.unwrap();
    write_msg(
        &mut tcp,
        &ControlMessage::PairHello {
            proto_ver: PROTO_VERSION,
            device_id: "phone-e2e".into(),
            device_name: "Pixel E2E".into(),
            ed25519_pubkey: phone_id.public_key_bytes(),
            x25519_ephemeral: phone_eph_pub,
            has_gyro: true,
            has_accel: true,
            layout_id: Some("switch_pro".into()),
            layout: None,
        },
    )
    .await;

    let challenge = read_msg(&mut tcp).await;
    let ControlMessage::PairChallenge {
        host_x25519_ephemeral,
        ..
    } = challenge
    else {
        panic!("expected PairChallenge");
    };

    let sig = phone_id.sign(otp.as_bytes()).to_vec();
    write_msg(
        &mut tcp,
        &ControlMessage::PairVerify {
            otp_hmac_or_code: otp.clone(),
            signature: sig,
        },
    )
    .await;

    // Wait briefly for pending approval to register, then approve Player 1
    tokio::time::sleep(Duration::from_millis(50)).await;
    let req_id = {
        let pm = rt.pairing.lock().await;
        pm.pending_approvals()[0].request_id.clone()
    };
    rt.pairing.lock().await.approve(&req_id, 1).unwrap();

    let res = read_msg(&mut tcp).await;
    let ControlMessage::PairResult {
        approved,
        session_id,
        udp_port: assigned_udp,
        player_slot,
        ..
    } = res
    else {
        panic!("expected PairResult");
    };
    assert!(approved);
    assert_eq!(player_slot, Some(1));

    let key = phone_eph.derive_session_key(host_x25519_ephemeral, session_id, otp.as_bytes());
    let cipher = SessionCipher::new(session_id, &key);

    let udp = UdpSocket::bind("127.0.0.1:0").await.unwrap();
    udp.connect(("127.0.0.1", assigned_udp)).await.unwrap();

    let input_pkt = cipher
        .seal_datagram(
            PacketType::InputState,
            1,
            &RawInputSnapshot {
                buttons: Buttons::SOUTH | Buttons::RB,
                lx: 0.7,
                ..RawInputSnapshot::neutral()
            }
            .encode()
            .unwrap(),
        )
        .unwrap();
    udp.send(&input_pkt).await.unwrap();

    let ping_pkt = cipher
        .seal_datagram(
            PacketType::Ping,
            2,
            &LatencyProbe {
                t1_client_send_us: 12345,
                t2_server_recv_us: 0,
                t3_server_send_us: 0,
            }
            .encode(),
        )
        .unwrap();
    udp.send(&ping_pkt).await.unwrap();

    let mut pong_buf = [0u8; 256];
    let n = tokio::time::timeout(Duration::from_secs(2), udp.recv(&mut pong_buf))
        .await
        .expect("pong timeout")
        .unwrap();
    let (hdr, pong_pt) = cipher.open_datagram(&pong_buf[..n]).unwrap();
    assert_eq!(hdr.packet_type, PacketType::Pong);
    let probe = LatencyProbe::decode(&pong_pt).unwrap();
    assert_eq!(probe.t1_client_send_us, 12345);
    assert!(probe.t2_server_recv_us > 0);

    let slots = rt.slots.lock().await.statuses();
    assert!(slots[0].connected);
    assert_eq!(slots[0].packets_received, 2);

    // Also verify USB ADB reverse TCP-encapsulated input fallback on the same TCP stream
    let usb_pkt = cipher
        .seal_datagram(
            PacketType::InputState,
            3,
            &RawInputSnapshot {
                buttons: Buttons::NORTH,
                ..RawInputSnapshot::neutral()
            }
            .encode()
            .unwrap(),
        )
        .unwrap();
    tcp.write_all(&(usb_pkt.len() as u32).to_be_bytes())
        .await
        .unwrap();
    tcp.write_all(&usb_pkt).await.unwrap();
    tokio::time::sleep(Duration::from_millis(50)).await;
    let slots2 = rt.slots.lock().await.statuses();
    assert_eq!(slots2[0].packets_received, 3);

    // Motion sample: the desktop gyro viewer reads these live values.
    let motion_pkt = cipher
        .seal_datagram(
            PacketType::InputState,
            4,
            &RawInputSnapshot {
                flags: FLAG_HAS_MOTION | FLAG_ROTATION_LANDSCAPE,
                gyro: [1.0, -2.0, 3.0],
                accel: [0.0, 0.0, 9.81],
                ..RawInputSnapshot::neutral()
            }
            .encode()
            .unwrap(),
        )
        .unwrap();
    udp.send(&motion_pkt).await.unwrap();
    tokio::time::sleep(Duration::from_millis(60)).await;

    let slots_motion = rt.slots.lock().await.statuses();
    let motion_slot = &slots_motion[0];
    assert!(motion_slot.motion_active, "motion flag should be surfaced");
    assert!((motion_slot.live_gyro[0] - 1.0).abs() < 0.01);
    assert!((motion_slot.live_gyro[1] + 2.0).abs() < 0.01);
    assert!((motion_slot.live_gyro[2] - 3.0).abs() < 0.01);
    assert!((motion_slot.live_accel[2] - 9.81).abs() < 0.01);
    assert_eq!(
        motion_slot.motion_rotation, 90,
        "landscape flag should surface"
    );

    // Desktop Settings kill switch: motion is muted for the slot without
    // disturbing buttons/sticks, and the status reports the disabled state.
    rt.slots.lock().await.set_motion_enabled(1, false);
    let muted_pkt = cipher
        .seal_datagram(
            PacketType::InputState,
            5,
            &RawInputSnapshot {
                flags: FLAG_HAS_MOTION,
                gyro: [4.0, 5.0, 6.0],
                accel: [1.0, 2.0, 9.81],
                ..RawInputSnapshot::neutral()
            }
            .encode()
            .unwrap(),
        )
        .unwrap();
    udp.send(&muted_pkt).await.unwrap();
    tokio::time::sleep(Duration::from_millis(60)).await;
    let muted = rt.slots.lock().await.statuses();
    assert!(!muted[0].motion_enabled);
    assert!(!muted[0].motion_active);
    assert_eq!(muted[0].live_gyro, [0.0, 0.0, 0.0]);
    assert_eq!(muted[0].live_accel, [0.0, 0.0, 0.0]);

    // LayoutSync must mirror both preset and user-made custom controllers.
    // This snapshot is intentionally larger than the old 512-byte receive
    // buffer so a regression back to a small UDP buffer is caught.
    let custom_layout_json = r##"{
        "id": "custom_neon_01",
        "name": "My Custom Controller",
        "orientation": "portrait",
        "widgets": [
            {"id":"a","kind":"FACE_BUTTON","label":"A","x":0.82,"y":0.44,"width":0.1,"height":0.1,"binding":"south","shape":"CIRCLE","color":"#22C55E","page":0},
            {"id":"b","kind":"FACE_BUTTON","label":"B","x":0.9,"y":0.52,"width":0.1,"height":0.1,"binding":"east","shape":"CIRCLE","color":"#EF4444","page":0},
            {"id":"x","kind":"FACE_BUTTON","label":"X","x":0.7,"y":0.52,"width":0.1,"height":0.1,"binding":"west","shape":"CIRCLE","color":"#3B82F6","page":0},
            {"id":"y","kind":"FACE_BUTTON","label":"Y","x":0.82,"y":0.6,"width":0.1,"height":0.1,"binding":"north","shape":"CIRCLE","color":"#F59E0B","page":0},
            {"id":"l3","kind":"ANALOG_STICK","label":"L3","x":0.25,"y":0.6,"width":0.19,"height":0.19,"binding":"left_stick","shape":"STICK_CONCAVE","color":"#60A5FA","page":0},
            {"id":"r3","kind":"ANALOG_STICK","label":"R3","x":0.75,"y":0.6,"width":0.19,"height":0.19,"binding":"right_stick","shape":"STICK_CONCAVE","color":"#A78BFA","page":0},
            {"id":"dpad","kind":"DPAD","label":"D-PAD","x":0.25,"y":0.3,"width":0.18,"height":0.18,"binding":"dpad","shape":"DPAD_CROSS","color":"#94A3B8","page":0},
            {"id":"menu","kind":"SYSTEM_PILL","label":"MENU","x":0.5,"y":0.36,"width":0.1,"height":0.05,"binding":"start","shape":"PILL_SLIM","color":"#94A3B8","page":0}
        ]
    }"##;
    let layout_pkt = cipher
        .seal_datagram(PacketType::LayoutSync, 10, custom_layout_json.as_bytes())
        .unwrap();
    assert!(
        layout_pkt.len() > 512,
        "test layout must exceed the legacy 512-byte UDP receive buffer (was {})",
        layout_pkt.len()
    );
    udp.send(&layout_pkt).await.unwrap();
    tokio::time::sleep(Duration::from_millis(60)).await;

    let slots3 = rt.slots.lock().await.statuses();
    let mirrored = slots3[0]
        .layout
        .as_ref()
        .expect("custom layout should be mirrored from LayoutSync");
    assert_eq!(mirrored.id, "custom_neon_01");
    assert_eq!(mirrored.name, "My Custom Controller");
    assert_eq!(mirrored.widgets.len(), 8);
    assert_eq!(mirrored.widgets[0].binding, "south");

    // Desktop Refresh: the IPC request must reach the phone as a sealed packet.
    let resp = handle_ipc_request(&rt, IpcRequest::RequestSlotLayout { player_slot: 1 }, &tx).await;
    assert!(matches!(resp, IpcResponse::Ok));

    let mut req_buf = [0u8; 256];
    let req_len = tokio::time::timeout(Duration::from_secs(2), udp.recv(&mut req_buf))
        .await
        .expect("layout request timeout")
        .unwrap();
    let (req_hdr, _) = cipher.open_datagram(&req_buf[..req_len]).unwrap();
    assert_eq!(req_hdr.packet_type, PacketType::LayoutRequest);

    let _ = tx.send(true);
    let _ = server.await;
    let _ = std::fs::remove_dir_all(&tmp_dir);
}
