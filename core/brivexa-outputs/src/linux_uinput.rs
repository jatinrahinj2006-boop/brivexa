use crate::{AdapterHealth, OutputAdapter, OutputError};
use brivexa_input::NormalizedOutputState;
use brivexa_protocol::schema::OutputAdapterKind;
use brivexa_protocol::wire::Buttons;
use evdev::uinput::{VirtualDevice, VirtualDeviceBuilder};
use evdev::{
    AbsInfo, AttributeSet, BusType, InputEvent, InputId, Key, RelativeAxisType, UinputAbsSetup,
};

pub struct LinuxUinputGamepad {
    slot_index: u8,
    device: VirtualDevice,
    last_buttons: Buttons,
}

impl LinuxUinputGamepad {
    pub fn create(slot_index: u8) -> Result<Self, OutputError> {
        if !(1..=4).contains(&slot_index) {
            return Err(OutputError::Unavailable(format!(
                "invalid player slot {slot_index}"
            )));
        }

        let mut keys = AttributeSet::<Key>::new();
        for key in [
            Key::BTN_SOUTH,
            Key::BTN_EAST,
            Key::BTN_WEST,
            Key::BTN_NORTH,
            Key::BTN_TL,
            Key::BTN_TR,
            Key::BTN_THUMBL,
            Key::BTN_THUMBR,
            Key::BTN_START,
            Key::BTN_SELECT,
            Key::BTN_MODE,
        ] {
            keys.insert(key);
        }

        let stick_info = AbsInfo::new(0, -32767, 32767, 16, 128, 0);
        let trigger_info = AbsInfo::new(0, 0, 255, 0, 0, 0);
        let dpad_info = AbsInfo::new(0, -1, 1, 0, 0, 0);

        let name = format!("Brivexa Virtual Controller P{slot_index}");
        let builder = VirtualDeviceBuilder::new()
            .map_err(map_uinput_err)?
            .name(&name)
            .input_id(InputId::new(BusType::BUS_USB, 0x1209, 0x4258, 0x0100))
            .with_keys(&keys)
            .map_err(map_uinput_err)?
            .with_absolute_axis(&UinputAbsSetup::new(evdev::AbsoluteAxisType::ABS_X, stick_info))
            .map_err(map_uinput_err)?
            .with_absolute_axis(&UinputAbsSetup::new(evdev::AbsoluteAxisType::ABS_Y, stick_info))
            .map_err(map_uinput_err)?
            .with_absolute_axis(&UinputAbsSetup::new(evdev::AbsoluteAxisType::ABS_RX, stick_info))
            .map_err(map_uinput_err)?
            .with_absolute_axis(&UinputAbsSetup::new(evdev::AbsoluteAxisType::ABS_RY, stick_info))
            .map_err(map_uinput_err)?
            .with_absolute_axis(&UinputAbsSetup::new(evdev::AbsoluteAxisType::ABS_Z, trigger_info))
            .map_err(map_uinput_err)?
            .with_absolute_axis(&UinputAbsSetup::new(evdev::AbsoluteAxisType::ABS_RZ, trigger_info))
            .map_err(map_uinput_err)?
            .with_absolute_axis(&UinputAbsSetup::new(evdev::AbsoluteAxisType::ABS_HAT0X, dpad_info))
            .map_err(map_uinput_err)?
            .with_absolute_axis(&UinputAbsSetup::new(evdev::AbsoluteAxisType::ABS_HAT0Y, dpad_info))
            .map_err(map_uinput_err)?;

        let device = builder.build().map_err(map_uinput_err)?;
        Ok(Self {
            slot_index,
            device,
            last_buttons: Buttons::empty(),
        })
    }
}

impl OutputAdapter for LinuxUinputGamepad {
    fn kind(&self) -> OutputAdapterKind {
        OutputAdapterKind::LinuxUinput
    }

