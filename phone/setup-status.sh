#!/system/bin/sh
# Machine-readable state of the pocketlinux installation, used by the app's
# Setup screen. Prints key:value lines and nothing else.
CH=${PL_CHROOT:-/data/linux-test/debian}
ROOT=${PL_ROOT:-/data/linux-test}
BIN=${PL_BIN:-/data/linux-test/bin}

echo "uid:$(id -u 2>/dev/null)"
if [ -f "$CH/etc/debian_version" ]; then
    if [ -f "$ROOT/.debian-chroot-installed" ]; then echo "env:ready"; else echo "env:partial"; fi
    echo "debian:$(cat "$CH/etc/debian_version" 2>/dev/null)"
else
    if [ -d "$CH" ] && [ -n "$(ls -A "$CH" 2>/dev/null)" ]; then
        echo "env:partial"
    else
        echo "env:missing"
    fi
fi
[ -x "$BIN/pl-chroot" ] && echo "helpers:yes" || echo "helpers:no"
[ -x "$CH/usr/local/bin/opencode" ] && echo "agent:yes" || echo "agent:no"

# Payload folders the app can install from, in priority order.
for d in /data/local/tmp/pl-test \
         /data/local/tmp/pocketlinux-test/payload \
         /sdcard/Download/pocketlinux-test \
         /sdcard/Download/pocketlinux \
         /storage/emulated/0/Download/pocketlinux-test \
         /storage/emulated/0/Download/pocketlinux; do
    [ -d "$d" ] || continue
    rootfs=no
    if [ -f "$d/debian-rootfs.tar.gz" ] || [ -f "$d/debian-rootfs.tar.zst" ]; then
        rootfs=yes
    else
        for f in "$d"/debian-rootfs-*.tar.gz "$d"/debian-rootfs-*.tar.zst; do
            [ -f "$f" ] && rootfs=yes
        done
    fi
    [ "$rootfs" = yes ] || continue
    if [ -f "$d/opencode.tar.gz" ] || [ -f "$d/opencode-linux-arm64.tar.gz" ]; then
        echo "payload:$d"
    fi
done

echo "free:$(df -Pk /data 2>/dev/null | awk 'NR==2{print int($4/1024)}')"
echo "battery:$(dumpsys battery 2>/dev/null | sed -n 's/.*level: //p' | head -n1)"
echo "charging:$(dumpsys battery 2>/dev/null | sed -n 's/.*status: //p' | head -n1)"
[ -d /data/data/com.termux ] && echo "termux:yes" || echo "termux:no"
[ -f /data/linux-test/install.log ] && echo "log:yes" || echo "log:no"
[ -f /data/adb/service.d/00-pocketlinux-test.sh ] && echo "service:yes" || echo "service:no"
[ -d /data/linux-test/plugins-ui ] && echo "plugins:yes" || echo "plugins:no"
[ -x /data/data/com.termux/files/usr/bin/linux-test ] && echo "termuxcmd:yes" || echo "termuxcmd:no"
