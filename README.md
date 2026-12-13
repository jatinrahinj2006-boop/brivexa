# Brivexa

Local-first, zero-latency universal smartphone controller for **Windows** and **Linux**. Turn Android smartphones into configurable gamepads, gyro motion controllers, touchpads, keyboard/mouse surfaces, and custom layouts for PC games and emulators—up to **4 independent players** over local Wi-Fi or USB ADB reverse-tether.

## Download

Grab the latest files from **[GitHub Releases](https://github.com/jatinrahinj2006-boop/brivexa/releases)**:

- **Android (8.0+):** `Brivexa-<version>-android.apk` — install directly (no Play Store), allow installs from your browser/file manager.
- **Windows 10/11:** `Brivexa-<version>-windows-x64-setup.exe` — unsigned, so SmartScreen may warn. See the driver notes below.
- **Linux:** `.deb` (Ubuntu/Debian) or `.AppImage` (any distro).

Every release includes `SHA256SUMS.txt`; verify downloads with `sha256sum -c SHA256SUMS.txt`.
Build and release instructions for maintainers live in [`docs/RELEASING.md`](docs/RELEASING.md).

## Core Principles
- **Local-First & Zero-Cost:** Works completely over your LAN or USB without mandatory accounts, cloud relays, ads, or subscriptions.
- **Separation of Input & Output:** The visual layout on your phone is independent of the PC virtual controller protocol (`XInput`, Linux `uinput`, keyboard/mouse, or Cemuhook/DSU motion).
- **4 Independent Players:** Each connected phone has its own authenticated session, profile, mapping, and virtual output device (Player 1–4).
- **Fail-Safe Neutralization:** Wi-Fi drops, stale/out-of-order packets, screen rotation, or agent restarts immediately release held buttons and center sticks/triggers.
- **Honest Compatibility:** Features and emulator profiles are verified per OS, driver, and target application.

## Repository Structure
```text
brivexa/
├── core/         # Rust workspace (protocol, input engine, outputs, background agent)
├── desktop/      # Tauri + React + TypeScript desktop dashboard
├── android/      # Kotlin + Jetpack Compose Android app (minSdk 26 / Android 8.0+)
├── drivers/      # Driver audit notes, udev templates, and privileged helper scripts
├── protocol/     # Versioned JSON Schemas & protocol specification
├── docs/         # Architecture, driver audit, and compatibility matrix
├── assets/       # Brand icons and visual assets
└── scripts/      # Local build, test, and checksum helper scripts
```

## Windows SmartScreen & Direct APK Distribution Notice
- **Android APKs** are distributed directly via GitHub Releases with published SHA-256 checksums. You may need to allow installation from your browser/file manager.
- **Windows Installers** are initially unsigned (zero-budget open-source release) and may trigger Windows SmartScreen ("Windows protected your PC"). Verify the published SHA-256 checksum before running; do not disable system security protections globally.
- **Windows Virtual Controller Drivers:** Brivexa never silently installs kernel drivers. Driver setup is always explicit, user-consented, and documented in the Driver Center.

## License
Licensed under the [Apache License, Version 2.0](LICENSE). See [NOTICE](NOTICE) and [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) for attributions and dependency notes.

## Trademarks
Brivexa is an independent project and is **not affiliated with, endorsed by, or sponsored by** Microsoft, Sony, Nintendo, or Sega. Console and product names are trademarks of their respective owners and are used only to describe compatibility or layout styles. See [TRADEMARKS.md](TRADEMARKS.md).
