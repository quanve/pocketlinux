#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
serial=$(pc/check-device.sh)
adb -s "$serial" shell "su -c '/data/linux-test/bin/umount-pc.sh 2>/dev/null; umount /data/linux-test/debian/mnt/pc 2>/dev/null; umount /data/linux-test/debian/dev/shm 2>/dev/null; umount /data/linux-test/debian/dev/pts 2>/dev/null; umount /data/linux-test/debian/dev 2>/dev/null; umount /data/linux-test/debian/run 2>/dev/null; umount /data/linux-test/debian/sys 2>/dev/null; umount /data/linux-test/debian/proc 2>/dev/null; rm -f /data/adb/service.d/00-pocketlinux-test.sh; rm -f /data/data/com.termux/files/usr/bin/linux-test; rm -rf /data/linux-test; echo removed'"
adb -s "$serial" reverse --remove tcp:2223 >/dev/null 2>&1 || true
echo "debian-chroot removed"
