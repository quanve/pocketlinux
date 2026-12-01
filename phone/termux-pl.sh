#!/data/data/com.termux/files/usr/bin/sh
SU=
for s in /system/bin/su /system/xbin/su /debug_ramdisk/su /sbin/su; do
    [ -x "$s" ] && { SU=$s; break; }
done
[ -n "$SU" ] || SU=su
BIN=/data/linux-test/bin
shq() {
    printf "'%s'" "$(printf '%s' "$1" | sed "s/'/'\\\\''/g")"
}
in_chroot() {
    cmd="$BIN/pl-chroot /usr/local/bin/pl"
    for a in "$@"; do
        cmd="$cmd $(shq "$a")"
    done
    exec "$SU" -c "$cmd"
}
case "${1:-help}" in
    status)
        exec "$SU" -c "$BIN/status.sh"
        ;;
    doctor)
        exec "$SU" -c "$BIN/pl-chroot /usr/local/bin/pl doctor"
        ;;
    repair|uninstall)
        action=$1
        shift
        exec "$SU" -c "sh /data/linux-test/bootstrap.sh --$action $(printf '%s ' "$@")"
        ;;
    shell)
        exec "$SU" -c "$BIN/pl-chroot /bin/bash -l"
        ;;
    zapret)
        shift
        exec "$SU" -c "$BIN/zapret $(printf '%s ' "$@")"
        ;;
    hid)
        shift
        exec "$SU" -c "$BIN/usb-hid.sh $(printf '%s ' "$@")"
        ;;
    pcmount)
        shift
        exec "$SU" -c "$BIN/mount-pc-net.sh $(printf '%s ' "$@")"
        ;;
    pcumount)
        exec "$SU" -c "$BIN/umount-pc.sh"
        ;;
    help|"")
        cat <<'EOS'
pl - pocketlinux
  pl status                chroot/agent/share status
  pl doctor                check the installation
  pl repair                reinstall broken stages
  pl uninstall             remove the chroot and helpers
  pl shell                 root shell inside Debian
  pl zapret on|off|status  control zapret
  pl hid "text" [delay]    type text on the PC over USB HID
  pl pcmount user@host [port] [path]
  pl pcumount
  pl share status|local|sync [dir]|export [dir]|import|reset|off
  pl plugins
  pl <plugin> [args]
EOS
        ;;
    *)
        in_chroot "$@"
        ;;
esac
