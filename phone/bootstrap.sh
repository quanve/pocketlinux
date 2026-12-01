#!/system/bin/sh
# pocketlinux one-button installer, runs on the phone itself (root + Termux).
#
#   curl -fsSL <release>/pocketlinux-bootstrap.sh | su -c sh
#
# or, with payloads already on the phone:
#   su -c 'sh /data/local/tmp/pl-test/bootstrap.sh --payload /data/local/tmp/pl-test'
#
# Stages are idempotent; use --repair to redo the broken stages.
set -u
VERSION=${POCKETLINUX_VERSION:-1.0.0}
RELEASE=${POCKETLINUX_RELEASE:-https://github.com/quanve/pocketlinux/releases/download/v$VERSION}
WORK=${PL_WORK:-/data/local/tmp/pocketlinux-test}
PL=${PL_PAYLOAD:-$WORK/payload}
LOG=${PL_LOG:-/data/linux-test/install.log}
CH=${PL_CHROOT:-/data/linux-test/debian}
BIN=/data/linux-test/bin
TUX_DIR=/data/data/com.termux
REPAIR=0
PURGE=0
KEEP=0
PAYLOAD=
DO_UNINSTALL=0
NO_APP=0
NO_AGENT=0
NO_PLUGINS=0
NO_TERMUX=0
for arg in "$@"; do
    case "$arg" in
        --repair)     REPAIR=1 ;;
        --uninstall)  DO_UNINSTALL=1 ;;
        --purge)      PURGE=1 ;;
        --keep)       KEEP=1 ;;
        --no-app)     NO_APP=1 ;;
        --no-agent)   NO_AGENT=1 ;;
        --no-plugins) NO_PLUGINS=1 ;;
        --no-termux)  NO_TERMUX=1 ;;
        --payload=*)  PAYLOAD=${arg#--payload=} ;;
        --payload)    ;;
        *) ;;
    esac
done
# support "--payload DIR" (two arguments)
i=0
for arg in "$@"; do
    i=$((i+1))
    if [ "$arg" = "--payload" ]; then
        eval "PAYLOAD=\${$((i+1)):-}"
    fi
done
[ -n "$PAYLOAD" ] && PL=$PAYLOAD

TUX=$(stat -c %u "$TUX_DIR" 2>/dev/null)
mkdir -p "$(dirname "$LOG")" 2>/dev/null || true
log() { echo "[bootstrap] $*"; echo "$(date '+%F %T') bootstrap: $*" >>"$LOG" 2>/dev/null; }
die() { log "ERROR: $*"; exit 1; }
have() { command -v "$1" >/dev/null 2>&1; }

# Termux tools (curl, tar, jq) are not in the root PATH.
if [ -d "$TUX_DIR/files/usr/bin" ]; then
    PATH="$TUX_DIR/files/usr/bin:$PATH"
fi
export PATH

# toybox df has no -m on Android; ask for 1K blocks and convert.
free_mb() { df -Pk /data 2>/dev/null | awk 'NR==2{print int($4/1024)}'; }

# ---------------------------------------------------------------- preflight
preflight() {
    log "preflight"
    [ "$(id -u)" = 0 ] || die "run as root (su -c sh)"
    arch=$(getprop ro.product.cpu.abi 2>/dev/null)
    case "$arch" in
        arm64*|aarch64*) ;;
        *) die "unsupported architecture: $arch (arm64 required)" ;;
    esac
    sdk=$(getprop ro.build.version.sdk 2>/dev/null)
    [ "${sdk:-0}" -ge 30 ] || log "warning: Android API ${sdk:-?}, tested on 30+"
    [ -d "$TUX_DIR" ] || log "warning: Termux not found; shortcuts will be skipped"
    if have magisk || [ -x /data/adb/magisk/magisk ]; then
        log "Magisk $(magisk -V 2>/dev/null || /data/adb/magisk/magisk -V 2>/dev/null)"
    else
        log "warning: Magisk not found; root may not survive a reboot"
    fi
    fm=$(free_mb)
    [ -n "$fm" ] || fm=0
    if [ "$fm" -lt 2500 ]; then
        die "not enough free space on /data: ${fm} MB (need >= 2500 MB)"
    fi
    log "free space: ${fm} MB"
    bat=$(dumpsys battery 2>/dev/null | sed -n 's/.*level: \([0-9]*\).*/\1/p' | head -n1)
    st=$(dumpsys battery 2>/dev/null | sed -n 's/.*status: \([0-9]*\).*/\1/p' | head -n1)
    if [ -n "$bat" ] && [ "$bat" -lt 20 ] && [ "${st:-0}" != 2 ]; then
        die "battery ${bat}% and not charging (need >= 20%)"
    fi
    [ -n "$bat" ] && log "battery: ${bat}%${st:+ status=$st}"
    if pm list packages --user 0 2>/dev/null | grep -q 'dev.ukanth.ufirewall'; then
        log "AFWall+ detected; apt will use APT::Sandbox::User root"
    fi
    if pm list packages --user 0 2>/dev/null | grep -q 'com.termux'; then
        log "Termux package present"
    fi
}

