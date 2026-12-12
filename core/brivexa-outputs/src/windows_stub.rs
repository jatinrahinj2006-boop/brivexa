#[cfg(target_os = "windows")]
use crate::AdapterHealth;
use crate::{OutputAdapter, OutputError};
#[cfg(target_os = "windows")]
use brivexa_input::NormalizedOutputState;
use brivexa_protocol::schema::OutputAdapterKind;
#[cfg(target_os = "windows")]
use brivexa_protocol::wire::Buttons;

pub fn create_windows_adapter(
    slot_index: u8,
    requested: OutputAdapterKind,
) -> Result<Box<dyn OutputAdapter>, OutputError> {
    #[cfg(not(target_os = "windows"))]
    {
        let _ = slot_index;
        Err(OutputError::Unavailable(format!(
            "{requested:?} requires Windows"
        )))
    }

    #[cfg(target_os = "windows")]
    {
        match requested {
            OutputAdapterKind::KeyboardMouse => Ok(Box::new(WindowsSendInputAdapter {
                slot_index,
                last_state: NormalizedOutputState::neutral(),
            })),
            OutputAdapterKind::WindowsXinput | OutputAdapterKind::WindowsHid => {
                Ok(Box::new(WindowsVigemAdapter::new(slot_index, requested)))
            }
            other => Err(OutputError::Unavailable(format!(
                "{other:?} is not a Windows virtual device adapter"
            ))),
        }
    }
}

#[cfg(target_os = "windows")]
struct WindowsSendInputAdapter {
    slot_index: u8,
    last_state: NormalizedOutputState,
}

#[cfg(target_os = "windows")]
impl OutputAdapter for WindowsSendInputAdapter {
    fn kind(&self) -> OutputAdapterKind {
        OutputAdapterKind::KeyboardMouse
    }

    fn apply_state(&mut self, state: &NormalizedOutputState) -> Result<(), OutputError> {
        use windows_sys::Win32::UI::Input::KeyboardAndMouse::{
            SendInput, INPUT, INPUT_0, INPUT_MOUSE, MOUSEEVENTF_LEFTDOWN, MOUSEEVENTF_LEFTUP,
            MOUSEEVENTF_MOVE, MOUSEEVENTF_RIGHTDOWN, MOUSEEVENTF_RIGHTUP, MOUSEINPUT,
        };

        let mut inputs: Vec<INPUT> = Vec::with_capacity(4);
        let dx = state.mouse_dx.round() as i32;
        let dy = state.mouse_dy.round() as i32;
        if dx != 0 || dy != 0 {
            inputs.push(INPUT {
                r#type: INPUT_MOUSE,
                Anonymous: INPUT_0 {
                    mi: MOUSEINPUT {
                        dx,
                        dy,
                        mouseData: 0,
                        dwFlags: MOUSEEVENTF_MOVE,
                        time: 0,
                        dwExtraInfo: 0,
                    },
                },
            });
        }

        let prev_l = self.last_state.buttons.contains(Buttons::SOUTH);
        let curr_l = state.buttons.contains(Buttons::SOUTH);
        if prev_l != curr_l {
            inputs.push(INPUT {
                r#type: INPUT_MOUSE,
                Anonymous: INPUT_0 {
                    mi: MOUSEINPUT {
                        dx: 0,
                        dy: 0,
                        mouseData: 0,
                        dwFlags: if curr_l { MOUSEEVENTF_LEFTDOWN } else { MOUSEEVENTF_LEFTUP },
                        time: 0,
                        dwExtraInfo: 0,
                    },
                },
            });
        }

        let prev_r = self.last_state.buttons.contains(Buttons::EAST);
        let curr_r = state.buttons.contains(Buttons::EAST);
        if prev_r != curr_r {
            inputs.push(INPUT {
                r#type: INPUT_MOUSE,
                Anonymous: INPUT_0 {
                    mi: MOUSEINPUT {
                        dx: 0,
                        dy: 0,
                        mouseData: 0,
                        dwFlags: if curr_r { MOUSEEVENTF_RIGHTDOWN } else { MOUSEEVENTF_RIGHTUP },
                        time: 0,
                        dwExtraInfo: 0,
                    },
                },
            });
        }

        if !inputs.is_empty() {
            unsafe {
                SendInput(
                    inputs.len() as u32,
                    inputs.as_ptr(),
                    std::mem::size_of::<INPUT>() as i32,
                );
            }
        }
        self.last_state = *state;
        Ok(())
    }

