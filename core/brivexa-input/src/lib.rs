//! Input normalization, stick geometry projection, deadzones, response curves,
//! and gyro/accelerometer motion processing.

use brivexa_protocol::schema::{GameProfile, MotionConfig, MotionMode, StickTuning};
use brivexa_protocol::wire::{Buttons, RawInputSnapshot};

#[derive(Debug, Clone, Copy, PartialEq, Default)]
pub struct NormalizedOutputState {
    pub buttons: Buttons,
    pub lx: f32,
    pub ly: f32,
    pub rx: f32,
    pub ry: f32,
    pub lt: f32,
    pub rt: f32,
    pub touch_active: bool,
    pub touch_x: f32,
    pub touch_y: f32,
    pub gyro: [f32; 3],
    pub accel: [f32; 3],
    pub mouse_dx: f32,
    pub mouse_dy: f32,
}

impl NormalizedOutputState {
    pub fn neutral() -> Self {
        Self::default()
    }
}

/// Estimates resting gyro bias over a calibration window (e.g. 3 seconds on flat surface).
#[derive(Debug, Clone, Default)]
pub struct MotionCalibrator {
    collecting: bool,
    samples: u32,
    accum_gyro: [f64; 3],
    pub bias: [f32; 3],
}

impl MotionCalibrator {
    pub fn start(&mut self) {
        self.collecting = true;
        self.samples = 0;
        self.accum_gyro = [0.0; 3];
    }

    pub fn push_sample(&mut self, gyro: [f32; 3], target_samples: u32) -> bool {
        if !self.collecting {
            return false;
        }
        for i in 0..3 {
            self.accum_gyro[i] += gyro[i] as f64;
        }
        self.samples += 1;
        if self.samples >= target_samples.max(1) {
            for i in 0..3 {
                self.bias[i] = (self.accum_gyro[i] / self.samples as f64) as f32;
            }
            self.collecting = false;
            return true;
        }
        false
    }

    pub fn is_collecting(&self) -> bool {
        self.collecting
    }
}

#[derive(Debug, Clone, Default)]
pub struct InputProcessor {
    smoothed_gyro: [f32; 3],
    flick_engaged: bool,
    prev_flick_angle: f32,
    pub calibrator: MotionCalibrator,
}

impl InputProcessor {
    pub fn new() -> Self {
        Self::default()
    }

    pub fn reset(&mut self) {
        self.smoothed_gyro = [0.0; 3];
        self.flick_engaged = false;
        self.prev_flick_angle = 0.0;
    }

    pub fn process(&mut self, raw: &RawInputSnapshot, profile: &GameProfile) -> NormalizedOutputState {
        let (lx, ly) = process_stick(raw.lx, raw.ly, &profile.left_stick);
        let (mut rx, mut ry) = process_stick(raw.rx, raw.ry, &profile.right_stick);

        let lt = if raw.buttons.contains(Buttons::LT_DIGITAL) {
            raw.lt.max(1.0)
        } else {
            raw.lt.clamp(0.0, 1.0)
        };
        let rt = if raw.buttons.contains(Buttons::RT_DIGITAL) {
            raw.rt.max(1.0)
        } else {
            raw.rt.clamp(0.0, 1.0)
        };

        let corrected_gyro = [
            raw.gyro[0] - self.calibrator.bias[0],
            raw.gyro[1] - self.calibrator.bias[1],
            raw.gyro[2] - self.calibrator.bias[2],
        ];
        let (mouse_dx, mouse_dy, gyro_rx, gyro_ry, tilt_lx) =
            self.process_motion(raw, corrected_gyro, &profile.motion);

        rx = (rx + gyro_rx).clamp(-1.0, 1.0);
        ry = (ry + gyro_ry).clamp(-1.0, 1.0);
        let final_lx = (lx + tilt_lx).clamp(-1.0, 1.0);

        NormalizedOutputState {
            buttons: raw.buttons,
            lx: final_lx,
            ly,
            rx,
            ry,
            lt,
            rt,
            touch_active: raw.has_touch(),
            touch_x: raw.touch_x.clamp(0.0, 1.0),
            touch_y: raw.touch_y.clamp(0.0, 1.0),
            gyro: corrected_gyro,
            accel: raw.accel,
            mouse_dx,
            mouse_dy,
        }
    }

