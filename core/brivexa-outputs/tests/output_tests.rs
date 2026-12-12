use brivexa_input::NormalizedOutputState;
use brivexa_outputs::dsu::{
    build_data_packet, build_info_packet, build_version_packet, DsuSlotSnapshot,
};
use brivexa_outputs::{create_adapter_for_slot, NullOrTestAdapter, OutputAdapter};
use brivexa_protocol::schema::OutputAdapterKind;
use brivexa_protocol::wire::Buttons;

#[test]
fn dsu_packets_have_valid_magic_and_crc32() {
    let ver = build_version_packet();
    assert_eq!(&ver[0..4], b"DSUS");
    assert_eq!(ver.len(), 24);

    let info = build_info_packet(0, true);
    assert_eq!(&info[0..4], b"DSUS");
    assert_eq!(info.len(), 100);
    assert_eq!(info[21], 2);
    assert_eq!(info[23], 2);
    assert_eq!(info[31], 1);

    let snap = DsuSlotSnapshot {
        connected: true,
        battery_pct: 90,
        packet_counter: 42,
        state: NormalizedOutputState {
            buttons: Buttons::SOUTH | Buttons::DPAD_UP,
            lx: 0.5,
            ly: -0.5,
            gyro: [0.1, -0.2, 0.3],
            accel: [0.0, 9.80665, 0.0],
            touch_active: true,
            touch_x: 0.5,
            touch_y: 0.25,
            ..NormalizedOutputState::neutral()
        },
    };
    let mut pkt = build_data_packet(0, &snap);
    assert_eq!(pkt.len(), 100);
    let embedded_crc = u32::from_le_bytes(pkt[8..12].try_into().unwrap());
    pkt[8..12].copy_from_slice(&[0u8; 4]);
    assert_eq!(crc32fast::hash(&pkt), embedded_crc);

    let _ = snap.connected;
    let info_off = build_info_packet(1, false);
    assert_eq!(info_off[21], 0);
}

#[test]
fn test_adapter_neutralizes_cleanly() {
    let mut adapter = NullOrTestAdapter::new(OutputAdapterKind::LinuxUinput);
    adapter
        .apply_state(&NormalizedOutputState {
            buttons: Buttons::SOUTH | Buttons::NORTH,
            lx: 0.9,
            ..NormalizedOutputState::neutral()
        })
        .unwrap();
    assert!(adapter.last_state.buttons.contains(Buttons::SOUTH));
    adapter.neutralize().unwrap();
    assert_eq!(adapter.last_state, NormalizedOutputState::neutral());
    assert_eq!(adapter.neutralize_calls, 1);
}

#[cfg(target_os = "linux")]
#[test]
fn linux_uinput_creates_and_neutralizes_when_accessible() {
    match create_adapter_for_slot(1, OutputAdapterKind::LinuxUinput) {
        Ok(mut dev) => {
            dev.apply_state(&NormalizedOutputState {
                buttons: Buttons::SOUTH,
                lx: 0.5,
                lt: 0.5,
                ..NormalizedOutputState::neutral()
            })
            .expect("emit active state");
            dev.neutralize().expect("neutralize state");
            assert!(dev.health().ready);
        }
        Err(brivexa_outputs::OutputError::PermissionDenied(_)) => {
            // Acceptable in restricted CI sandboxes without /dev/uinput ACL.
        }
        Err(e) => panic!("unexpected uinput error: {e}"),
    }
}

