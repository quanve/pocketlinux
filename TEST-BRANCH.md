# Test branch isolation

This branch (`todo/backlog`) is a **test** contour. It must not overwrite or
break the working pocketlinux installation that already lives on the phone.

Everything that identifies the installation is therefore different here:

| Thing | Working build (on the phone now) | Test build (this branch) |
|---|---|---|
| Android package | `dev.quanve.phonelab` | `dev.quanve.pocketlinux.test` |
| App label | phone-lab | pocketlinux test |
| Root | `/data/linux` | `/data/linux-test` |
| Debian chroot | `/data/linux/debian` | `/data/linux-test/debian` |
| Helpers | `/data/linux/bin` | `/data/linux-test/bin` |
| Share image | `/data/linux/share.img` | `/data/linux-test/share.img` |
| Share label | `POCKETLINUX` | `POCKETLINUXTEST` |
| Boot service | `00-phone-lab.sh` | `00-pocketlinux-test.sh` |
| Termux commands | `linux`, `pl`, `zapret`, `usb-hid`, `pcmount`, `pcumount` | same names with `-test` |
| opencode port | 4096 | 4097 |
| PC bridge data/control | 4444 / 4445 | 4454 / 4455 |
| adb reverse (SSHFS) | 2222 | 2223 |
| Temp/PID/log files | `/data/local/tmp/<name>` | `/data/local/tmp/<name>-test` |
| Payload staging | `/data/local/tmp/pl` | `/data/local/tmp/pl-test` |
| App installer staging | — | `/data/local/tmp/pocketlinux-test-install` |
| App preferences | `phone-lab` | `pocketlinux-test` |

The test chroot is completely independent: it has its own rootfs, its own
`share.img`, its own opencode server and its own boot service. The working
installation and its running opencode server are never touched.

## Install the test build

```sh
# from this branch
./pc/build-app.sh
./pc/install-app.sh
```

The phone gets a second launcher icon, **pocketlinux test**. It can be installed
next to the working app and removed without affecting it.

The app's **Setup** screen installs the test environment with one button; the
bundled scripts are staged in `/data/local/tmp/pocketlinux-test-install`.

On the phone use the `-test` commands:

```sh
pl-test status
linux-test
pl-test share status
pl-test doctor
```

On a fresh phone the test environment is installed into `/data/linux-test` by:

```sh
./pc/install-module.sh debian-chroot
```

or, without a PC, by the test bootstrap:

```sh
curl -fsSL <test-release>/pocketlinux-bootstrap.sh | su -c sh
```

## What is test-only

The following changes exist only to isolate the test build and must be reverted
(or deliberately kept) before merging this branch into `main`:

- `applicationId` / `versionName` suffix in `app/app/build.gradle.kts`;
- `/data/linux-test` paths and `*-test` file/command/port names;
- `TEST-BRANCH.md` and the test notes in `TODO.md`.

When `main` is rebranded from `phone-lab` to `pocketlinux`, the test package and
the working package must still differ (`dev.quanve.pocketlinux` vs
`dev.quanve.pocketlinux.test`).

The functional changes (installer, bootstrap, retry logic, UDC detection,
share resize/reset, doctor, etc.) are intended for `main` and survive the merge.