    fn process_motion(
        &mut self,
        raw: &RawInputSnapshot,
        gyro: [f32; 3],
        cfg: &MotionConfig,
    ) -> (f32, f32, f32, f32, f32) {
        if cfg.mode == MotionMode::Off || !raw.has_motion() {
            self.smoothed_gyro = [0.0; 3];
            return (0.0, 0.0, 0.0, 0.0, 0.0);
        }
        if cfg.require_activation_hold && !raw.buttons.contains(Buttons::MOTION_HOLD) {
            self.smoothed_gyro = [0.0; 3];
            return (0.0, 0.0, 0.0, 0.0, 0.0);
        }

        let alpha = 1.0 - cfg.smoothing.clamp(0.0, 0.95);
        for i in 0..3 {
            let v = if gyro[i].abs() < cfg.deadzone_rad_s {
                0.0
            } else {
                gyro[i]
            };
            self.smoothed_gyro[i] = self.smoothed_gyro[i] * (1.0 - alpha) + v * alpha;
        }

        // Standard handheld yaw (-z / -y depending on orientation) and pitch (x)
        let mut yaw = -self.smoothed_gyro[2];
        let mut pitch = self.smoothed_gyro[0];
        if cfg.invert_x {
            yaw = -yaw;
        }
        if cfg.invert_y {
            pitch = -pitch;
        }

        let exp = cfg.response_exponent.clamp(0.5, 2.5);
        let shaped_yaw = yaw.signum() * yaw.abs().powf(exp);
        let shaped_pitch = pitch.signum() * pitch.abs().powf(exp);

        match cfg.mode {
            MotionMode::GyroToMouse => {
                let scale = cfg.sensitivity * 12.0;
                (shaped_yaw * scale, -shaped_pitch * scale, 0.0, 0.0, 0.0)
            }
            MotionMode::GyroToRightStick => {
                let scale = (cfg.sensitivity * 0.45).clamp(0.05, 5.0);
                (
                    0.0,
                    0.0,
                    (shaped_yaw * scale).clamp(-1.0, 1.0),
                    (shaped_pitch * scale).clamp(-1.0, 1.0),
                    0.0,
                )
            }
            MotionMode::TiltSteering => {
                // Uses lateral gravity component raw.accel[0] normalized by ~9.81 m/s^2
                let mut steer = (raw.accel[0] / 7.5).clamp(-1.0, 1.0) * (cfg.sensitivity / 1.5);
                if cfg.invert_x {
                    steer = -steer;
                }
                (0.0, 0.0, 0.0, 0.0, steer.clamp(-1.0, 1.0))
            }
            MotionMode::FlickStick => {
                // Flick-Stick: right stick angle >0.65 mag initiates/sweeps yaw; gyro handles vertical & fine aim
                let r_mag = (raw.rx * raw.rx + raw.ry * raw.ry).sqrt();
                let mut flick_dx = 0.0f32;
                if r_mag >= 0.65 {
                    let angle = raw.rx.atan2(-raw.ry);
                    if !self.flick_engaged {
                        self.flick_engaged = true;
                        self.prev_flick_angle = angle;
                        flick_dx = angle * (cfg.sensitivity * 45.0);
                    } else {
                        let mut delta = angle - self.prev_flick_angle;
                        while delta > std::f32::consts::PI {
                            delta -= std::f32::consts::TAU;
                        }
                        while delta < -std::f32::consts::PI {
                            delta += std::f32::consts::TAU;
                        }
                        self.prev_flick_angle = angle;
                        flick_dx = delta * (cfg.sensitivity * 45.0);
                    }
                } else {
                    self.flick_engaged = false;
                }
                let scale = cfg.sensitivity * 12.0;
                (flick_dx + shaped_yaw * scale, -shaped_pitch * scale, 0.0, 0.0, 0.0)
            }
            MotionMode::DsuPassthrough | MotionMode::Off => (0.0, 0.0, 0.0, 0.0, 0.0),
        }
    }
}

pub fn process_stick(raw_x: f32, raw_y: f32, tuning: &StickTuning) -> (f32, f32) {
    let mut x = raw_x.clamp(-1.0, 1.0);
    let mut y = raw_y.clamp(-1.0, 1.0);
    if tuning.invert_x {
        x = -x;
    }
    if tuning.invert_y {
        y = -y;
    }

    let mag = (x * x + y * y).sqrt();
    if mag <= tuning.inner_deadzone || mag < 1e-6 {
        return (0.0, 0.0);
    }

    let span = (tuning.outer_deadzone - tuning.inner_deadzone).max(0.05);
    let norm = ((mag - tuning.inner_deadzone) / span).clamp(0.0, 1.0);
    let curved = norm.powf(tuning.response_exponent.clamp(0.5, 3.0));
    let out_mag = if curved > 0.0 {
        (tuning.anti_deadzone + curved * (1.0 - tuning.anti_deadzone)).clamp(0.0, 1.0)
    } else {
        0.0
    };

    let ux = x / mag;
    let uy = y / mag;
    let mut ox = ux * out_mag;
    let mut oy = uy * out_mag;

    if tuning.square_projection {
        let max_comp = ox.abs().max(oy.abs());
        if max_comp > 1e-6 {
            let scale = out_mag / max_comp;
            ox = (ox * scale).clamp(-1.0, 1.0);
            oy = (oy * scale).clamp(-1.0, 1.0);
        }
    }

    (ox.clamp(-1.0, 1.0), oy.clamp(-1.0, 1.0))
}
