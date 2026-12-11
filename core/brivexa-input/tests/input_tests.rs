use brivexa_input::{process_stick, InputProcessor, MotionCalibrator};
use brivexa_protocol::schema::{GameProfile, MotionMode, OutputAdapterKind, StickTuning};
use brivexa_protocol::wire::{Buttons, RawInputSnapshot, FLAG_HAS_MOTION};

#[test]
fn stick_deadzone_and_square_projection() {
    let tuning = StickTuning {
        inner_deadzone: 0.10,
        outer_deadzone: 0.98,
        anti_deadzone: 0.0,
        response_exponent: 1.0,
        square_projection: true,
        invert_x: false,
        invert_y: false,
    };

    // Inside deadzone -> exact 0
    assert_eq!(process_stick(0.05, -0.05, &tuning), (0.0, 0.0));

    // 45-degree unit circle extreme (0.707, 0.707) projects to ~(1.0, 1.0)
    let (sx, sy) = process_stick(0.7071, 0.7071, &tuning);
    assert!(sx > 0.95 && sy > 0.95, "got ({sx}, {sy})");
}

#[test]
fn motion_calibrator_removes_constant_bias_and_gates_on_hold() {
    let mut cal = MotionCalibrator::default();
    cal.start();
    assert!(cal.is_collecting());
    assert!(!cal.push_sample([0.05, -0.02, 0.01], 2));
    assert!(cal.push_sample([0.05, -0.02, 0.01], 2));
    assert!(!cal.is_collecting());
    assert!((cal.bias[0] - 0.05).abs() < 1e-6);

    let mut proc = InputProcessor::new();
    proc.calibrator = cal;

    let mut profile = GameProfile::default_gamepad(OutputAdapterKind::LinuxUinput);
    profile.motion.mode = MotionMode::GyroToMouse;
    profile.motion.require_activation_hold = true;

    let mut raw = RawInputSnapshot {
        flags: FLAG_HAS_MOTION,
        gyro: [0.05, -0.02, -0.5 + 0.01],
        ..RawInputSnapshot::neutral()
    };

    // Without MOTION_HOLD held, gyro_to_mouse outputs 0 delta
    let out_no_hold = proc.process(&raw, &profile);
    assert_eq!(out_no_hold.mouse_dx, 0.0);

    // With MOTION_HOLD held, yaw moves mouse_dx while pitch bias was subtracted cleanly
    raw.buttons = Buttons::MOTION_HOLD;
    let out_hold = proc.process(&raw, &profile);
    assert!(out_hold.mouse_dx.abs() > 0.1);
    assert!(out_hold.mouse_dy.abs() < 1e-4);
}

#[test]
fn flick_stick_and_tilt_steering_modes() {
    let mut proc = InputProcessor::new();
    let mut profile = GameProfile::default_gamepad(OutputAdapterKind::LinuxUinput);
    profile.motion.mode = MotionMode::FlickStick;
    profile.motion.require_activation_hold = false;

    let raw = RawInputSnapshot {
        flags: FLAG_HAS_MOTION,
        rx: 0.9,
        ry: 0.0,
        gyro: [0.0, 0.0, 0.0],
        ..RawInputSnapshot::neutral()
    };
    let out = proc.process(&raw, &profile);
    assert!(out.mouse_dx > 10.0, "expected flick snap, got {}", out.mouse_dx);

    profile.motion.mode = MotionMode::TiltSteering;
    let tilt_raw = RawInputSnapshot {
        flags: FLAG_HAS_MOTION,
        accel: [5.0, 0.0, 8.0],
        ..RawInputSnapshot::neutral()
    };
    let out_tilt = proc.process(&tilt_raw, &profile);
    assert!(out_tilt.lx > 0.2, "expected positive tilt steering, got {}", out_tilt.lx);
}
