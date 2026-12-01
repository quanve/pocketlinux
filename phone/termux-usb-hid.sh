#!/data/data/com.termux/files/usr/bin/sh
if [ $# -lt 1 ]; then
    echo "usage: usb-hid \"text to type\" [delay_seconds]"
    exit 1
fi
SU=
for s in /system/bin/su /system/xbin/su /debug_ramdisk/su /sbin/su; do
    [ -x "$s" ] && { SU=$s; break; }
done
[ -n "$SU" ] || SU=su
text="$1"
delay="${2:-3}"
esc=$(printf '%s' "$text" | sed "s/'/'\\\\''/g")
exec "$SU" -c "/data/linux-test/bin/usb-hid.sh '$esc' '$delay'"
