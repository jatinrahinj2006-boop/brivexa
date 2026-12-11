#!/usr/bin/env bash
set -euo pipefail

echo "Installing Brivexa uinput udev rule (requires sudo)..."
sudo cp "$(dirname "$0")/99-brivexa-uinput.rules" /etc/udev/rules.d/99-brivexa-uinput.rules
sudo usermod -aG input "$USER"
sudo udevadm control --reload-rules
sudo udevadm trigger /dev/uinput || true
echo "Done. Log out and back in if this is your first time joining the 'input' group."
