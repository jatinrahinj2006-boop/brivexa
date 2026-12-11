use crate::{ProtocolError, SCHEMA_VERSION};
use serde::{Deserialize, Serialize};

pub const MAX_LAYOUT_WIDGETS: usize = 64;
pub const MAX_JSON_IMPORT_BYTES: usize = 512 * 1024; // 512 KiB safety cap

#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "snake_case")]
pub enum OrientationMode {
    Landscape,
    Portrait,
    Adaptive,
}

#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "snake_case")]
pub enum WidgetKind {
    Button,
    AnalogStick,
    Dpad,
    Trigger,
    Slider,
    Touchpad,
    MotionToggle,
    ShiftButton,
    RadialMenu,
    MacroButton,
    Label,
}

#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "snake_case")]
pub enum WidgetShape {
    Circle,
    RoundedRect,
    Pill,
    Diamond,
}

#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "snake_case")]
pub enum WidgetBehavior {
    Hold,
    Toggle,
    Tap,
    Repeat,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
pub struct WidgetSpec {
    pub id: String,
    pub kind: WidgetKind,
    #[serde(default)]
    pub label: Option<String>,
    pub x: f32,
    pub y: f32,
    pub width: f32,
    pub height: f32,
    #[serde(default)]
    pub rotation_deg: f32,
    #[serde(default = "default_shape")]
    pub shape: WidgetShape,
    #[serde(default)]
    pub color_hex: Option<String>,
    #[serde(default = "default_opacity")]
    pub opacity: f32,
    #[serde(default = "default_behavior")]
    pub behavior: WidgetBehavior,
    #[serde(default)]
    pub layer: u8,
    #[serde(default = "default_true")]
    pub visible_when_shifted: bool,
    pub binding: String,
    #[serde(default)]
    pub shifted_binding: Option<String>,
    #[serde(default = "default_deadzone")]
    pub deadzone: f32,
    #[serde(default = "default_one")]
    pub sensitivity: f32,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
pub struct ControllerLayout {
    pub schema_version: u32,
    pub id: String,
    pub name: String,
    #[serde(default)]
    pub author: Option<String>,
    pub orientation: OrientationMode,
    #[serde(default = "default_true")]
    pub haptic_click_enabled: bool,
    #[serde(default = "default_haptic_intensity")]
    pub haptic_intensity: f32,
    pub landscape_widgets: Vec<WidgetSpec>,
    #[serde(default)]
    pub portrait_widgets: Vec<WidgetSpec>,
}

impl ControllerLayout {
    pub fn parse_and_validate(json_bytes: &[u8]) -> Result<Self, ProtocolError> {
        if json_bytes.len() > MAX_JSON_IMPORT_BYTES {
            return Err(ProtocolError::SchemaValidation(format!(
                "layout exceeds max size of {MAX_JSON_IMPORT_BYTES} bytes"
            )));
        }
        let layout: Self = serde_json::from_slice(json_bytes)?;
        layout.validate()?;
        Ok(layout)
    }

