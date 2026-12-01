#!/usr/bin/env bash
# Build the payload set for the no-PC (on-device) installer.
#
#   pc/build-release.sh                 build/collect everything into $OUT
#   pc/build-release.sh --no-build      only package what already exists
#
# Output ($PL_STORAGE/release/<version>):
#   pocketlinux-bootstrap.sh
#   pocketlinux-scripts.tar.gz
#   debian-rootfs-arm64-trixie.tar.zst (or .tar.gz if zstd is unavailable)
#   opencode-linux-arm64.tar.gz
#   pocketlinux.apk
#   SHA256SUMS
set -euo pipefail
cd "$(dirname "$0")/.."
ROOT=$(pwd)
VERSION=${POCKETLINUX_VERSION:-1.0.0}
PL_STORAGE=${PL_STORAGE:-/storage/pocketlinux}
if [ ! -d "$PL_STORAGE" ] && [ -d "$HOME/Disk/pocketlinux" ]; then
    PL_STORAGE="$HOME/Disk/pocketlinux"
fi
# The project used to be called phone-lab; keep the existing toolchain usable.
if [ ! -d "$PL_STORAGE" ] && [ -d /storage/phone-lab ]; then
    PL_STORAGE=/storage/phone-lab
fi
if [ ! -d "$PL_STORAGE" ] && [ -d "$HOME/Disk/phone-lab" ]; then
    PL_STORAGE="$HOME/Disk/phone-lab"
fi
OUT=${OUT:-$PL_STORAGE/release/$VERSION}
BUILD=${BUILD:-$PL_STORAGE/build}
NO_BUILD=0
[ "${1:-}" = "--no-build" ] && NO_BUILD=1
say() { printf '\n== %s\n' "$*"; }
mkdir -p "$OUT" "$BUILD"

find_file() {
    local base=$1
    for f in "$BUILD/$base" "$BUILD/$base".tar.gz "$BUILD/$base"-*.tar.gz \
             "$BUILD/$base".tar.zst "$BUILD/$base"-*.tar.zst; do
        [ -f "$f" ] && { echo "$f"; return 0; }
    done
    return 1
}

say "Android app"
APK=app/app/build/outputs/apk/debug/app-debug.apk
if [ "$NO_BUILD" = 0 ] && [ ! -f "$APK" ]; then
    pc/build-app.sh
fi
[ -f "$APK" ] || { echo "missing $APK (run pc/build-app.sh)"; exit 2; }
cp "$APK" "$OUT/pocketlinux.apk"

say "Debian rootfs"
ROOTFS=$(find_file debian-rootfs || true)
if [ -z "$ROOTFS" ]; then
    if [ "$NO_BUILD" = 1 ]; then
        echo "missing Debian rootfs in $BUILD"; exit 3
    fi
    pc/build-debian-rootfs.sh
    ROOTFS=$(find_file debian-rootfs)
fi
if command -v zstd >/dev/null 2>&1 && [ "${ZST:-0}" = 1 ]; then
    zstd -q -T0 -19 --force "$ROOTFS" -o "$OUT/debian-rootfs-arm64-trixie.tar.zst"
else
    cp "$ROOTFS" "$OUT/debian-rootfs-arm64-trixie.tar.gz"
fi

say "opencode"
OC=$(find_file opencode-linux-arm64 || true)
if [ -z "$OC" ]; then
    if [ "$NO_BUILD" = 1 ]; then
        echo "missing opencode tarball in $BUILD"; exit 4
    fi
    case "$(uname -m)" in
        aarch64|arm64) arch=arm64 ;;
        armv7l|armhf)  arch=arm ;;
        *)             arch=x64 ;;
    esac
    url=${OPENCODE_URL:-https://github.com/sst/opencode/releases/download/v2.2.6/opencode-linux-$arch.tar.gz}
    echo ">> downloading $url"
    curl -fL --retry 3 -o "$BUILD/opencode-linux-arm64.tar.gz" "$url"
    OC=$(find_file opencode-linux-arm64)
fi
cp "$OC" "$OUT/opencode-linux-arm64.tar.gz"

say "helpers, plugins and scripts"
HELPERS=$BUILD/debian-helpers.tar
PLUGTAR=$BUILD/plugins.tar
tar -C phone/debian -cf "$HELPERS" usr/local/sbin usr/local/bin root/.bashrc \
    root/.config/opencode/skills
tar -C pc/bootstrap --transform 's,^,usr/local/share/pocketlinux/,' \
    -rf "$HELPERS" linux.sh windows.ps1
tar -C plugins -cf "$PLUGTAR" .
STAGE=$BUILD/scripts-stage
rm -rf "$STAGE"; mkdir -p "$STAGE"
cp -a phone/. "$STAGE/"
cp "$HELPERS" "$PLUGTAR" "$STAGE/"
cp phone/bootstrap.sh "$OUT/pocketlinux-bootstrap.sh"
tar -C "$STAGE" -czf "$OUT/pocketlinux-scripts.tar.gz" .
chmod 755 "$OUT/pocketlinux-bootstrap.sh"

say "checksums"
( cd "$OUT" && rm -f SHA256SUMS && \
  sha256sum pocketlinux-bootstrap.sh pocketlinux-scripts.tar.gz \
      debian-rootfs-arm64-trixie.tar.* opencode-linux-arm64.tar.gz pocketlinux.apk \
      > SHA256SUMS )
cat "$OUT/SHA256SUMS"
say "release is in $OUT"
