//! Modular platform output adapters (`uinput`, Windows XInput/HID boundary,
//! keyboard/mouse, and Cemuhook/DSU motion & touch UDP server).

pub mod dsu;
#[cfg(target_os = "linux")]
pub mod linux_uinput;
pub mod windows_stub;

use brivexa_input::NormalizedOutputState;
use brivexa_protocol::schema::OutputAdapterKind;
use serde::{Deserialize, Serialize};
use thiserror::Error;

#[derive(Debug, Error)]
pub enum OutputError {
    #[error("output adapter unavailable: {0}")]
    Unavailable(String),

    #[error("permission denied opening virtual device: {0}")]
    PermissionDenied(String),

    #[error("device io error: {0}")]
    Io(#[from] std::io::Error),
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
pub struct AdapterHealth {
    pub kind: OutputAdapterKind,
    pub ready: bool,
    pub detail: String,
}

pub trait OutputAdapter: Send {
    fn kind(&self) -> OutputAdapterKind;
    fn apply_state(&mut self, state: &NormalizedOutputState) -> Result<(), OutputError>;
    fn neutralize(&mut self) -> Result<(), OutputError>;
    fn health(&self) -> AdapterHealth;
}

/// Adapter returned when the platform virtual device could not be created.
///
/// It keeps the player pipeline alive (input still decodes, the phone still
/// shows as connected) while reporting `ready = false` with the real failure
/// reason. This prevents a silent fallback to a test adapter that used to make
/// the desktop look healthy even though no gamepad existed for the emulator.
#[derive(Debug)]
pub struct UnavailableAdapter {
    pub kind: OutputAdapterKind,
    pub reason: String,
}

impl UnavailableAdapter {
    pub fn new(kind: OutputAdapterKind, reason: impl Into<String>) -> Self {
        Self {
            kind,
            reason: reason.into(),
        }
    }
}

impl OutputAdapter for UnavailableAdapter {
    fn kind(&self) -> OutputAdapterKind {
        self.kind
    }

    fn apply_state(&mut self, _state: &NormalizedOutputState) -> Result<(), OutputError> {
        Ok(())
    }

    fn neutralize(&mut self) -> Result<(), OutputError> {
        Ok(())
    }

    fn health(&self) -> AdapterHealth {
        AdapterHealth {
            kind: self.kind,
            ready: false,
            detail: self.reason.clone(),
        }
    }
}

/// Deterministic in-memory adapter used for automated tests and live diagnostics loopback.
#[derive(Debug)]
pub struct NullOrTestAdapter {
    pub kind: OutputAdapterKind,
    pub last_state: NormalizedOutputState,
    pub neutralize_calls: u64,
    pub apply_calls: u64,
}

impl NullOrTestAdapter {
    pub fn new(kind: OutputAdapterKind) -> Self {
        Self {
            kind,
            last_state: NormalizedOutputState::neutral(),
            neutralize_calls: 0,
            apply_calls: 0,
        }
    }
}

impl OutputAdapter for NullOrTestAdapter {
    fn kind(&self) -> OutputAdapterKind {
        self.kind
    }

    fn apply_state(&mut self, state: &NormalizedOutputState) -> Result<(), OutputError> {
        self.last_state = *state;
        self.apply_calls += 1;
        Ok(())
    }

    fn neutralize(&mut self) -> Result<(), OutputError> {
        self.last_state = NormalizedOutputState::neutral();
        self.neutralize_calls += 1;
        Ok(())
    }

    fn health(&self) -> AdapterHealth {
        AdapterHealth {
            kind: self.kind,
            ready: true,
            detail: "test/loopback adapter active".into(),
        }
    }
}

/// Factory creating the best available output adapter for a player slot (1..=4).
pub fn create_adapter_for_slot(
    slot_index: u8,
    requested: OutputAdapterKind,
) -> Result<Box<dyn OutputAdapter>, OutputError> {
    match requested {
        #[cfg(target_os = "linux")]
        OutputAdapterKind::LinuxUinput => {
            let dev = linux_uinput::LinuxUinputGamepad::create(slot_index)?;
            Ok(Box::new(dev))
        }
        #[cfg(target_os = "linux")]
        OutputAdapterKind::KeyboardMouse => {
            let dev = linux_uinput::LinuxUinputMouseKeyboard::create(slot_index)?;
            Ok(Box::new(dev))
        }
        OutputAdapterKind::DsuNative => Ok(Box::new(NullOrTestAdapter::new(
            OutputAdapterKind::DsuNative,
        ))),
        OutputAdapterKind::WindowsXinput | OutputAdapterKind::WindowsHid => {
            windows_stub::create_windows_adapter(slot_index, requested)
        }
        #[allow(unreachable_patterns)]
        other => Err(OutputError::Unavailable(format!(
            "adapter {other:?} is not supported on this host OS"
        ))),
    }
}