check_network() {
    log "checking network"
    if have curl; then
        curl -fsS --max-time 15 -o /dev/null "$RELEASE/SHA256SUMS" && return 0
    fi
    if have wget; then
        wget -q -T 15 -O /dev/null "$RELEASE/SHA256SUMS" && return 0
    fi
    # Fall back to a plain reachability probe; the download step will report
    # the real error if the mirror is unreachable.
    ping -c 1 -W 3 8.8.8.8 >/dev/null 2>&1 && return 0
    return 1
}

fetch() {
    url=$1
    dest=$2
    log "download $url"
    if have curl; then
        curl -fL --retry 3 --connect-timeout 15 -o "$dest.part" "$url" || return 1
    elif have wget; then
        wget -O "$dest.part" "$url" || return 1
    else
        log "neither curl nor wget is available (install Termux or use --payload)"
        return 1
    fi
    mv "$dest.part" "$dest"
}

verify_sha() {
    file=$1
    sums=$2
    [ -f "$file" ] || return 1
    [ -f "$sums" ] || { log "warning: no SHA256SUMS, skipping checksum for $(basename "$file")"; return 0; }
    want=$(grep " $(basename "$file")\$" "$sums" | awk '{print $1}' | head -n1)
    [ -n "$want" ] || { log "warning: $(basename "$file") not in SHA256SUMS"; return 0; }
    if have sha256sum; then
        got=$(sha256sum "$file" | awk '{print $1}')
    else
        got=$(toybox sha256sum "$file" 2>/dev/null | awk '{print $1}')
    fi
    [ "$got" = "$want" ] || { log "checksum mismatch for $(basename "$file")"; return 1; }
    log "checksum ok: $(basename "$file")"
}

download_payload() {
    mkdir -p "$PL" || die "cannot create $PL"
    if [ ! -f "$PL/SHA256SUMS" ]; then
        fetch "$RELEASE/SHA256SUMS" "$PL/SHA256SUMS" || \
            log "warning: cannot download SHA256SUMS"
    fi
    # The app bundles the scripts, and --no-app means the APK is already here.
    bundled=0
    [ -f "$(dirname "$0")/install-on-phone.sh" ] && bundled=1
    for item in pocketlinux-scripts.tar.gz debian-rootfs-arm64-trixie.tar.gz \
                opencode-linux-arm64.tar.gz pocketlinux.apk; do
        if [ "$item" = "opencode-linux-arm64.tar.gz" ] && [ "$NO_AGENT" = 1 ]; then
            continue
        fi
        if [ "$item" = "pocketlinux.apk" ] && [ "$NO_APP" = 1 ]; then
            continue
        fi
        if [ "$item" = "pocketlinux-scripts.tar.gz" ] && [ "$bundled" = 1 ]; then
            continue
        fi
        if [ "$REPAIR" = 1 ] || [ ! -f "$PL/$item" ]; then
            if ! fetch "$RELEASE/$item" "$PL/$item"; then
                case "$item" in
                    debian-rootfs-arm64-trixie.tar.gz)
                        fetch "$RELEASE/debian-rootfs-arm64-trixie.tar.zst" \
                            "$PL/debian-rootfs-arm64-trixie.tar.zst" || \
                            die "cannot download rootfs (use --payload DIR with local files)"
                        ;;
                    *) die "cannot download $item (use --payload DIR with local files)" ;;
                esac
            fi
        fi
        if [ -f "$PL/$item" ]; then
            verify_sha "$PL/$item" "$PL/SHA256SUMS" || die "bad checksum: $item"
        elif [ -f "$PL/debian-rootfs-arm64-trixie.tar.zst" ]; then
            verify_sha "$PL/debian-rootfs-arm64-trixie.tar.zst" "$PL/SHA256SUMS" || \
                die "bad checksum: rootfs"
        else
            die "missing payload: $item"
        fi
    done
    # Normalise names expected by the on-device installer.
    [ -f "$PL/debian-rootfs-arm64-trixie.tar.zst" ] && \
        ln -sf debian-rootfs-arm64-trixie.tar.zst "$PL/debian-rootfs.tar.zst" 2>/dev/null || true
    [ -f "$PL/opencode-linux-arm64.tar.gz" ] && \
        ln -sf opencode-linux-arm64.tar.gz "$PL/opencode.tar.gz" 2>/dev/null || true
}

