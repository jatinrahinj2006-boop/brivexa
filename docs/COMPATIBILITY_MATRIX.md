# Brivexa Compatibility Matrix

This matrix follows the Brivexa Master Specification: features are listed with their actual implementation and verification status.

## Operating Systems & Output Adapters

| Platform | Output Adapter | Status | Notes |
| --- | --- | --- | --- |
| Ubuntu / Linux | `uinput` Virtual Gamepad | Implemented & tested | Requires `/dev/uinput` permissions (`scripts/linux/install-uinput-rules.sh`) |
| Ubuntu / Linux | `uinput` Keyboard/Mouse | Implemented | Relative pointer & mouse button events |
| Windows 11 | `ViGEmBus` XInput / DS4 HID | Implemented (`windows_stub.rs`) | Dynamically loads `ViGEmClient.dll`; requires user-consented ViGEmBus install & Windows 11 run |
| Windows 11 | `SendInput` Keyboard/Mouse | Implemented (`windows_stub.rs`) | Uses `Win32_UI_Input_KeyboardAndMouse::SendInput` |
| Desktop Host | Cemuhook DSU (`127.0.0.1:26760`) | Implemented & tested | Streams 6-DoF motion + touch slots (`0..1`) |

## Emulators (Target Integrations)

| Emulator | Gamepad Input | DSU Gyro / Touch (`26760`) | Process Detection |
| --- | --- | --- | --- |
| Yuzu / Citron | Standard XInput / `uinput` | Supported via Cemuhook DSU | Supported |
| Cemu | Standard XInput / `uinput` | Supported via Cemuhook DSU (Wii U Touch) | Supported |
| Ryujinx | Standard XInput / `uinput` | Supported via Cemuhook DSU | Supported |
| Dolphin | Standard XInput / `uinput` | Supported via Cemuhook DSU | Supported |
| RPCS3 | Standard XInput / `uinput` | Supported via DSU / DualShock 3/4 | Supported |
| PCSX2 / RetroArch | Standard XInput / `uinput` | N/A (Standard Gamepad + Hotkeys) | Supported |

## Trademarks

Brivexa is independent and is not affiliated with, endorsed by, or sponsored by
Microsoft, Sony, Nintendo, or Sega. Emulator, console, and product names are
trademarks of their respective owners and are used only to describe
compatibility. See [`TRADEMARKS.md`](../TRADEMARKS.md).