    fn neutralize(&mut self) -> Result<(), OutputError> {
        let neutral = NormalizedOutputState::neutral();
        self.apply_state(&neutral)
    }

    fn health(&self) -> AdapterHealth {
        AdapterHealth {
            kind: OutputAdapterKind::KeyboardMouse,
            ready: true,
            detail: format!("Windows SendInput pointer active for Player {}", self.slot_index),
        }
    }
}

#[cfg(target_os = "windows")]
#[repr(C)]
#[derive(Default, Clone, Copy)]
struct XusbReport {
    w_buttons: u16,
    b_left_trigger: u8,
    b_right_trigger: u8,
    s_thumb_lx: i16,
    s_thumb_ly: i16,
    s_thumb_rx: i16,
    s_thumb_ry: i16,
}

#[cfg(target_os = "windows")]
#[repr(C)]
#[derive(Default, Clone, Copy)]
struct Ds4Report {
    b_thumb_lx: u8,
    b_thumb_ly: u8,
    b_thumb_rx: u8,
    b_thumb_ry: u8,
    w_buttons: u16,
    b_special: u8,
    b_trigger_l: u8,
    b_trigger_r: u8,
}

#[cfg(target_os = "windows")]
struct VigemFfi {
    _lib: windows_sys::Win32::Foundation::HMODULE,
    client: *mut core::ffi::c_void,
    target: *mut core::ffi::c_void,
    fn_target_remove: unsafe extern "C" fn(*mut core::ffi::c_void, *mut core::ffi::c_void) -> u32,
    fn_target_free: unsafe extern "C" fn(*mut core::ffi::c_void),
    fn_disconnect: unsafe extern "C" fn(*mut core::ffi::c_void),
    fn_free: unsafe extern "C" fn(*mut core::ffi::c_void),
    fn_x360_update: Option<unsafe extern "C" fn(*mut core::ffi::c_void, *mut core::ffi::c_void, XusbReport) -> u32>,
    fn_ds4_update: Option<unsafe extern "C" fn(*mut core::ffi::c_void, *mut core::ffi::c_void, Ds4Report) -> u32>,
}

#[cfg(target_os = "windows")]
unsafe impl Send for VigemFfi {}

#[cfg(target_os = "windows")]
impl Drop for VigemFfi {
    fn drop(&mut self) {
        unsafe {
            (self.fn_target_remove)(self.client, self.target);
            (self.fn_target_free)(self.target);
            (self.fn_disconnect)(self.client);
            (self.fn_free)(self.client);
        }
    }
}

#[cfg(target_os = "windows")]
struct WindowsVigemAdapter {
    slot_index: u8,
    requested: OutputAdapterKind,
    vigem: Option<VigemFfi>,
    detail: String,
    last_state: NormalizedOutputState,
}