unpack_scripts() {
    # The app stages the scripts next to this bootstrap, so a no-PC install can
    # reuse them without downloading or unpacking a release archive.
    here=$(cd "$(dirname "$0")" 2>/dev/null && pwd)
    if [ -n "$here" ] && [ -f "$here/install-on-phone.sh" ]; then
        log "using bundled scripts from $here"
        for f in "$here"/*; do
            [ -f "$f" ] && cp "$f" "$PL/$(basename "$f")" 2>/dev/null || true
        done
        chmod 755 "$PL"/*.sh "$PL/pl-chroot" 2>/dev/null || true
        return 0
    fi
    if [ -f "$PL/install-on-phone.sh" ] && [ -f "$PL/pl-chroot" ]; then
        log "using unpacked scripts in $PL"
        return 0
    fi
    tar=$PL/pocketlinux-scripts.tar.gz
    [ -f "$tar" ] || die "scripts archive missing: $tar"
    log "unpacking scripts"
    rm -rf "$WORK/scripts"
    mkdir -p "$WORK/scripts"
    tar -xzf "$tar" -C "$WORK/scripts" || die "cannot unpack $tar"
    # Scripts may be packed flat or under phone/.
    if [ -f "$WORK/scripts/phone/install-on-phone.sh" ]; then
        SRC=$WORK/scripts/phone
    else
        SRC=$WORK/scripts
    fi
    for f in "$SRC"/*; do
        [ -f "$f" ] && cp "$f" "$PL/$(basename "$f")"
    done
    chmod 755 "$PL"/*.sh "$PL/pl-chroot" 2>/dev/null
}

# ---------------------------------------------------------------- app
install_app() {
    apk=$1
    [ -f "$apk" ] || { log "warning: APK missing, skipping"; return 0; }
    log "installing Android app"
    if ! pm install -r "$apk" 2>&1 | tail -n 2; then
        log "warning: pm install failed; install the APK manually"
        return 0
    fi
    uid=$(pm list packages --user 0 -U dev.quanve.pocketlinux.test 2>/dev/null \
        | sed -n 's/.*uid:\([0-9]*\).*/\1/p')
    if [ -n "$uid" ]; then
        log "app uid: $uid"
        magisk --sqlite "INSERT OR REPLACE INTO policies (uid,policy,until,logging,notification) VALUES ($uid,2,0,1,1);" \
            >/dev/null 2>&1 || \
            log "warning: grant root to pocketlinux manually in Magisk (uid $uid)"
    fi
    am force-stop dev.quanve.pocketlinux.test >/dev/null 2>&1 || true
}

