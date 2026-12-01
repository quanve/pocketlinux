#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
serial=$(pc/check-device.sh)
adb -s "$serial" shell "su -c 'chroot /data/linux-test/debian /usr/bin/env -i HOME=/root PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin TMPDIR=/tmp DEBIAN_FRONTEND=noninteractive apt-get -y -o Acquire::ForceIPv4=true -o APT::Sandbox::User=root install tshark aircrack-ng macchanger sqlmap hydra john'" 2>&1 | tail -20
adb -s "$serial" shell "su -c 'TMPDIR=/tmp HOME=/root chroot /data/linux-test/debian /bin/bash -lc \"for t in nmap tshark aircrack-ng iw tcpdump ssh sshfs nikto sqlmap hydra john macchanger; do printf \\\"%-12s %s\\n\\\" \\\$t \\\$(command -v \\\$t || echo MISSING); done\"'"