/// Locates `ViGEmClient.dll`. The client DLL is *not* installed by the ViGEmBus
/// driver installer, so a plain `LoadLibraryA("ViGEmClient.dll")` misses it on
/// most machines even when the driver is present. Prefer the directory next to
/// the agent binary, then the usual install locations, then PATH.
#[cfg(target_os = "windows")]
fn load_vigem_client() -> (windows_sys::Win32::Foundation::HMODULE, String) {
    use std::os::windows::ffi::OsStrExt;
    use windows_sys::Win32::System::LibraryLoader::{LoadLibraryA, LoadLibraryW};

    fn wide(path: &std::path::Path) -> Vec<u16> {
        path.as_os_str()
            .encode_wide()
            .chain(std::iter::once(0))
            .collect()
    }

    let mut candidates: Vec<std::path::PathBuf> = Vec::new();
    if let Ok(exe) = std::env::current_exe() {
        if let Some(dir) = exe.parent() {
            candidates.push(dir.join("ViGEmClient.dll"));
            candidates.push(dir.join("resources").join("ViGEmClient.dll"));
        }
    }
    candidates.push(std::path::PathBuf::from(r"C:\Program Files\ViGEmBus\ViGEmClient.dll"));
    candidates.push(std::path::PathBuf::from(
        r"C:\Program Files (x86)\ViGEmBus\ViGEmClient.dll",
    ));
    candidates.push(std::path::PathBuf::from(r"C:\Windows\System32\ViGEmClient.dll"));

    for candidate in &candidates {
        if !candidate.is_file() {
            continue;
        }
        let handle = unsafe { LoadLibraryW(wide(candidate).as_ptr()) };
        if !handle.is_null() {
            return (handle, format!("ViGEmClient.dll loaded from {}", candidate.display()));
        }
    }

    let handle = unsafe { LoadLibraryA(b"ViGEmClient.dll\0".as_ptr()) };
    if handle.is_null() {
        (
            handle,
            format!(
                "ViGEmClient.dll not found. Place it next to brivexa-agent.exe or in \
                 C:\\Program Files\\ViGEmBus (installing the ViGEmBus driver alone is not enough). \
                 Searched: {}",
                candidates
                    .iter()
                    .map(|p| p.display().to_string())
                    .collect::<Vec<_>>()
                    .join(", ")
            ),
        )
    } else {
        (handle, "ViGEmClient.dll loaded from PATH".into())
    }
}