# ---------------------------------------------------------------- uninstall
uninstall() {
    log "uninstalling pocketlinux"
    # Unmount the chroot before deleting it: rm -rf on a bind-mounted /dev would
    # delete Android's device nodes.
    grep " $CH" /proc/mounts 2>/dev/null | awk '{print $2}' | sort -r | \
        while IFS= read -r m; do
            umount -l "$m" 2>/dev/null || umount "$m" 2>/dev/null || true
        done
    if grep -q " $CH" /proc/mounts 2>/dev/null; then
        die "cannot uninstall: chroot is still mounted"
    fi
    [ "$PURGE" = 1 ] && { log "removing the share image"; rm -f /data/linux-test/share.img; }
    if [ -f /data/local/tmp/ocserve-test.pid ]; then
        kill "$(cat /data/local/tmp/ocserve-test.pid)" 2>/dev/null || true
    fi
    rm -f /data/local/tmp/ocserve-test.pid /data/local/tmp/ocserve-test.log
    rm -rf "$CH" "$BIN" /data/linux-test/.debian-chroot-installed \
        /data/linux-test/plugins-ui
    rm -f /data/adb/service.d/00-pocketlinux-test.sh
    if [ -n "$TUX" ]; then
        for c in linux-test pl-test zapret-test usb-hid-test pcmount-test pcumount-test; do
            rm -f "$TUX_DIR/files/usr/bin/$c"
        done
        rm -f "$TUX_DIR/files/home/.shortcuts/zapret-toggle-test"
        rm -f "$TUX_DIR/files/home/.ssh/pocketlinux-test.pub"
    fi
    if [ "$PURGE" = 1 ]; then
        pm uninstall dev.quanve.pocketlinux.test >/dev/null 2>&1 || true
    fi
    rm -rf "$WORK"
    log "uninstalled (share image kept unless --purge)"
}

# ---------------------------------------------------------------- main
preflight

if [ "$DO_UNINSTALL" = 1 ]; then
    uninstall
    exit 0
fi

if [ -z "$PAYLOAD" ]; then
    check_network || die "no network; pass --payload DIR with pre-downloaded files"
    download_payload
fi
[ -f "$PL/debian-rootfs.tar.gz" ] || [ -f "$PL/debian-rootfs.tar.zst" ] || \
    ls "$PL"/debian-rootfs-*.tar.* >/dev/null 2>&1 || die "rootfs payload missing in $PL"
if [ "$NO_AGENT" = 0 ]; then
    [ -f "$PL/opencode.tar.gz" ] || [ -f "$PL/opencode-linux-arm64.tar.gz" ] || \
        die "opencode payload missing in $PL"
fi

unpack_scripts
[ -f "$PL/install-on-phone.sh" ] || die "install-on-phone.sh missing in the scripts archive"

log "running the on-device installer"
set --
[ "$REPAIR" = 1 ] && set -- "$@" --repair
[ "$NO_AGENT" = 1 ] && set -- "$@" --no-agent
[ "$NO_PLUGINS" = 1 ] && set -- "$@" --no-plugins
[ "$NO_TERMUX" = 1 ] && set -- "$@" --no-termux
sh "$PL/install-on-phone.sh" "$@" || die "installer failed"

if [ "$NO_APP" = 1 ]; then
    log "skipping Android app (already running)"
else
    install_app "$PL/pocketlinux.apk"
fi

# A copy of the bootstrap stays on the phone for `pl repair` / `pl uninstall`.
mkdir -p "$BIN"
cp "$PL/bootstrap.sh" "$BIN/bootstrap.sh" 2>/dev/null || \
    cp "$0" "$BIN/bootstrap.sh" 2>/dev/null || true
chmod 755 "$BIN/bootstrap.sh" 2>/dev/null || true

log "verify"
"$BIN/mount-chroot.sh" >/dev/null 2>&1 || true
if [ "$NO_AGENT" = 0 ]; then
    "$BIN/pl-chroot" /bin/bash -lc 'opencode --version' || log "warning: opencode check failed"
fi
"$BIN/pl-chroot" /bin/bash -lc '. /etc/os-release; echo "Debian: $PRETTY_NAME"' || true
"$BIN/status.sh" 2>/dev/null | sed 's/^/  /'

if [ "$KEEP" != 1 ] && [ -z "$PAYLOAD" ]; then
    log "cleaning $WORK"
    rm -rf "$WORK"
fi
log "done"
