#!/system/bin/sh
# On-device installer for the Debian chroot. Used by the PC installer and by
# phone/bootstrap.sh (no-PC mode). Idempotent: completed stages are skipped.
#
#   sh install-on-phone.sh [--repair] [--no-agent] [--no-plugins] [--no-termux]
set -u
PL=${PL_PAYLOAD:-/data/local/tmp/pl-test}
CH=${PL_CHROOT:-/data/linux-test/debian}
BIN=/data/linux-test/bin
LOG=${PL_LOG:-/data/linux-test/install.log}
REPAIR=0
NO_AGENT=0
NO_PLUGINS=0
NO_TERMUX=0
for arg in "$@"; do
    case "$arg" in
        --repair)     REPAIR=1 ;;
        --no-agent)   NO_AGENT=1 ;;
        --no-plugins) NO_PLUGINS=1 ;;
        --no-termux)  NO_TERMUX=1 ;;
    esac
done
TUX=$(stat -c %u /data/data/com.termux 2>/dev/null)
mkdir -p "$(dirname "$LOG")" 2>/dev/null || true
log() { echo "[install] $*"; echo "$(date '+%F %T') $*" >>"$LOG" 2>/dev/null; }
fail() { log "ERROR: $*"; exit 1; }

if [ ! -x "$BIN/pl-chroot" ]; then
    mkdir -p "$BIN"
    [ -f "$PL/pl-chroot" ] && cp "$PL/pl-chroot" "$BIN/pl-chroot"
    chmod 755 "$BIN/pl-chroot" 2>/dev/null
fi
run_chroot() {
    if [ -x "$BIN/pl-chroot" ]; then
        "$BIN/pl-chroot" "$@"
    else
        env -i PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin \
            HOME=/root TMPDIR=/tmp DEBIAN_FRONTEND=noninteractive chroot "$CH" "$@"
    fi
}

# Remove a directory without ever descending into a bind mount. `rm -rf` on a
# mountpoint happily recurses into the mounted filesystem, so a chroot with
# /dev bind-mounted would delete Android's own device nodes. Unmount everything
# below the directory first, and refuse to delete if anything is still mounted.
remove_tree() {
    dir=$1
    grep " $dir" /proc/mounts 2>/dev/null | awk '{print $2}' | sort -r |         while IFS= read -r m; do
            umount -l "$m" 2>/dev/null || umount "$m" 2>/dev/null || true
        done
    if grep -q " $dir" /proc/mounts 2>/dev/null; then
        log "warning: $dir still has mounted filesystems; refusing to delete"
        return 1
    fi
    rm -rf "$dir"
}

unmount_chroot() {
    grep " $CH" /proc/mounts 2>/dev/null | awk '{print $2}' | sort -r |         while IFS= read -r m; do
            umount -l "$m" 2>/dev/null || umount "$m" 2>/dev/null || true
        done
}

remove_rootfs() {
    remove_tree "$CH"
}

find_rootfs() {
    for f in "$PL"/debian-rootfs.tar.gz "$PL"/debian-rootfs.tar.zst \
             "$PL"/debian-rootfs-*.tar.gz "$PL"/debian-rootfs-*.tar.zst; do
        [ -f "$f" ] && { echo "$f"; return 0; }
    done
    return 1
}

extract_rootfs() {
    src=$1
    log "extracting rootfs from $src"
    remove_tree "$CH"; mkdir -p "$CH"
    case "$src" in
        *.zst|*.zstd)
            if command -v zstd >/dev/null 2>&1; then
                zstd -dc "$src" | tar -xf - -C "$CH" || return 1
            elif command -v unzstd >/dev/null 2>&1; then
                unzstd -c "$src" | tar -xf - -C "$CH" || return 1
            else
                log "zstd is not installed; use the .tar.gz payload"
                return 1
            fi
            ;;
        *) tar -xzf "$src" -C "$CH" || return 1 ;;
    esac
}

