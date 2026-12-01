# pocketlinux

Turn an Android phone into a pocket Linux workstation with a Debian chroot, an
opencode agent, USB HID keyboard/mouse, a PC bridge, and a USB flash-drive mode.

The phone stays an ordinary Android device. Everything is installed as files and
Magisk modules; the ROM and the vendor partition are not modified.

## What it does

- **Debian 13 arm64 chroot** as the primary Linux environment.
- **opencode v2** server and Android client for agent sessions.
- **PC bridge**: run commands on a Linux or Windows PC from the phone over the
  shared network; bootstrap it with USB HID when there is no network.
- **USB HID**: type text and move the mouse on a connected PC.
- **USB share**: expose a FAT32 image as a normal `POCKETLINUX` flash drive, with
  MTP and adb restored automatically on import.
- **zapret control** for a separately installed zapret Magisk module.
- **Plugins**: add a command, an agent skill, a prompt mode, or app UI without
  editing the core.

## Requirements

- Phone: realme RMX3834 (realme Note 50) with LineageOS 23.x GSI, Android 16,
  Magisk root, and Termux.
- PC: Linux with `adb`, `bash`, `tar`, and SSH; or Windows with `adb` and
  PowerShell 5.1+ for the flash kit.
- Build host for the Android app: JDK 21, Android SDK 35, Gradle 8.11.
- Build host for the Debian rootfs: `debootstrap`, `tar`, and network access.
- Exactly one phone connected over USB while installing. `pc/check-device.sh`
  refuses to touch any other device.

## Quick start

```sh
git clone https://github.com/quanve/pocketlinux.git pocketlinux
cd pocketlinux
./install.sh
```

`./install.sh` installs the Debian chroot, USB HID helpers, the zapret wrapper,
and the Android app. It builds the app first if the APK is missing.

### Install from the app (no PC, no commands)

Open the app and use the **Setup** screen. It checks root, the installation
files, free space and the battery, then installs everything with one **INSTALL**
button. The screen shows a plain-language progress bar and the phone stays awake.
The same screen offers **Repair** and **Uninstall**, and it opens automatically
on a phone where the environment is not installed yet.

The installer scripts are bundled in the APK, so the app does not need Termux or
a network connection when the release files are already on the phone
(`Download/pocketlinux-test`, `/data/local/tmp/pl-test`, …).

### On-device install without a PC

A release can carry all payloads, so the phone installs itself with one command
from Termux (root required):

```sh
curl -fsSL https://github.com/quanve/pocketlinux/releases/latest/download/pocketlinux-bootstrap.sh \
  | su -c sh
```

The bootstrap checks root, architecture, Android API, free space, battery,
network, Termux and Magisk, downloads the payloads, verifies `SHA256SUMS`,
installs the chroot and the APK, and keeps stage markers so a re-run continues
where it stopped. Useful variants:

```sh
su -c 'sh /data/local/tmp/pl-test/bootstrap.sh --payload /data/local/tmp/pl-test'
su -c 'sh /data/linux-test/bin/bootstrap.sh --repair --payload /data/local/tmp/pl-test'
su -c 'sh /data/linux-test/bin/bootstrap.sh --uninstall'
```

Then connect the PC:

```sh
./pc/connect.sh
```

On the phone, open Termux:

```sh
linux
cd /mnt/pc
opencode
```

`./pc/disconnect.sh` tears the channel down.

## Installation components

```sh
./install.sh                  # Debian + HID + zapret wrapper + app
./install.sh debian app       # selected components
./install.sh pocket           # optional network/security tools
./install.sh --list
./install.sh --uninstall app
```

The same components can be managed directly:

```sh
./pc/install-module.sh debian-chroot
./pc/install-module.sh usb-hid
./pc/install-module.sh zapret-toggle
./pc/install-module.sh android-app
./pc/install-module.sh pocket-tools
./pc/uninstall-module.sh <name>
```

### Debian rootfs and opencode

`modules/debian-chroot/install.sh` expects prebuilt payloads:

```sh
./pc/build-debian-rootfs.sh
```

The opencode arm64 release is expected at
`$PL_STORAGE/build/opencode-linux-arm64.tar.gz` (`PL_STORAGE` defaults to
`/storage/pocketlinux` or `~/Disk/pocketlinux`, falling back to the existing
`/storage/phone-lab` / `~/Disk/phone-lab` directory). Override `PL_STORAGE` to
use another location.

### Android app

```sh
./pc/build-app.sh
./pc/install-app.sh
```

The debug APK is written to
`app/app/build/outputs/apk/debug/app-debug.apk`.

### zapret

`modules/zapret-toggle` installs only the `zapret` wrapper and a Termux widget
shortcut. The zapret Magisk module itself must be installed separately. After
that:

```sh
pl zapret on|off|status
```

## Daily use

Inside Termux or the Debian chroot:

```sh
pl status
pl zapret on|off|status
pl hid "hello"
pl pcmount user@host
pl pcumount
pl share status|local|sync [dir]|export [dir]|import|reset|off
pl plugins
pl <plugin> [args]
```

The app exposes the same features as screens: Status, Agent, Zapret, USB HID,
PC channel, Terminal, and Output. The Agent screen talks to the local opencode
HTTP API on `127.0.0.1:4096`.

## PC bridge

`pc/connect.sh` sets up `adb reverse tcp:2222 tcp:22` and mounts the PC home
directory into the chroot with SSHFS. From the chroot, `pcsh` runs commands on
the PC:

```sh
pcsh status
pcsh "uname -a"
pcsh -t 30 "systemctl --failed"
```

For a PC without adb, use the same network:

```sh
pcmount user@PC_IP
```

The bridge is installed as a boot service and listens on the phone at
`192.168.0.3:4444` by default.

## USB share

The share is a 4 GB FAT32 image at `/data/linux/share.img`, label `POCKETLINUX`.
Only one side writes at a time:

```sh
share status
share export /root/work      # phone -> PC; MTP and adb turn off
share import                 # PC -> phone; MTP and adb return
share reset                  # recover USB if adb/MTP did not return
```

After `import`, the script checks that the USB gadget is really bound and retries
with `svc usb resetUsbGadget` if needed, so a cable replug is usually not
required. The same recovery is available as `RECOVER USB CONNECTION` in the
app's SHARE → Advanced section.

The agent has the `usb-share` skill and can manage the drive itself.

## Plugins

A plugin is a directory under `plugins/`:

```text
plugins/<name>/
├── plugin.conf          # NAME and DESCRIPTION
├── run                  # executable; receives arguments after `pl <name>`
├── install.sh           # optional; runs inside the chroot
├── skill/SKILL.md       # optional; installed as an opencode skill
└── app/plugin.json      # optional; adds UI to the Android app
```

Example:

```sh
pl example hello
```

To add a feature:

1. Copy `plugins/example` to `plugins/<name>`.
2. Edit `plugin.conf` and `run`.
3. Add `skill/SKILL.md` if the agent should discover it.
4. Run `./install.sh debian` again to deploy plugins and skills.

Plugins are installed to `/usr/local/lib/pocketlinux/plugins/<name>` inside the
chroot. Skills are installed to `/root/.config/opencode/skills/<name>`.

### App UI extensions

A plugin can add UI to the Android app without touching the Kotlin sources. Put
a manifest in `plugins/<name>/app/plugin.json`; the Gradle task `syncPluginUi`
packages every `plugins/*/app/` tree into the APK as `assets/plugins/<name>/`,
and the app renders it generically.

```json
{
  "id": "lean",
  "name": "LEAN",
  "description": "Autonomous low-traffic mode",
  "agent": {
    "toggle": {
      "label": "LEAN",
      "offLabel": "NORMAL",
      "default": false,
      "instruction": "instruction.md",
      "decisionRule": "Do not ask questions; pick the simplest option.",
      "hint": "Shown under the task field when the toggle is on."
    },
    "newAction": {
      "label": "FILES ARE ON THE SHARE",
      "task": "Text inserted into the task field",
      "enableToggle": true
    }
  }
}
```

- `toggle` adds a chip to the Agent bar. Turning it on attaches `instruction.md`
  to the current session as a durable opencode instruction under the key
  `plugin.<id>`, so it also applies to messages sent later. Turning it off
  removes the entry.
- `decisionRule` replaces the `{{decision_rule}}` placeholder in the prompt
  template for new sessions while the toggle is on.
- `newAction` adds a button on NEW that fills the task field; `enableToggle`
  switches the plugin's toggle on at the same time.
- `app/` is optional. A plugin without it is shell-only (`pl <name>` works, the
  app shows nothing).
- Plugin UI is packaged at build time: rebuild and reinstall the APK after
  changing `app/`. Runtime hot-loading is not implemented.

Private plugins can be kept out of git. Add the directory to `.gitignore`;
use `git add -f` only when you intend to publish it.

## Flash kit

The flash kit is a self-contained copy for a PC without git:

```sh
./pc/sync-flash.sh --payload
```

It regenerates `flash/` from the sources, refreshes `CHECKSUMS.txt`, and writes
`$PL_STORAGE/images/pocketlinux-flash.zip`. The generated `flash/phone`,
`flash/termux`, `flash/plugins`, and payload files are not tracked in git.

Linux PC:

```sh
cd flash/pc/linux
./install-phone.sh
./connect-adb.sh
```

Windows PC:

```powershell
cd flash\pc\windows
powershell -ExecutionPolicy Bypass -File .\install-phone.ps1
```

## Repository layout

```text
app/              Android app (Kotlin + Jetpack Compose)
modules/          installable components
pc/               host-side scripts and PC bootstrap
phone/            scripts installed on the phone and inside Debian
plugins/          optional features and agent skills
flash/            generated offline kit
install.sh        unified installer
```

## Security

- The app receives permanent root in Magisk. Install it only on your own phone.
- Private keys (`pc/pocketlinux_key`, `flash/keys/pocketlinux_key`) are ignored by
  git. Never publish them.
- The opencode server binds to `127.0.0.1` and uses basic auth. The password is
  stored in `/data/linux/debian/root/.config/pocketlinux/server-password`.
- The PC bridge listens on the local network. Use it only on trusted networks.
- Destructive agent actions require explicit confirmation.

## Hardware limits

- Wi-Fi `sprd-wlan`: no monitor mode or packet injection (scan/AP/P2P only).
- The kernel has no CIFS/NFS support; use FUSE/SSHFS instead.
- The USB gadget may rebind itself, so adb can disappear for a few seconds.
  Reconnect the cable or run `./pc/connect.sh` again.
- MTP notifications may be missing on some GSIs even when MTP works.

## License

MIT. See `LICENSE`.