#[cfg(target_os = "windows")]
impl WindowsVigemAdapter {
    fn new(slot_index: u8, requested: OutputAdapterKind) -> Self {
        use windows_sys::Win32::System::LibraryLoader::GetProcAddress;

        unsafe {
            let (lib, load_detail) = load_vigem_client();
            if lib.is_null() {
                return Self {
                    slot_index,
                    requested,
                    vigem: None,
                    detail: format!("Player {slot_index} ({requested:?}): {load_detail}"),
                    last_state: NormalizedOutputState::neutral(),
                };
            }

            macro_rules! load_sym {
                ($name:expr, $ty:ty) => {{
                    match GetProcAddress(lib, $name.as_ptr()) {
                        Some(p) => core::mem::transmute::<_, $ty>(p),
                        None => {
                            return Self {
                                slot_index,
                                requested,
                                vigem: None,
                                detail: format!("Missing symbol in ViGEmClient.dll for Player {slot_index}"),
                                last_state: NormalizedOutputState::neutral(),
                            };
                        }
                    }
                }};
            }

            let fn_alloc = load_sym!(b"vigem_alloc\0", unsafe extern "C" fn() -> *mut core::ffi::c_void);
            let fn_connect = load_sym!(b"vigem_connect\0", unsafe extern "C" fn(*mut core::ffi::c_void) -> u32);
            let fn_x360_alloc = load_sym!(b"vigem_target_x360_alloc\0", unsafe extern "C" fn() -> *mut core::ffi::c_void);
            let fn_ds4_alloc = load_sym!(b"vigem_target_ds4_alloc\0", unsafe extern "C" fn() -> *mut core::ffi::c_void);
            let fn_target_add = load_sym!(b"vigem_target_add\0", unsafe extern "C" fn(*mut core::ffi::c_void, *mut core::ffi::c_void) -> u32);
            let fn_target_remove = load_sym!(b"vigem_target_remove\0", unsafe extern "C" fn(*mut core::ffi::c_void, *mut core::ffi::c_void) -> u32);
            let fn_target_free = load_sym!(b"vigem_target_free\0", unsafe extern "C" fn(*mut core::ffi::c_void));
            let fn_disconnect = load_sym!(b"vigem_disconnect\0", unsafe extern "C" fn(*mut core::ffi::c_void));
            let fn_free = load_sym!(b"vigem_free\0", unsafe extern "C" fn(*mut core::ffi::c_void));

            let client = fn_alloc();
            if client.is_null() {
                return Self {
                    slot_index,
                    requested,
                    vigem: None,
                    detail: format!("{load_detail}; ViGEmClient allocation failed"),
                    last_state: NormalizedOutputState::neutral(),
                };
            }
            let connect_error = fn_connect(client);
            if connect_error != 0x2000_0000 {
                fn_free(client);
                return Self {
                    slot_index,
                    requested,
                    vigem: None,
                    detail: format!(
                        "{load_detail}; ViGEmBus driver is not installed or not reachable (connect error 0x{connect_error:08X})"
                    ),
                    last_state: NormalizedOutputState::neutral(),
                };
            }

            let target = if requested == OutputAdapterKind::WindowsHid {
                fn_ds4_alloc()
            } else {
                fn_x360_alloc()
            };
            let attach_error = if target.is_null() {
                u32::MAX
            } else {
                fn_target_add(client, target)
            };
            if target.is_null() || attach_error != 0x2000_0000 {
                if !target.is_null() {
                    fn_target_free(target);
                }
                fn_disconnect(client);
                fn_free(client);
                return Self {
                    slot_index,
                    requested,
                    vigem: None,
                    detail: format!(
                        "{load_detail}; failed to attach virtual {requested:?} target (error 0x{attach_error:08X})"
                    ),
                    last_state: NormalizedOutputState::neutral(),
                };
            }

            let fn_x360_update = if requested == OutputAdapterKind::WindowsXinput {
                Some(load_sym!(
                    b"vigem_target_x360_update\0",
                    unsafe extern "C" fn(*mut core::ffi::c_void, *mut core::ffi::c_void, XusbReport) -> u32
                ))
            } else {
                None
            };
            let fn_ds4_update = if requested == OutputAdapterKind::WindowsHid {
                Some(load_sym!(
                    b"vigem_target_ds4_update\0",
                    unsafe extern "C" fn(*mut core::ffi::c_void, *mut core::ffi::c_void, Ds4Report) -> u32
                ))
            } else {
                None
            };

            Self {
                slot_index,
                requested,
                vigem: Some(VigemFfi {
                    _lib: lib,
                    client,
                    target,
                    fn_target_remove,
                    fn_target_free,
                    fn_disconnect,
                    fn_free,
                    fn_x360_update,
                    fn_ds4_update,
                }),
                detail: format!("ViGEmBus {requested:?} active for Player {slot_index} ({load_detail})"),
                last_state: NormalizedOutputState::neutral(),
            }
        }
    }
}

#[cfg(target_os = "windows")]
impl OutputAdapter for WindowsVigemAdapter {
    fn kind(&self) -> OutputAdapterKind {
        self.requested
    }