# --- stage: rootfs ---------------------------------------------------------
if [ "$REPAIR" = 1 ] || [ ! -f "$CH/etc/debian_version" ]; then
    ROOTFS=$(find_rootfs) || fail "rootfs tarball not found in $PL"
    extract_rootfs "$ROOTFS" || fail "could not extract $ROOTFS"
else
    log "rootfs already present ($(cat "$CH/etc/debian_version"))"
fi

log "installing host scripts"
for f in mount-chroot.sh mount-pc.sh mount-pc-net.sh umount-pc.sh enter.sh status.sh zapret \
         usb-hid.sh hid-daemon.sh hid-loop.py ocserve-start.sh ocserve-stop.sh usb-share.sh \
         pc-bridge.sh pl-chroot; do
    if [ -f "$PL/$f" ]; then
        cp "$PL/$f" "$BIN/$f" || fail "cannot install $f"
        chmod 755 "$BIN/$f"
    fi
done
"$BIN/mount-chroot.sh" || log "warning: mount-chroot reported an error"

# debootstrap's second stage probes /dev/null. The bind mount normally brings it
# in, but a half-mounted rootfs can miss it; create the few nodes it needs.
for node in null:1:3 zero:1:5 urandom:1:9 random:1:8; do
    name=${node%%:*}
    rest=${node#*:}
    major=${rest%%:*}
    minor=${rest##*:}
    [ -e "$CH/dev/$name" ] || mknod -m 666 "$CH/dev/$name" c "$major" "$minor" 2>/dev/null || true
done

mkdir -p "$CH/mnt/pc" 2>/dev/null || true
printf '#!/bin/sh\nexit 101\n' > "$CH/usr/sbin/policy-rc.d"
chmod 755 "$CH/usr/sbin/policy-rc.d"
echo 'nameserver 8.8.8.8' > "$CH/etc/resolv.conf"
echo 'nameserver 1.1.1.1' >> "$CH/etc/resolv.conf"
printf '127.0.0.1 localhost\n127.0.1.1 debian\n' > "$CH/etc/hosts"

# Android firewalls (e.g. AFWall+) deny network access to the _apt user.
mkdir -p "$CH/etc/apt/apt.conf.d"
printf 'APT::Sandbox::User "root";\nAcquire::Retries "3";\n' \
    > "$CH/etc/apt/apt.conf.d/99-pocketlinux-sandbox"

# --- stage: helpers --------------------------------------------------------
if [ -f "$PL/debian-helpers.tar" ]; then
    log "installing Debian CLI helpers"
    tar -xf "$PL/debian-helpers.tar" -C "$CH" || fail "cannot unpack helpers"
    chown -R root:root "$CH/usr/local/sbin" "$CH/usr/local/bin" "$CH/root/.bashrc" \
        "$CH/root/.config/opencode/skills" 2>/dev/null
    chmod 755 "$CH"/usr/local/sbin/* "$CH"/usr/local/bin/* 2>/dev/null
    rm -f "$CH/etc/sudoers.d/pocketlinux"
fi

# --- stage: debootstrap second stage --------------------------------------
if [ "$REPAIR" = 1 ] || [ ! -f "$CH/.second-stage-done" ]; then
    log "debootstrap second stage"
    run_chroot /debootstrap/debootstrap --second-stage || fail "second stage failed"
    touch "$CH/.second-stage-done"
fi

# --- stage: apt ------------------------------------------------------------
apt_update() {
    run_chroot /usr/bin/apt-get -y \
        -o Acquire::ForceIPv4=true -o Acquire::Retries=3 \
        -o APT::Update::Error-Mode=any update
}
apt_install() {
    run_chroot /usr/bin/apt-get -y \
        -o Acquire::ForceIPv4=true -o Acquire::Retries=3 \
        -o Dpkg::Options::=--force-confold install "$@"
}
if [ "$REPAIR" = 1 ] || [ ! -f "$CH/.stage-apt" ]; then
    log "apt update/install"
    i=0
    until apt_update; do
        i=$((i+1))
        [ $i -ge 3 ] && fail "apt-get update failed after 3 attempts"
        log "apt update failed, retry $i/3"
        sleep 5
    done
    i=0
    until apt_install \
        curl ca-certificates git ripgrep unzip less nano tmux htop procps \
        iproute2 iw nmap tcpdump net-tools dnsutils netcat-openbsd socat rsync \
        whois traceroute mtr-tiny usbutils wireless-tools arp-scan hping3 \
        python3 python3-pip file jq tree zstd xz-utils sshfs fuse3 openssh-client \
        tzdata sudo; do
        i=$((i+1))
        [ $i -ge 3 ] && fail "apt-get install failed after 3 attempts"
        log "apt install failed, retry $i/3"
        run_chroot /usr/bin/apt-get -y -f install || true
        sleep 5
    done
    touch "$CH/.stage-apt"
else
    log "apt stage already done"
fi

if ! run_chroot /usr/bin/id lab >/dev/null 2>&1; then
    log "creating user lab"
    run_chroot /usr/sbin/useradd -m -s /bin/bash lab || fail "useradd failed"
    run_chroot /usr/bin/passwd -d lab >/dev/null 2>&1 || true
fi

# --- stage: plugins --------------------------------------------------------
if [ "$NO_PLUGINS" = 0 ] && [ -f "$PL/plugins.tar" ]; then
    log "installing plugins"
    PLUGDIR=$CH/usr/local/lib/pocketlinux/plugins
    if [ "$REPAIR" = 1 ]; then rm -rf "$PLUGDIR"; fi
    mkdir -p "$PLUGDIR"
    tar -xf "$PL/plugins.tar" -C "$PLUGDIR" || fail "cannot unpack plugins"
    chown -R root:root "$PLUGDIR"
    find "$PLUGDIR" -name run -exec chmod 755 {} \;
    find "$PLUGDIR" -name install.sh -exec chmod 755 {} \;
    for d in "$PLUGDIR"/*/; do
        [ -f "$d/plugin.conf" ] || continue
        name=$(basename "$d")
        if [ -f "$d/skill/SKILL.md" ]; then
            mkdir -p "$CH/root/.config/opencode/skills/$name"
            cp "$d/skill/SKILL.md" "$CH/root/.config/opencode/skills/$name/SKILL.md"
            chown -R root:root "$CH/root/.config/opencode/skills/$name"
        fi
        if [ -f "$d/install.sh" ]; then
            log "plugin $name: install"
            run_chroot /bin/sh "/usr/local/lib/pocketlinux/plugins/$name/install.sh" || \
                log "plugin $name: install failed"
        fi
        if [ -d "$d/app" ]; then
            # A copy for the app's hot-reload directory: drop a plugin here and
            # it appears in the UI without rebuilding the APK.
            UIROOT=/data/linux-test/plugins-ui
            mkdir -p "$UIROOT/$name"
            cp -R "$d/app/." "$UIROOT/$name/" 2>/dev/null || true
            chown -R "${TUX:-0}:${TUX:-0}" "$UIROOT" 2>/dev/null || true
        fi
    done
fi

# --- stage: ssh key --------------------------------------------------------
mkdir -p "$CH/root/.ssh"
chmod 700 "$CH/root/.ssh"
if [ -f "$PL/pocketlinux_key" ]; then
    cp "$PL/pocketlinux_key" "$CH/root/.ssh/id_ed25519"
elif [ ! -f "$CH/root/.ssh/id_ed25519" ]; then
    log "generating SSH key for the chroot"
    run_chroot /usr/bin/ssh-keygen -q -t ed25519 -N '' \
        -C "pocketlinux@$(getprop ro.product.model 2>/dev/null || echo phone)" \
        -f /root/.ssh/id_ed25519 || log "warning: ssh-keygen failed"
fi
chmod 600 "$CH/root/.ssh/id_ed25519" 2>/dev/null || true
chmod 644 "$CH/root/.ssh/id_ed25519.pub" 2>/dev/null || true
if [ -f "$CH/root/.ssh/id_ed25519.pub" ] && [ -n "$TUX" ]; then
    # Make the public key available to the user for PC setup.
    mkdir -p /data/data/com.termux/files/home/.ssh 2>/dev/null
    cp "$CH/root/.ssh/id_ed25519.pub" \
        /data/data/com.termux/files/home/.ssh/pocketlinux-test.pub 2>/dev/null || true
    chown -R "$TUX:$TUX" /data/data/com.termux/files/home/.ssh 2>/dev/null || true
fi

# --- stage: opencode -------------------------------------------------------
if [ "$NO_AGENT" = 0 ] && { [ -f "$PL/opencode.tar.gz" ] || [ -f "$PL/opencode-linux-arm64.tar.gz" ]; }; then
    OC_TAR=$PL/opencode.tar.gz
    [ -f "$OC_TAR" ] || OC_TAR=$PL/opencode-linux-arm64.tar.gz
    if [ "$REPAIR" = 1 ] || [ ! -x "$CH/usr/local/bin/opencode" ] || \
       ! run_chroot /usr/local/bin/opencode --version 2>/dev/null | grep -q '^opencode v2'; then
        log "installing opencode 2.x"
        tar -xzf "$OC_TAR" -C "$CH/usr/local/bin" || fail "cannot unpack opencode"
        chmod 755 "$CH/usr/local/bin/opencode"
        chown root:root "$CH/usr/local/bin/opencode"
    fi
elif [ "$NO_AGENT" = 0 ] && [ ! -x "$CH/usr/local/bin/opencode" ]; then
    log "warning: opencode payload missing; run bootstrap with --download"
fi

mkdir -p "$CH/home/lab/.config/opencode"
if [ ! -f "$CH/home/lab/.config/opencode/opencode.json" ]; then
    printf '{\n  "$schema": "https://opencode.ai/config.json"\n}\n' \
        > "$CH/home/lab/.config/opencode/opencode.json"
fi
chown -R 1000:1000 "$CH/home/lab/.config" 2>/dev/null

# --- stage: boot service ---------------------------------------------------
mkdir -p /data/adb/service.d
if [ -f "$PL/service.sh" ]; then
    cp "$PL/service.sh" /data/adb/service.d/00-pocketlinux-test.sh
    chmod 755 /data/adb/service.d/00-pocketlinux-test.sh
fi

# --- stage: Termux commands ------------------------------------------------
if [ -n "$TUX" ] && [ "$NO_TERMUX" = 0 ]; then
    log "installing Termux commands (linux-test, pl-test, zapret-test, usb-hid-test, pcmount-test, pcumount-test)"
    for pair in "termux-linux.sh:linux-test" "termux-usb-hid.sh:usb-hid-test" "termux-zapret.sh:zapret-test" \
                "termux-pcmount.sh:pcmount-test" "termux-pcumount.sh:pcumount-test" "termux-pl.sh:pl-test"; do
        src=${pair%%:*}; dst=${pair##*:}
        [ -f "$PL/$src" ] || continue
        cp "$PL/$src" "/data/data/com.termux/files/usr/bin/$dst"
        chmod 755 "/data/data/com.termux/files/usr/bin/$dst"
        chown "$TUX:$TUX" "/data/data/com.termux/files/usr/bin/$dst"
    done
    mkdir -p /data/data/com.termux/files/home/.shortcuts
    printf '#!/data/data/com.termux/files/usr/bin/sh\n/data/linux-test/bin/zapret toggle\n' \
        > /data/data/com.termux/files/home/.shortcuts/zapret-toggle-test
    chmod 755 /data/data/com.termux/files/home/.shortcuts/zapret-toggle-test
    chown -R "$TUX:$TUX" /data/data/com.termux/files/home/.shortcuts
fi

touch /data/linux-test/.debian-chroot-installed "$CH/.debian-chroot-installed"
log "done"
"$BIN/status.sh"
