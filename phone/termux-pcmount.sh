#!/data/data/com.termux/files/usr/bin/sh
if [ $# -lt 1 ]; then
    echo "usage: pcmount [user@]host [port] [remote_path]"
    exit 1
fi
SU=
for s in /system/bin/su /system/xbin/su /debug_ramdisk/su /sbin/su; do
    [ -x "$s" ] && { SU=$s; break; }
done
[ -n "$SU" ] || SU=su
args=""
for a in "$@"; do
    esc=$(printf '%s' "$a" | sed "s/'/'\\\\''/g")
    args="$args '$esc'"
done
exec "$SU" -c "/data/linux-test/bin/mount-pc-net.sh$args"
