#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
serial=$(pc/check-device.sh)
APPUID=$(adb -s "$serial" shell "cmd package list packages --user 0 -U dev.quanve.pocketlinux.test" \
    | tr -d '\r' | sed -n 's/.*uid:\([0-9]*\).*/\1/p')
adb -s "$serial" uninstall dev.quanve.pocketlinux.test || true
if [ -n "$APPUID" ]; then
    adb -s "$serial" shell "su -c 'magisk --sqlite \"DELETE FROM policies WHERE uid=$APPUID;\"'" || true
fi
echo "uninstalled"
