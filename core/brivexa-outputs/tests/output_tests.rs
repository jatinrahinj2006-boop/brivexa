use brivexa_input::NormalizedOutputState;
use brivexa_outputs::dsu::{build_data_packet, build_info_packet, build_version_packet, DsuSlotSnapshot};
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
    assert_eq!(info[21], 2);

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
