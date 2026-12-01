#!/usr/bin/env bash
# Build the on-device installer assets that are bundled into the APK, so the
# app can install itself without a PC and without downloading the script
# archive. Produces app/app/build/generated/installAssets/install/*.
set -euo pipefail
DIR=$(cd "$(dirname "$0")" && pwd)
ROOT=$(cd "$DIR/.." && pwd)
OUT=$ROOT/app/app/build/generated/installAssets/install

rm -rf "$OUT"
mkdir -p "$OUT"

# Host-side scripts that run in Android's shell, not inside Debian.
for f in "$ROOT/phone"/*.sh "$ROOT/phone/pl-chroot" "$ROOT/phone/zapret" \
         "$ROOT/phone/hid-loop.py"; do
    [ -f "$f" ] && cp "$f" "$OUT/$(basename "$f")"
done

# Debian helper scripts and PC bootstrap snippets.
tar -C "$ROOT/phone/debian" -cf "$OUT/debian-helpers.tar" \
    usr/local/sbin usr/local/bin root/.bashrc root/.config/opencode/skills
if [ -d "$ROOT/pc/bootstrap" ]; then
    tar -C "$ROOT/pc/bootstrap" --transform 's,^,usr/local/share/pocketlinux/,' \
        -rf "$OUT/debian-helpers.tar" linux.sh windows.ps1
fi

# Shell plugins (the private LEAN plugin lives in plugins/lean and is never
# packaged into a release; if it exists locally it is included, as on main).
if [ -d "$ROOT/plugins" ]; then
    tar -C "$ROOT/plugins" -cf "$OUT/plugins.tar" .
fi

# Optional pre-generated SSH key: same key the PC installer would push.
for key in "$ROOT/pc/pocketlinux_key" "$ROOT/keys/pocketlinux_key"; do
    if [ -f "$key" ]; then
        cp "$key" "$OUT/pocketlinux_key"
        break
    fi
done

chmod 755 "$OUT"/*.sh "$OUT/pl-chroot" 2>/dev/null || true
echo "install assets: $OUT ($(du -sh "$OUT" | cut -f1))"
