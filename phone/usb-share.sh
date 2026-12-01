#!/system/bin/sh
CH=/data/linux-test/debian
IMG=/data/linux-test/share.img
MNT=$CH/mnt/share
G=/config/usb_gadget/g1
FUNC=$G/functions/mass_storage.share
LINK=$G/configs/b.1/f6
STATE=/data/local/tmp/usb-share-test.state
PREV=/data/local/tmp/usb-share-test.prev
PENDING=/data/local/tmp/usb-share-test.pending
LOG=/data/local/tmp/usb-share-test.log
DEF_MB=4096
find_udc() {
    for f in /sys/class/udc/*; do
        [ -e "$f" ] && { basename "$f"; return 0; }
    done
    cat "$G/UDC" 2>/dev/null
}
UDC=$(find_udc)
log() { echo "[share] $*" >>"$LOG"; }
say() { echo "$*"; log "$*"; }
mounted() { grep -q " $MNT " /proc/mounts; }
save_usb_config() {
    cur=$(getprop sys.usb.config 2>/dev/null)
    case "$cur" in
        *mtp*|*ptp*) echo "$cur" >"$PREV" ;;
        *) echo mtp,adb >"$PREV" ;;
    esac
    log "saved usb config: $(cat "$PREV")"
}
usb_bound() { [ -n "$(cat "$G/UDC" 2>/dev/null)" ]; }

restore_usb() {
    prev=$(cat "$PREV" 2>/dev/null)
    case "$prev" in
        *mtp*|*ptp*) ;;
        *) prev=mtp,adb ;;
    esac
    # Some vendor init ignores sys.usb.config=none and leaves the property
    # unchanged. Force a real transition, otherwise Android reuses the stale
    # gadget and adb/MTP only come back after a cable replug.
    cur=$(getprop sys.usb.config 2>/dev/null)
    if [ "$cur" = "$prev" ]; then
        setprop sys.usb.config adb
        sleep 1
    fi
    setprop sys.usb.config none
    sleep 1
    setprop sys.usb.config "$prev"
    setprop sys.usb.ffs.ready 1 2>/dev/null
    setprop ctl.start adbd 2>/dev/null
    i=0
    while ! usb_bound && [ $i -lt 20 ]; do sleep 0.25; i=$((i+1)); done
    if ! usb_bound; then
        log "restore: UDC empty after '$prev', resetting Android gadget"
        svc usb resetUsbGadget >/dev/null 2>&1 || true
        sleep 1
        setprop sys.usb.config "$prev"
        setprop sys.usb.ffs.ready 1 2>/dev/null
        setprop ctl.start adbd 2>/dev/null
        i=0
        while ! usb_bound && [ $i -lt 20 ]; do sleep 0.25; i=$((i+1)); done
    fi
    if ! usb_bound; then
        log "restore: still unbound, falling back to adb"
        setprop sys.usb.config adb
        sleep 1
    fi
    rm -f "$PREV" "$PENDING"
    if usb_bound; then
        say "USB restored: $(getprop sys.usb.config)"
    else
        say "USB restore failed; run 'share reset' or replug the cable"
    fi
}
free_loop() { losetup -f 2>/dev/null; }
ensure_dir() { mkdir -p "$MNT" || return 1; }
set_label() {
    chcon u:object_r:media_rw_data_file:s0 "${1:-$IMG}" 2>/dev/null || true
}
do_init() {
    size_mb=${1:-$DEF_MB}
    if mounted; then say "unmount first (usb-share.sh local off)"; return 1; fi
    if [ -e "$IMG" ]; then
        say "image already exists: $IMG ($(du -h "$IMG" 2>/dev/null | cut -f1))"
        return 0
    fi
    say "creating ${size_mb}MB image $IMG"
    truncate -s "${size_mb}M" "$IMG" || return 1
    set_label
    loop=$(free_loop) || { say "no free loop device"; return 1; }
    losetup "$loop" "$IMG" || { say "losetup failed"; rm -f "$IMG"; return 1; }
    if ! newfs_msdos -F 32 -c 8 -L POCKETLINUXTEST "$loop" >>"$LOG" 2>&1; then
        say "mkfs failed, see $LOG"
        losetup -d "$loop" 2>/dev/null
        rm -f "$IMG"
        return 1
    fi
    losetup -d "$loop" 2>/dev/null
    echo none >"$STATE"
    say "created $IMG"
}
do_local() {
    ensure_dir || return 1
    if mounted; then say "already mounted at $MNT"; return 0; fi
    if [ -e "$LINK" ]; then say "image is exported to the PC; run import first"; return 1; fi
    [ -f "$IMG" ] || do_init "${SHARE_MB:-$DEF_MB}" || return 1
    set_label
    loop=$(free_loop) || { say "no free loop device"; return 1; }
    losetup "$loop" "$IMG" || { say "losetup failed"; return 1; }
    if ! mount -t vfat -o rw,utf8,umask=000 "$loop" "$MNT"; then
        say "mount failed"
        losetup -d "$loop" 2>/dev/null
        return 1
    fi
    echo "local $loop" >"$STATE"
    say "mounted at $MNT (phone/agent side)"
}
do_unmount() {
    if mounted; then
        sync
        umount "$MNT" || { say "umount failed (busy?)"; return 1; }
    fi
    for l in $(losetup -a 2>/dev/null | grep "($IMG)" | cut -d: -f1); do
        losetup -d "$l" 2>/dev/null
    done
    echo none >"$STATE"
    say "unmounted"
}
do_sync() {
    src=${1:-$CH/root/work}
    [ -d "$src" ] || { say "no such directory: $src"; return 1; }
    mounted || { say "not mounted locally, run: usb-share.sh local"; return 1; }
    say "copying $src -> $MNT"
    if command -v rsync >/dev/null 2>&1; then
        rsync -a "$src"/ "$MNT"/ >>"$LOG" 2>&1 || return 1
    else
        cp -R "$src"/. "$MNT"/ >>"$LOG" 2>&1 || return 1
    fi
    sync
    say "copied: $(ls -A "$MNT" | wc -l) top-level entries"
}
gadget_unbind() {
    # Writing the UDC directly is reliable; sys.usb.config=none is sometimes
    # ignored by vendor init, and it may also rebuild the gadget afterwards.
    [ -e "$G/UDC" ] && echo "" >"$G/UDC" 2>/dev/null
    i=0
    while [ -n "$(cat "$G/UDC" 2>/dev/null)" ] && [ $i -lt 40 ]; do sleep 0.25; i=$((i+1)); done
    [ -z "$(cat "$G/UDC" 2>/dev/null)" ]
}
gadget_bind_once() {
    mkdir -p "$FUNC/lun.0" || return 1
    echo 0 >"$FUNC/lun.0/cdrom"
    echo 1 >"$FUNC/lun.0/removable"
    echo 0 >"$FUNC/lun.0/ro"
    echo 1 >"$FUNC/lun.0/nofua"
    echo "$IMG" >"$FUNC/lun.0/file" || { say "cannot set backing file"; return 1; }
    if [ ! -L "$LINK" ] && [ ! -e "$LINK" ]; then
        # configfs needs a target that resolves from the link's directory;
        # the absolute path is the reliable form on Android.
        ln -s /config/usb_gadget/g1/functions/mass_storage.share "$LINK" || return 1
    fi
    echo "$UDC" >"$G/UDC" || return 1
    sleep 1
    [ -n "$(cat "$G/UDC" 2>/dev/null)" ] || return 1
    [ "$(cat "$FUNC/lun.0/file" 2>/dev/null)" = "$IMG" ] || return 1
}
gadget_add() {
    rm -f "$PENDING"
    echo pending >"$PENDING"
    setsid sh -c "sleep 45; [ -f '$PENDING' ] && sh '$0' restore-usb" \
        </dev/null >/dev/null 2>&1 &
    save_usb_config
    setprop sys.usb.config none
    # Android may delete custom functions while rebuilding the gadget after the
    # property change, so unbind, let it settle, then create and bind.
    n=0
    while [ $n -lt 4 ]; do
        n=$((n+1))
        gadget_unbind || { say "cannot unbind UDC (try $n)"; sleep 1; continue; }
        sleep 1
        if gadget_bind_once; then
            rm -f "$PENDING"
            say "exported as USB drive (FAT32, label POCKETLINUXTEST); MTP+adb will return on import"
            return 0
        fi
        say "bind attempt $n failed, retrying"
        rm -f "$LINK"
        echo "" >"$G/UDC" 2>/dev/null
        sleep 1
    done
    say "UDC bind failed"
    return 1
}
do_export() {
    src=${1:-}
    [ -f "$IMG" ] || do_init "${SHARE_MB:-$DEF_MB}" || return 1
    if [ -e "$LINK" ]; then say "already exported"; return 0; fi
    if [ -d "$FUNC" ]; then
        echo "" >"$FUNC/lun.0/file" 2>/dev/null
        rmdir "$FUNC/lun.0" 2>/dev/null
        rmdir "$FUNC" 2>/dev/null
    fi
    if [ -n "$src" ]; then
        do_local || return 1
        do_sync "$src" || return 1
    fi
    mounted && { do_unmount || return 1; }
    set_label
    gadget_add || { say "export failed, restoring USB"; restore_usb; return 1; }
    echo exported >"$STATE"
    say "safe to unplug only after: usb-share.sh import"
}
do_import() {
    if [ -e "$LINK" ]; then
        echo "" >"$G/UDC" 2>/dev/null
        rm -f "$LINK"
        if [ -d "$FUNC" ]; then
            echo "" >"$FUNC/lun.0/file" 2>/dev/null
            rmdir "$FUNC/lun.0" 2>/dev/null
            rmdir "$FUNC" 2>/dev/null
        fi
        restore_usb
    elif [ -d "$FUNC" ]; then
        echo "" >"$FUNC/lun.0/file" 2>/dev/null
        rmdir "$FUNC/lun.0" 2>/dev/null
        rmdir "$FUNC" 2>/dev/null
        say "removed stale mass-storage function"
    fi
    do_local
}
do_reset() {
    # Recover USB without unplugging: take the drive back, restore adb/MTP,
    # mount the image locally, and reset the Android gadget if it did not bind.
    do_import
    if ! usb_bound; then
        log "reset: Android gadget did not bind, resetting"
        svc usb resetUsbGadget >/dev/null 2>&1 || true
        sleep 1
        setprop sys.usb.config mtp,adb
        setprop sys.usb.ffs.ready 1 2>/dev/null
        setprop ctl.start adbd 2>/dev/null
        sleep 2
    fi
    do_status
    if usb_bound; then
        say "USB connection restored ($(getprop sys.usb.config))"
    else
        say "USB connection failed; replug the cable"
    fi
}
do_resize() {
    # Grow the FAT32 image while keeping its files. Shrinking is not supported:
    # there is no safe way to do it without a full repack, and FAT32 tools on
    # Android are limited.
    target=$1
    case "$target" in
        *GB|*gb) target=$((${target%[Gg][Bb]} * 1024)) ;;
        *MB|*mb) target=${target%[Mm][Bb]} ;;
    esac
    case "$target" in ''|*[!0-9]*) say "usage: usb-share.sh resize <MB|GB>"; return 2 ;; esac
    [ -f "$IMG" ] || { say "no image, run: usb-share.sh init"; return 1; }
    old=$(stat -c %s "$IMG" 2>/dev/null | awk '{ printf "%.0f", $1 / 1048576 }')
    if [ "$target" -le "$old" ]; then
        say "shrink is not supported ($old MB -> $target MB); create a new drive with wipe"
        return 1
    fi
    if [ -e "$LINK" ]; then do_import || return 1; fi
    mounted && { do_unmount || return 1; }
    tmp=$IMG.new
    say "growing drive ${old} MB -> ${target} MB (copying files)"
    rm -f "$tmp"
    truncate -s "${target}M" "$tmp" || return 1
    set_label "$tmp"
    l1=$(free_loop) || { rm -f "$tmp"; return 1; }
    l2=$(losetup -f 2>/dev/null) || { rm -f "$tmp"; return 1; }
    losetup "$l1" "$IMG" || { rm -f "$tmp"; return 1; }
    losetup "$l2" "$tmp" || { losetup -d "$l1"; rm -f "$tmp"; return 1; }
    newfs_msdos -F 32 -c 8 -L POCKETLINUXTEST "$l2" >>"$LOG" 2>&1 || {
        losetup -d "$l1" "$l2" 2>/dev/null; rm -f "$tmp"; say "mkfs failed"; return 1; }
    a=$CH/mnt/share.old; b=$CH/mnt/share.new
    mkdir -p "$a" "$b"
    mount -t vfat -o ro,utf8 "$l1" "$a" || { losetup -d "$l1" "$l2"; rm -f "$tmp"; return 1; }
    mount -t vfat -o rw,utf8,umask=000 "$l2" "$b" || {
        umount "$a"; losetup -d "$l1" "$l2"; rm -f "$tmp"; return 1; }
    cp -a "$a"/. "$b"/ 2>>"$LOG" || { say "copy failed"; umount "$a" "$b"; losetup -d "$l1" "$l2"; rm -f "$tmp"; return 1; }
    sync
    umount "$a" "$b"
    losetup -d "$l1" "$l2" 2>/dev/null
    mv "$tmp" "$IMG" || { say "cannot replace image"; return 1; }
    say "drive is now ${target} MB"
    do_local
}

do_wipe() {
    answer=${1:-}
    if [ "$answer" != "--yes" ]; then
        say "this deletes every file on the drive; repeat with: usb-share.sh wipe --yes"
        return 2
    fi
    if [ -e "$LINK" ]; then do_import || return 1; fi
    mounted && { do_unmount || return 1; }
    rm -f "$IMG"
    do_init "${2:-$DEF_MB}" || return 1
    do_local
}
do_status() {
    if mounted; then echo "local" >"$STATE"
    elif [ -e "$LINK" ] || [ -L "$LINK" ]; then echo exported >"$STATE"
    else echo none >"$STATE"; fi
    if [ -f "$IMG" ]; then
        # Android sh arithmetic is 32-bit; 4 GB overflows, so use awk (double).
        size_mb=$(stat -c %s "$IMG" 2>/dev/null | awk '{ printf "%.0f", $1 / 1048576 }')
        say "size:  ${size_mb:-0} MB"
    fi
    say "state: $(cat "$STATE" 2>/dev/null || echo none)"
    if mounted; then
        n=$(find "$MNT" -mindepth 1 -maxdepth 1 ! -name '.*' 2>/dev/null | wc -l | tr -d ' ')
        say "files: $n"
    fi
}
case "$1" in
    init)   do_init "$2" ;;
    local)  do_local ;;
    off|umount) do_unmount ;;
    sync)   do_sync "$2" ;;
    export) do_export "$2" ;;
    import) do_import ;;
    reset)  do_reset ;;
    resize) do_resize "$2" ;;
    wipe)   do_wipe "$2" "$3" ;;
    restore-usb) restore_usb ;;
    status|"") do_status ;;
    *) say "usage: usb-share.sh init|local|off|sync|export|import|reset|resize|wipe|status"; exit 2 ;;
esac
