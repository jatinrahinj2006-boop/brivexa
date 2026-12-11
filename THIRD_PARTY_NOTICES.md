# Third-Party Notices and Driver Audit

Brivexa is licensed under the Apache License, Version 2.0. Below are third-party components and external platform adapters used or interfaced with by Brivexa.

## Core Ecosystem Components
- **Rust Standard Library & Cargo Crates:** Primarily MIT / Apache-2.0 dual-licensed (`tokio`, `serde`, `serde_json`, `chacha20poly1305`, `x25519-dalek`, `ed25519-dalek`, `rand`, `thiserror`, `tracing`, `evdev`, `mdns-sd`, `sysinfo`). Verified compatible with Apache-2.0.
- **Tauri & Frontend Packages:** Tauri (MIT / Apache-2.0), React (MIT), TypeScript (Apache-2.0).
- **Android Jetpack & Kotlin:** Kotlin & AndroidX / Jetpack Compose libraries (Apache-2.0).

## Platform Output & Optional External Drivers
| Platform | Mechanism | License / Provenance | Bundling Policy |
| :--- | :--- | :--- | :--- |
| **Linux (Ubuntu)** | Linux Kernel `uinput` (`/dev/uinput`) | Kernel ABI (user-space `udev` + `evdev`) | Native kernel interface; zero external driver bundling required. |
| **Windows / Linux** | Cemuhook / DSU UDP Server (`127.0.0.1:26760`) | Open community protocol implemented from scratch in Rust | Built-in user-space UDP server; zero kernel driver required. |
| **Windows 10/11** | Virtual XInput / DualShock 4 (`ViGEmBus` external integration) | MIT / BSD-3-Clause (Nefarius Software Solutions, archived/EOL) | **Not silently bundled.** User-consented detection & guided installation from verified official release with SHA-256 verification. |
