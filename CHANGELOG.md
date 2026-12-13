# Changelog

All notable changes to Brivexa are documented here.
The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and
this project uses [Semantic Versioning](https://semver.org/).

## [Unreleased]

## [0.1.1] - 2026-12-13

Trademark and branding cleanup. No input, pairing, or output behaviour changed.

### Changed

- Controller preset names now use descriptive `-style` labels instead of exact
  product names (for example `Xbox-style (Modern)` and `PlayStation-style
  (Modern)`).
- Category filters now read `Xbox-style`, `PlayStation-style` and
  `Nintendo-style`; the Desktop / Utility category is now reachable in the
  Android picker.
- Replaced console-specific face-button glyphs with neutral `N/W/E/S` labels
  and flattened distinctive ornamental button shapes.
- Removed console-specific button colour schemes from presets.
- Desktop controller mirror and shared/exported layouts no longer emit
  console-style symbol metadata. Legacy saved layouts are normalised on load.
- Desktop profile and studio labels no longer display console product names.

### Added

- `TRADEMARKS.md` and in-app/desktop trademark notices clarifying that Brivexa
  is independent and not affiliated with Microsoft, Sony, Nintendo, or Sega.
- Trademark notice in release notes and the compatibility matrix.

### Fixed

- Freeform controller editing now follows the widget's live position while
  dragging, so preset controls can be rearranged smoothly instead of snapping
  back toward a stale origin.
- The edit toolbar and inspector reflow instead of clipping **Save**, **Cancel**,
  **Del**, **Size**, or **Opacity** on landscape phones.
- Controller picker cards stack their preview and actions on narrow screens,
  and category filters wrap onto multiple rows, so names and buttons are no
  longer squished.
- Long labels in settings, pairing, and profile dialogs now wrap or ellipsize
  instead of being cut off.
- Snap-to-grid is off by default in the editor; use the **Snap** chip when
  grid-aligned placement is wanted.

## [0.1.0] - 2026-12-12

First public build.

### Added

- Android controller app (Kotlin + Jetpack Compose, Android 8.0+) with QR/code
  pairing, gamepad, gyro, touchpad and keyboard/mouse layouts for up to four
  players.
- Rust core: encrypted local protocol, input pipeline with fail-safe
  neutralization, and output adapters for Linux `uinput`, Windows ViGEmBus
  XInput/DS4, `SendInput` keyboard/mouse, and Cemuhook/DSU motion.
- Tauri desktop dashboard with pairing, per-slot diagnostics, Driver Center,
  emulator compatibility matrix, and system tray controls.
- Cemuhook/DSU UDP server on port `26760` with a continuous 5 ms stream for
  registered clients (motion + touch).
- Host diagnostics for live virtual gamepads and Snap `joystick` confinement,
  with a consent-based **Grant joystick access** action
  (`pkexec snap connect <snap>:joystick`).
- Linux `.deb` and `.AppImage` packaging that bundles the agent, and a Windows
  NSIS installer that bundles `brivexa-agent.exe`.

### Changed

- Output adapter failures are now reported honestly (`adapter_ready = false`
  with the real reason) instead of silently falling back to a test adapter.
- Windows now searches for `ViGEmClient.dll` next to the agent, in
  `resources/`, and in the ViGEmBus install directory, and reports the exact
  path or error code.
- The desktop reuses an already-running agent on launch instead of restarting
  it every time.

### Fixed

- Running the Rust test suite no longer deletes the live agent's IPC socket
  (tests now use an isolated socket path), which could make the desktop app
  appear to stop working.
- Agent startup no longer unlinks a socket that another live agent is serving.
- Agent restart now waits for the old process to release ports instead of
  racing a fixed 250 ms delay.
- Launching the desktop debug binary without Vite no longer leaves users with a
  bare "Connection refused" page; a standalone release build and launcher
  script are provided.

### Known limitations

- Windows builds are unsigned, so SmartScreen may warn.
- The Windows virtual gamepad additionally requires the ViGEmBus driver and
  `ViGEmClient.dll`; these are not installed automatically.
- Android release signing requires repository secrets (see
  `docs/RELEASING.md`). Without them, the release workflow attaches a debug APK.
- Cemuhook/DSU is motion-only in Yuzu/Eden/Ryujinx; buttons and sticks come
  from the virtual gamepad. Snap-confined emulators need `joystick` access.

[Unreleased]: https://github.com/jatinrahinj2006-boop/brivexa/compare/v0.1.1...HEAD
[0.1.1]: https://github.com/jatinrahinj2006-boop/brivexa/releases/tag/v0.1.1
[0.1.0]: https://github.com/jatinrahinj2006-boop/brivexa/releases/tag/v0.1.0
