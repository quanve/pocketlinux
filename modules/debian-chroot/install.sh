#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
mkdir -p logs
serial=$(pc/check-device.sh)
say() { printf '\n== %s\n' "$*"; }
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
find_payload() {
    local base=$1
    for f in "$PL_STORAGE/build/$base" "$PL_STORAGE/build/$base".tar.gz \
             "$PL_STORAGE/build/$base"-*.tar.gz \
             "$PL_STORAGE/build/$base".tar.zst "$PL_STORAGE/build/$base"-*.tar.zst; do
        [ -f "$f" ] && { echo "$f"; return 0; }
    done
    return 1
}
ROOTFS_TAR=$(find_payload debian-rootfs || true)
OPENCODE_TAR=$(find_payload opencode-linux-arm64 || find_payload opencode || true)
KEY=pc/pocketlinux_key
HELPERS=/tmp/pocketlinux-debian-helpers.tar
PLUGTAR=/tmp/pocketlinux-plugins.tar
if [ -z "$ROOTFS_TAR" ]; then
    say "rootfs tarball missing, building (this takes a while)"
    pc/build-debian-rootfs.sh
    ROOTFS_TAR=$(find_payload debian-rootfs)
fi
[ -f "$OPENCODE_TAR" ] || { echo "missing opencode tarball in $PL_STORAGE/build"; exit 3; }
if [ ! -f "$KEY" ]; then
    say "SSH key missing, generating a fresh pair"
    ssh-keygen -q -t ed25519 -N '' -C "pocketlinux@$(hostname 2>/dev/null || echo pc)" -f "$KEY"
fi
if [ ! -f "$KEY.pub" ]; then
    ssh-keygen -y -f "$KEY" > "$KEY.pub"
fi

# adb shell hangs when the phone screen turns off / USB autosuspends.
say "keeping the phone awake during install"
adb -s "$serial" shell svc power stayon true >/dev/null 2>&1 || true

say "packing Debian CLI helpers"
tar -C phone/debian -cf "$HELPERS" usr/local/sbin usr/local/bin root/.bashrc \
    root/.config/opencode/skills
tar -C pc/bootstrap --transform 's,^,usr/local/share/pocketlinux/,' \
    -rf "$HELPERS" linux.sh windows.ps1
say "packing plugins"
tar -C plugins -cf "$PLUGTAR" .

say "pushing payload files to /data/local/tmp/pl-test"
adb -s "$serial" shell mkdir -p /data/local/tmp/pl-test
adb -s "$serial" push "$ROOTFS_TAR" /data/local/tmp/pl-test/debian-rootfs.tar.gz >/dev/null
adb -s "$serial" push "$OPENCODE_TAR" /data/local/tmp/pl-test/opencode.tar.gz >/dev/null
adb -s "$serial" push "$KEY" /data/local/tmp/pl-test/pocketlinux_key >/dev/null
adb -s "$serial" push "$HELPERS" /data/local/tmp/pl-test/debian-helpers.tar >/dev/null
adb -s "$serial" push "$PLUGTAR" /data/local/tmp/pl-test/plugins.tar >/dev/null
for f in phone/mount-chroot.sh phone/mount-pc.sh phone/mount-pc-net.sh \
         phone/umount-pc.sh phone/enter.sh phone/status.sh phone/zapret \
         phone/usb-hid.sh phone/hid-daemon.sh phone/hid-loop.py \
         phone/ocserve-start.sh phone/ocserve-stop.sh phone/usb-share.sh \
         phone/pc-bridge.sh phone/pl-chroot \
         phone/service.sh phone/install-on-phone.sh \
         phone/termux-linux.sh phone/termux-usb-hid.sh phone/termux-zapret.sh \
         phone/termux-pcmount.sh phone/termux-pcumount.sh phone/termux-pl.sh; do
    adb -s "$serial" push "$f" /data/local/tmp/pl-test/ >/dev/null
done

say "running on-device installer"
set +e
adb -s "$serial" shell "su -c 'sh /data/local/tmp/pl-test/install-on-phone.sh'" 2>&1 | tee logs/install-debian.log
rc=${PIPESTATUS[0]}
set -e
if [ "$rc" -ne 0 ]; then
    # adb may drop the connection (screen off, autosuspend) while the on-device
    # install finishes. Trust the on-device marker, not only the adb exit code.
    say "adb returned $rc; checking the on-device marker"
    if adb -s "$serial" shell "su -c 'test -f /data/linux-test/.debian-chroot-installed'" >/dev/null 2>&1; then
        say "install completed on the phone despite the adb error"
    else
        say "install failed; see logs/install-debian.log and /data/linux-test/install.log"
        exit "$rc"
    fi
fi

say "verify"
adb -s "$serial" shell "su -c '/data/linux-test/bin/pl-chroot /bin/bash -lc \"opencode --version\"'"
adb -s "$serial" shell "su -c '/data/linux-test/bin/pl-chroot /bin/bash -lc \". /etc/os-release; echo \\\$PRETTY_NAME\"'"
adb -s "$serial" shell "su -c '/data/linux-test/bin/status.sh'"
