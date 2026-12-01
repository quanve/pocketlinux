#!/system/bin/sh
# Mount the Debian chroot. Safe to run repeatedly.
CH=${PL_CHROOT:-/data/linux-test/debian}
mounted() { grep -q " $1 " /proc/mounts; }
mkdir -p "$CH" "$CH/proc" "$CH/sys" "$CH/dev" "$CH/dev/pts" "$CH/run" "$CH/mnt/pc"

mounted "$CH/proc" || mount -t proc proc "$CH/proc"
mounted "$CH/sys"  || mount -t sysfs sysfs "$CH/sys"

# /dev must be bind-mounted first. The mountpoint for dev/shm has to exist in
# the *source* /dev, otherwise mkdir below the bind mount is not visible / is
# rejected. Create /dev/shm on Android once (tmpfs) and share it.
mkdir -p /dev/shm 2>/dev/null || true
mounted "$CH/dev" || mount --bind /dev "$CH/dev"
mkdir -p "$CH/dev/pts"
mounted "$CH/dev/pts" || mount --bind /dev/pts "$CH/dev/pts"
if ! mounted "$CH/dev/shm"; then
    if [ -d /dev/shm ]; then
        mount --bind /dev/shm "$CH/dev/shm" 2>/dev/null || \
            mount -t tmpfs -o mode=1777,size=256m tmpfs "$CH/dev/shm"
    else
        mkdir -p "$CH/dev/shm"
        mount -t tmpfs -o mode=1777,size=256m tmpfs "$CH/dev/shm"
    fi
fi
mounted "$CH/run" || mount -t tmpfs -o mode=0755,size=64m tmpfs "$CH/run"
