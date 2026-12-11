# Brivexa Driver & Virtual Device Audit

## 1. Linux (Ubuntu First)
- **Adapter:** Kernel `uinput` (`/dev/uinput`) via `evdev` crate.
- **Permissions:** Modern Ubuntu desktop sessions already grant `uaccess` ACL (`rw-`) to the active console user. For setups without `uaccess`, Brivexa's Driver Center offers a user-consented `pkexec` installation of `drivers/udev/99-brivexa-uinput.rules` and adds the user to group `input`.
- **Cost & License:** $0, native Linux kernel interface, no third-party driver bundling.

## 2. Windows 10 / 11 (3-Layer Modular Strategy)
- **Layer 1 — Virtual XInput / DS4 (ViGEmBus external integration):**
  - *License:* MIT / BSD-3-Clause (Nefarius Software Solutions).
  - *Maintenance status:* Upstream repository archived (maintenance-only / EOL), signed binaries still widely used on Windows 10 and 11.
  - *Policy:* Brivexa does **not** silently bundle or auto-install `ViGEmBus.sys`. Driver Center checks whether ViGEmBus is present, displays license/provenance and official release SHA-256 verification, and launches installation only with explicit user consent + UAC prompt.
- **Layer 2 — Native Motion & Touch (Cemuhook / DSU UDP Server):**
  - *Protocol:* `127.0.0.1:26760` user-space UDP server built directly into `brivexa-outputs`.
  - *Compatibility:* Yuzu (and forks), Ryujinx, Cemu, Dolphin, RPCS3.
  - *Cost & Driver Requirement:* $0, zero kernel driver required.
- **Layer 3 — Future Custom Virtual HID:**
  - Reserved behind `OutputAdapter` trait for future signed driver independence if EV code signing / SignPath sponsorship is added later.
