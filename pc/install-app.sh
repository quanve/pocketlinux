#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
serial=$(pc/check-device.sh)
APK=${1:-app/app/build/outputs/apk/debug/app-debug.apk}
[ -f "$APK" ] || { echo "APK not found: $APK (run pc/build-app.sh)"; exit 2; }
adb -s "$serial" install -r "$APK"
# On a multi-user phone (work profile) the shell UID cannot query other users;
# always ask for user 0 explicitly.
APPUID=$(adb -s "$serial" shell "cmd package list packages --user 0 -U dev.quanve.pocketlinux.test" \
    | tr -d '\r' | sed -n 's/.*uid:\([0-9]*\).*/\1/p')
if [ -n "$APPUID" ]; then
    echo "app uid: $APPUID"
    if ! adb -s "$serial" shell "su -c 'magisk --sqlite \"INSERT OR REPLACE INTO policies (uid,policy,until,logging,notification) VALUES ($APPUID,2,0,1,1);\"'" 2>/dev/null; then
        cat <<EOF
warning: could not grant root automatically.
Open Magisk -> Superuser, find "pocketlinux" (uid $APPUID) and set it to Allow.
EOF
    fi
else
    echo "warning: could not determine the app uid; grant root manually in Magisk"
fi
adb -s "$serial" shell am force-stop dev.quanve.pocketlinux.test
adb -s "$serial" shell am start -n dev.quanve.pocketlinux.test/dev.quanve.pocketlinux.MainActivity
echo "installed and started"