    pub fn validate(&self) -> Result<(), ProtocolError> {
        if self.schema_version != SCHEMA_VERSION {
            return Err(ProtocolError::SchemaValidation(format!(
                "unsupported layout schema_version: {}",
                self.schema_version
            )));
        }
        validate_id(&self.id, "layout.id")?;
        if self.name.is_empty() || self.name.len() > 80 {
            return Err(ProtocolError::SchemaValidation(
                "layout.name must be 1..=80 chars".into(),
            ));
        }
        if !self.haptic_intensity.is_finite() || !(0.0..=1.0).contains(&self.haptic_intensity) {
            return Err(ProtocolError::SchemaValidation(
                "haptic_intensity must be in [0.0, 1.0]".into(),
            ));
        }
        if self.landscape_widgets.len() > MAX_LAYOUT_WIDGETS
            || self.portrait_widgets.len() > MAX_LAYOUT_WIDGETS
        {
            return Err(ProtocolError::SchemaValidation(format!(
                "widget count exceeds {MAX_LAYOUT_WIDGETS}"
            )));
        }
        for w in self
            .landscape_widgets
            .iter()
            .chain(self.portrait_widgets.iter())
        {
            w.validate()?;
        }
        Ok(())
    }
}

impl WidgetSpec {
    pub fn validate(&self) -> Result<(), ProtocolError> {
        if self.id.is_empty() || self.id.len() > 48 {
            return Err(ProtocolError::SchemaValidation("invalid widget.id".into()));
        }
        if self.binding.is_empty() || self.binding.len() > 64 {
            return Err(ProtocolError::SchemaValidation(
                "invalid widget.binding".into(),
            ));
        }
        for (name, val, min, max) in [
            ("x", self.x, 0.0, 1.0),
            ("y", self.y, 0.0, 1.0),
            ("width", self.width, 0.02, 1.0),
            ("height", self.height, 0.02, 1.0),
            ("rotation_deg", self.rotation_deg, -180.0, 180.0),
            ("opacity", self.opacity, 0.1, 1.0),
            ("deadzone", self.deadzone, 0.0, 0.5),
            ("sensitivity", self.sensitivity, 0.1, 5.0),
        ] {
            if !val.is_finite() || val < min || val > max {
                return Err(ProtocolError::SchemaValidation(format!(
                    "widget {} field {name}={val} out of [{min}, {max}]",
                    self.id
                )));
            }
        }
        if self.layer > 3 {
            return Err(ProtocolError::SchemaValidation(
                "widget.layer must be <= 3".into(),
            ));
        }
        Ok(())
    }
}

#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "snake_case")]
pub enum OutputAdapterKind {
    LinuxUinput,
    WindowsXinput,
    WindowsHid,
    KeyboardMouse,
    DsuNative,
}

#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq, Default)]
#[serde(rename_all = "snake_case")]
pub enum MotionMode {
    #[default]
    Off,
    GyroToMouse,
    GyroToRightStick,
    TiltSteering,
    FlickStick,
    DsuPassthrough,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
pub struct StickTuning {
    #[serde(default = "default_deadzone")]
    pub inner_deadzone: f32,
    #[serde(default = "default_outer_deadzone")]
    pub outer_deadzone: f32,
    #[serde(default)]
    pub anti_deadzone: f32,
    #[serde(default = "default_one")]
    pub response_exponent: f32,
    #[serde(default = "default_true")]
    pub square_projection: bool,
    #[serde(default)]
    pub invert_x: bool,
    #[serde(default)]
    pub invert_y: bool,
}

impl Default for StickTuning {
    fn default() -> Self {
        Self {
            inner_deadzone: 0.08,
            outer_deadzone: 0.98,
            anti_deadzone: 0.0,
            response_exponent: 1.0,
            square_projection: true,
            invert_x: false,
            invert_y: false,
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
pub struct MotionConfig {
    #[serde(default)]
    pub mode: MotionMode,
    #[serde(default = "default_motion_sens")]
    pub sensitivity: f32,
    #[serde(default = "default_motion_smooth")]
    pub smoothing: f32,
    #[serde(default = "default_motion_deadzone")]
    pub deadzone_rad_s: f32,
    #[serde(default)]
    pub invert_x: bool,
    #[serde(default)]
    pub invert_y: bool,
    #[serde(default = "default_true")]
    pub require_activation_hold: bool,
    #[serde(default = "default_one")]
    pub response_exponent: f32,
}

impl Default for MotionConfig {
    fn default() -> Self {
        Self {
            mode: MotionMode::Off,
            sensitivity: 1.5,
            smoothing: 0.2,
            deadzone_rad_s: 0.02,
            invert_x: false,
            invert_y: false,
            require_activation_hold: true,
            response_exponent: 1.0,
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
pub struct GameProfile {
    pub schema_version: u32,
    pub id: String,
    pub name: String,
    #[serde(default)]
    pub layout_id: Option<String>,
    pub output_adapter: OutputAdapterKind,
    #[serde(default)]
    pub dsu_motion_enabled: bool,
    #[serde(default)]
    pub left_stick: StickTuning,
    #[serde(default)]
    pub right_stick: StickTuning,
    #[serde(default)]
    pub motion: MotionConfig,
}

impl GameProfile {
    pub fn default_gamepad(output_adapter: OutputAdapterKind) -> Self {
        Self {
            schema_version: SCHEMA_VERSION,
            id: "default_gamepad".into(),
            name: "Standard Gamepad".into(),
            layout_id: Some("standard_gamepad_v1".into()),
            output_adapter,
            dsu_motion_enabled: true,
            left_stick: StickTuning::default(),
            right_stick: StickTuning::default(),
            motion: MotionConfig::default(),
        }
    }

    pub fn parse_and_validate(json_bytes: &[u8]) -> Result<Self, ProtocolError> {
        if json_bytes.len() > MAX_JSON_IMPORT_BYTES {
            return Err(ProtocolError::SchemaValidation(
                "profile exceeds maximum allowed size".into(),
            ));
        }
        let profile: Self = serde_json::from_slice(json_bytes)?;
        profile.validate()?;
        Ok(profile)
    }

    pub fn validate(&self) -> Result<(), ProtocolError> {
        if self.schema_version != SCHEMA_VERSION {
            return Err(ProtocolError::SchemaValidation(format!(
                "unsupported profile schema_version: {}",
                self.schema_version
            )));
        }
        validate_id(&self.id, "profile.id")?;
        if self.name.is_empty() || self.name.len() > 80 {
            return Err(ProtocolError::SchemaValidation(
                "profile.name must be 1..=80 chars".into(),
            ));
        }
        for stick in [&self.left_stick, &self.right_stick] {
            if !(0.0..=0.45).contains(&stick.inner_deadzone)
                || !(0.5..=1.0).contains(&stick.outer_deadzone)
                || !(0.0..=0.35).contains(&stick.anti_deadzone)
                || !(0.5..=3.0).contains(&stick.response_exponent)
            {
                return Err(ProtocolError::SchemaValidation(
                    "stick tuning parameter out of safe range".into(),
                ));
            }
        }
        if !(0.1..=10.0).contains(&self.motion.sensitivity)
            || !(0.0..=0.95).contains(&self.motion.smoothing)
            || !(0.0..=1.0).contains(&self.motion.deadzone_rad_s)
        {
            return Err(ProtocolError::SchemaValidation(
                "motion parameter out of safe range".into(),
            ));
        }
        Ok(())
    }
}

fn validate_id(id: &str, field: &str) -> Result<(), ProtocolError> {
    if id.is_empty()
        || id.len() > 64
        || !id
            .chars()
            .all(|c| c.is_ascii_alphanumeric() || c == '_' || c == '-')
    {
        return Err(ProtocolError::SchemaValidation(format!(
            "{field} must be 1..=64 ASCII [a-zA-Z0-9_-]"
        )));
    }
    Ok(())
}

fn default_shape() -> WidgetShape {
    WidgetShape::Circle
}
fn default_opacity() -> f32 {
    0.85
}
fn default_behavior() -> WidgetBehavior {
    WidgetBehavior::Hold
}
fn default_true() -> bool {
    true
}
fn default_deadzone() -> f32 {
    0.08
}
fn default_outer_deadzone() -> f32 {
    0.98
}
fn default_one() -> f32 {
    1.0
}
fn default_haptic_intensity() -> f32 {
    0.6
}
fn default_motion_sens() -> f32 {
    1.5
}
fn default_motion_smooth() -> f32 {
    0.2
}
fn default_motion_deadzone() -> f32 {
    0.02
}