#[tokio::test]
async fn dsu_udp_loopback_registers_and_streams_controller() {
    use brivexa_input::NormalizedOutputState;
    use brivexa_outputs::dsu::{run_dsu_server, DsuSharedState};
    use std::net::{IpAddr, Ipv4Addr, SocketAddr};
    use tokio::net::UdpSocket;

    let probe = UdpSocket::bind("127.0.0.1:0").await.unwrap();
    let port = probe.local_addr().unwrap().port();
    drop(probe);

    let shared = DsuSharedState::default();
    shared.update_slot(0, true, NormalizedOutputState::neutral());
    let server = tokio::spawn(async move {
        let _ = run_dsu_server(&format!("127.0.0.1:{port}"), shared).await;
    });

    let client = UdpSocket::bind("127.0.0.1:0").await.unwrap();
    let server_addr = SocketAddr::new(IpAddr::V4(Ipv4Addr::LOCALHOST), port);

    tokio::time::sleep(std::time::Duration::from_millis(100)).await;

    let mut request = vec![0u8; 20];
    request[0..4].copy_from_slice(b"DSUC");
    request[16..20].copy_from_slice(&0x100000u32.to_le_bytes());
    client.send_to(&request, server_addr).await.unwrap();
    let mut response = [0u8; 256];
    let (len, _) = tokio::time::timeout(
        std::time::Duration::from_secs(1),
        client.recv_from(&mut response),
    )
    .await
    .unwrap()
    .unwrap();
    assert_eq!(&response[0..4], b"DSUS");
    assert_eq!(&response[16..20], &0x100000u32.to_le_bytes());
    assert_eq!(len, 24);

    let mut info_request = vec![0u8; 28];
    info_request[0..4].copy_from_slice(b"DSUC");
    info_request[16..20].copy_from_slice(&0x100001u32.to_le_bytes());
    info_request[20] = 0;
    client.send_to(&info_request, server_addr).await.unwrap();
    let mut saw_connected_slot = false;
    for _ in 0..4 {
        let (len, _) = tokio::time::timeout(
            std::time::Duration::from_secs(1),
            client.recv_from(&mut response),
        )
        .await
        .unwrap()
        .unwrap();
        assert_eq!(len, 100);
        assert_eq!(&response[16..20], &0x100001u32.to_le_bytes());
        if response[20] == 0 {
            saw_connected_slot = response[21] == 2;
        }
    }
    assert!(saw_connected_slot);

    let mut data_request = vec![0u8; 28];
    data_request[0..4].copy_from_slice(b"DSUC");
    data_request[16..20].copy_from_slice(&0x100002u32.to_le_bytes());
    data_request[20] = 0;
    data_request[21] = 0;
    client.send_to(&data_request, server_addr).await.unwrap();
    let mut saw_data = false;
    for _ in 0..4 {
        let (len, _) = tokio::time::timeout(
            std::time::Duration::from_secs(1),
            client.recv_from(&mut response),
        )
        .await
        .unwrap()
        .unwrap();
        if &response[16..20] == &0x100002u32.to_le_bytes() {
            assert_eq!(len, 100);
            assert_eq!(response[20], 0);
            assert_eq!(response[21], 2);
            saw_data = true;
            break;
        }
    }
    assert!(saw_data);

    server.abort();
}

#[tokio::test]
async fn dsu_streams_registered_clients_without_repeated_requests() {
    use brivexa_input::NormalizedOutputState;
    use brivexa_outputs::dsu::{run_dsu_server, DsuSharedState};
    use std::net::{IpAddr, Ipv4Addr, SocketAddr};
    use tokio::net::UdpSocket;

    let probe = UdpSocket::bind("127.0.0.1:0").await.unwrap();
    let port = probe.local_addr().unwrap().port();
    drop(probe);

    let shared = DsuSharedState::default();
    shared.update_slot(0, true, NormalizedOutputState::neutral());
    let server = tokio::spawn(async move {
        let _ = run_dsu_server(&format!("127.0.0.1:{port}"), shared).await;
    });

    let client = UdpSocket::bind("127.0.0.1:0").await.unwrap();
    let server_addr = SocketAddr::new(IpAddr::V4(Ipv4Addr::LOCALHOST), port);
    tokio::time::sleep(std::time::Duration::from_millis(100)).await;

    // One registration request; after this the server must keep pushing.
    let mut request = vec![0u8; 28];
    request[0..4].copy_from_slice(b"DSUC");
    request[16..20].copy_from_slice(&0x100002u32.to_le_bytes());
    request[20] = 0; // all slots
    request[21] = 0;
    client.send_to(&request, server_addr).await.unwrap();

    let mut pushed = 0usize;
    let deadline = tokio::time::Instant::now() + std::time::Duration::from_millis(600);
    let mut response = [0u8; 256];
    while tokio::time::Instant::now() < deadline {
        let Ok(Ok((len, _))) = tokio::time::timeout(
            std::time::Duration::from_millis(250),
            client.recv_from(&mut response),
        )
        .await
        else {
            break;
        };
        if len >= 20 && &response[16..20] == &0x100002u32.to_le_bytes() {
            pushed += 1;
        }
    }
    assert!(
        pushed >= 20,
        "expected a continuous data stream, received {pushed} packets"
    );

    server.abort();
}
