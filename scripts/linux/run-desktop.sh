#!/usr/bin/env bash
# Launch the Brivexa desktop app as a standalone (release) build.
#
# The debug binary is hard-wired to the Vite dev server at localhost:1420, so
# launching it directly shows "Could not connect to localhost: Connection
# refused". This script builds and runs the release binary instead, which has
# the built UI embedded and needs no dev server.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
DESKTOP="$ROOT/desktop"
TAURI="$DESKTOP/src-tauri"
APP="$TAURI/target/release/brivexa-desktop"
AGENT="$TAURI/target/release/brivexa-agent"

if [[ ! -x "$APP" || ! -x "$AGENT" ]]; then
  echo "Building Brivexa release binaries (first run only)..." >&2
  npm --prefix "$DESKTOP" run build
  cargo build --release --manifest-path "$ROOT/core/Cargo.toml" -p brivexa-agent
  cargo build --release --manifest-path "$TAURI/Cargo.toml"
  cp "$ROOT/core/target/release/brivexa-agent" "$AGENT"
fi

exec "$APP" "$@"