    fn apply_state(&mut self, state: &NormalizedOutputState) -> Result<(), OutputError> {
        self.last_state = *state;
        let Some(ref v) = self.vigem else {
            return Ok(());
        };
        if let Some(update_x360) = v.fn_x360_update {
            let mut btn: u16 = 0;
            if state.buttons.contains(Buttons::DPAD_UP) { btn |= 0x0001; }
            if state.buttons.contains(Buttons::DPAD_DOWN) { btn |= 0x0002; }
            if state.buttons.contains(Buttons::DPAD_LEFT) { btn |= 0x0004; }
            if state.buttons.contains(Buttons::DPAD_RIGHT) { btn |= 0x0008; }
            if state.buttons.contains(Buttons::START) { btn |= 0x0010; }
            if state.buttons.contains(Buttons::SELECT) { btn |= 0x0020; }
            if state.buttons.contains(Buttons::LS) { btn |= 0x0040; }
            if state.buttons.contains(Buttons::RS) { btn |= 0x0080; }
            if state.buttons.contains(Buttons::LB) { btn |= 0x0100; }
            if state.buttons.contains(Buttons::RB) { btn |= 0x0200; }
            if state.buttons.contains(Buttons::SYSTEM) { btn |= 0x0400; }
            if state.buttons.contains(Buttons::SOUTH) { btn |= 0x1000; }
            if state.buttons.contains(Buttons::EAST) { btn |= 0x2000; }
            if state.buttons.contains(Buttons::WEST) { btn |= 0x4000; }
            if state.buttons.contains(Buttons::NORTH) { btn |= 0x8000; }

            let report = XusbReport {
                w_buttons: btn,
                b_left_trigger: (state.lt.clamp(0.0, 1.0) * 255.0).round() as u8,
                b_right_trigger: (state.rt.clamp(0.0, 1.0) * 255.0).round() as u8,
                s_thumb_lx: (state.lx.clamp(-1.0, 1.0) * 32767.0).round() as i16,
                s_thumb_ly: (-state.ly.clamp(-1.0, 1.0) * 32767.0).round() as i16,
                s_thumb_rx: (state.rx.clamp(-1.0, 1.0) * 32767.0).round() as i16,
                s_thumb_ry: (-state.ry.clamp(-1.0, 1.0) * 32767.0).round() as i16,
            };
            unsafe { update_x360(v.client, v.target, report); }
        } else if let Some(update_ds4) = v.fn_ds4_update {
            let mut btn: u16 = match (
                state.buttons.contains(Buttons::DPAD_UP),
                state.buttons.contains(Buttons::DPAD_RIGHT),
                state.buttons.contains(Buttons::DPAD_DOWN),
                state.buttons.contains(Buttons::DPAD_LEFT),
            ) {
                (true, false, false, false) => 0,
                (true, true, false, false) => 1,
                (false, true, false, false) => 2,
                (false, true, true, false) => 3,
                (false, false, true, false) => 4,
                (false, false, true, true) => 5,
                (false, false, false, true) => 6,
                (true, false, false, true) => 7,
                _ => 8,
            };
            if state.buttons.contains(Buttons::WEST) { btn |= 1 << 4; }
            if state.buttons.contains(Buttons::SOUTH) { btn |= 1 << 5; }
            if state.buttons.contains(Buttons::EAST) { btn |= 1 << 6; }
            if state.buttons.contains(Buttons::NORTH) { btn |= 1 << 7; }
            if state.buttons.contains(Buttons::LB) { btn |= 1 << 8; }
            if state.buttons.contains(Buttons::RB) { btn |= 1 << 9; }
            if state.buttons.contains(Buttons::SELECT) { btn |= 1 << 12; }
            if state.buttons.contains(Buttons::START) { btn |= 1 << 13; }
            if state.buttons.contains(Buttons::LS) { btn |= 1 << 14; }
            if state.buttons.contains(Buttons::RS) { btn |= 1 << 15; }
            let special = if state.buttons.contains(Buttons::SYSTEM) { 1 } else { 0 };
            let report = Ds4Report {
                b_thumb_lx: ((state.lx.clamp(-1.0, 1.0) + 1.0) * 127.5).round() as u8,
                b_thumb_ly: ((state.ly.clamp(-1.0, 1.0) + 1.0) * 127.5).round() as u8,
                b_thumb_rx: ((state.rx.clamp(-1.0, 1.0) + 1.0) * 127.5).round() as u8,
                b_thumb_ry: ((state.ry.clamp(-1.0, 1.0) + 1.0) * 127.5).round() as u8,
                w_buttons: btn,
                b_special: special,
                b_trigger_l: (state.lt.clamp(0.0, 1.0) * 255.0).round() as u8,
                b_trigger_r: (state.rt.clamp(0.0, 1.0) * 255.0).round() as u8,
            };
            unsafe { update_ds4(v.client, v.target, report); }
        }
        Ok(())
    }

    fn neutralize(&mut self) -> Result<(), OutputError> {
        let neutral = NormalizedOutputState::neutral();
        self.apply_state(&neutral)
    }

    fn health(&self) -> AdapterHealth {
        AdapterHealth {
            kind: self.requested,
            ready: self.vigem.is_some(),
            detail: self.detail.clone(),
        }
    }
}