    fn apply_state(&mut self, state: &NormalizedOutputState) -> Result<(), OutputError> {
        let mut events: Vec<InputEvent> = Vec::with_capacity(24);

        for (flag, key) in [
            (Buttons::SOUTH, Key::BTN_SOUTH),
            (Buttons::EAST, Key::BTN_EAST),
            (Buttons::WEST, Key::BTN_WEST),
            (Buttons::NORTH, Key::BTN_NORTH),
            (Buttons::LB, Key::BTN_TL),
            (Buttons::RB, Key::BTN_TR),
            (Buttons::LS, Key::BTN_THUMBL),
            (Buttons::RS, Key::BTN_THUMBR),
            (Buttons::START, Key::BTN_START),
            (Buttons::SELECT, Key::BTN_SELECT),
            (Buttons::SYSTEM, Key::BTN_MODE),
        ] {
            let pressed = state.buttons.contains(flag);
            if pressed != self.last_buttons.contains(flag) {
                events.push(InputEvent::new(evdev::EventType::KEY, key.code(), i32::from(pressed)));
            }
        }
        self.last_buttons = state.buttons;

        // Linux evdev Y-axis is down-positive, so negate normalized Cartesian +Y=up.
        let lx = (state.lx.clamp(-1.0, 1.0) * 32767.0).round() as i32;
        let ly = (-state.ly.clamp(-1.0, 1.0) * 32767.0).round() as i32;
        let rx = (state.rx.clamp(-1.0, 1.0) * 32767.0).round() as i32;
        let ry = (-state.ry.clamp(-1.0, 1.0) * 32767.0).round() as i32;
        let lt = (state.lt.clamp(0.0, 1.0) * 255.0).round() as i32;
        let rt = (state.rt.clamp(0.0, 1.0) * 255.0).round() as i32;

        let hat_x = i32::from(state.buttons.contains(Buttons::DPAD_RIGHT))
            - i32::from(state.buttons.contains(Buttons::DPAD_LEFT));
        let hat_y = i32::from(state.buttons.contains(Buttons::DPAD_DOWN))
            - i32::from(state.buttons.contains(Buttons::DPAD_UP));

        for (axis, val) in [
            (evdev::AbsoluteAxisType::ABS_X, lx),
            (evdev::AbsoluteAxisType::ABS_Y, ly),
            (evdev::AbsoluteAxisType::ABS_RX, rx),
            (evdev::AbsoluteAxisType::ABS_RY, ry),
            (evdev::AbsoluteAxisType::ABS_Z, lt),
            (evdev::AbsoluteAxisType::ABS_RZ, rt),
            (evdev::AbsoluteAxisType::ABS_HAT0X, hat_x),
            (evdev::AbsoluteAxisType::ABS_HAT0Y, hat_y),
        ] {
            events.push(InputEvent::new(evdev::EventType::ABSOLUTE, axis.0, val));
        }

        self.device.emit(&events)?;
        Ok(())
    }

    fn neutralize(&mut self) -> Result<(), OutputError> {
        self.apply_state(&NormalizedOutputState::neutral())
    }

    fn health(&self) -> AdapterHealth {
        AdapterHealth {
            kind: OutputAdapterKind::LinuxUinput,
            ready: true,
            detail: format!("uinput gamepad active for Player {}", self.slot_index),
        }
    }
}

pub struct LinuxUinputMouseKeyboard {
    slot_index: u8,
    device: VirtualDevice,
    last_buttons: Buttons,
}

impl LinuxUinputMouseKeyboard {
    pub fn create(slot_index: u8) -> Result<Self, OutputError> {
        let mut keys = AttributeSet::<Key>::new();
        keys.insert(Key::BTN_LEFT);
        keys.insert(Key::BTN_RIGHT);
        keys.insert(Key::BTN_MIDDLE);

        let mut rel = AttributeSet::<RelativeAxisType>::new();
        rel.insert(RelativeAxisType::REL_X);
        rel.insert(RelativeAxisType::REL_Y);

        let name = format!("Brivexa Virtual Pointer P{slot_index}");
        let device = VirtualDeviceBuilder::new()
            .map_err(map_uinput_err)?
            .name(&name)
            .input_id(InputId::new(BusType::BUS_USB, 0x1209, 0x4259, 0x0100))
            .with_keys(&keys)
            .map_err(map_uinput_err)?
            .with_relative_axes(&rel)
            .map_err(map_uinput_err)?
            .build()
            .map_err(map_uinput_err)?;

        Ok(Self {
            slot_index,
            device,
            last_buttons: Buttons::empty(),
        })
    }
}

impl OutputAdapter for LinuxUinputMouseKeyboard {
    fn kind(&self) -> OutputAdapterKind {
        OutputAdapterKind::KeyboardMouse
    }

    fn apply_state(&mut self, state: &NormalizedOutputState) -> Result<(), OutputError> {
        let mut events: Vec<InputEvent> = Vec::with_capacity(8);
        let dx = state.mouse_dx.round() as i32;
        let dy = state.mouse_dy.round() as i32;
        if dx != 0 {
            events.push(InputEvent::new(
                evdev::EventType::RELATIVE,
                RelativeAxisType::REL_X.0,
                dx,
            ));
        }
        if dy != 0 {
            events.push(InputEvent::new(
                evdev::EventType::RELATIVE,
                RelativeAxisType::REL_Y.0,
                dy,
            ));
        }

        for (flag, key) in [
            (Buttons::SOUTH, Key::BTN_LEFT),
            (Buttons::EAST, Key::BTN_RIGHT),
        ] {
            let pressed = state.buttons.contains(flag);
            if pressed != self.last_buttons.contains(flag) {
                events.push(InputEvent::new(evdev::EventType::KEY, key.code(), i32::from(pressed)));
            }
        }
        self.last_buttons = state.buttons;
        if !events.is_empty() {
            self.device.emit(&events)?;
        }
        Ok(())
    }

    fn neutralize(&mut self) -> Result<(), OutputError> {
        self.apply_state(&NormalizedOutputState::neutral())
    }

    fn health(&self) -> AdapterHealth {
        AdapterHealth {
            kind: OutputAdapterKind::KeyboardMouse,
            ready: true,
            detail: format!("uinput pointer active for Player {}", self.slot_index),
        }
    }
}

fn map_uinput_err(err: std::io::Error) -> OutputError {
    if err.kind() == std::io::ErrorKind::PermissionDenied {
        OutputError::PermissionDenied(
            "cannot access /dev/uinput; install Brivexa udev rule in Driver Center".into(),
        )
    } else {
        OutputError::Io(err)
    }
}
