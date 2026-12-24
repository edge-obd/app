#!/bin/bash
# Installs or updates the Edge logger. Keeps existing settings and trips. Works without internet.
set -euo pipefail
[ "$(id -u)" = 0 ] || { echo "Run: sudo bash install.sh"; exit 1; }
cd "$(dirname "$0")"

id edge >/dev/null 2>&1 || useradd --system --user-group --home-dir /var/lib/edge-logger --shell /usr/sbin/nologin edge
usermod -aG dialout edge
install -d /opt/edge-logger /opt/edge-logger/serial /opt/edge-logger/serial/tools
install -m 644 edge_obd.py edge_logger.py edge_upload.py page.html /opt/edge-logger/
install -m 644 serial/*.py /opt/edge-logger/serial/
install -m 644 serial/tools/*.py /opt/edge-logger/serial/tools/
install -m 755 edge-power.sh edge-wifi.sh /opt/edge-logger/
install -d -o edge -g edge -m 750 /etc/edge-logger /var/lib/edge-logger /var/lib/edge-logger/trips
if [ ! -f /etc/edge-logger/edge.ini ]; then
  token=$(python3 -c 'import secrets; print(secrets.token_urlsafe(32))')
  (umask 077; sed "s|__TOKEN__|$token|" edge.ini > /etc/edge-logger/edge.ini)
  chown edge:edge /etc/edge-logger/edge.ini
fi
install -m 644 edge-*.service edge-*.timer edge-*.path /etc/systemd/system/
install -m 644 99-obdlink.rules /etc/udev/rules.d/
udevadm control --reload || true
udevadm trigger --action=add --subsystem-match=usb-serial --subsystem-match=tty --subsystem-match=usb || true

if [ -f wifi.ini ]; then
  if command -v nmcli >/dev/null; then python3 wifi_setup.py wifi.ini || echo "Wi-Fi was not fully set up. Fix wifi.ini and run install.sh again."
  else echo "NetworkManager is not on this Pi, so Wi-Fi was not set up."; fi
fi

systemctl daemon-reload
systemctl enable edge-power.path edge-logger.service edge-upload.timer edge-wifi.timer
systemctl restart edge-power.path edge-logger.service edge-upload.timer edge-wifi.timer
systemctl enable --now ssh.service || echo "SSH could not be turned on. Use: sudo raspi-config"

if ! command -v rclone >/dev/null; then
  # Without a clock battery, downloads are refused until the Pi has the time.
  for _ in $(seq 30); do [ -e /run/systemd/timesync/synchronized ] && break; sleep 2; done
  { timeout 300 apt-get update && apt-get install -y rclone; } || echo "No internet or no correct time yet: rclone (Google Drive sending) not installed. Run install.sh again later."
fi
echo "Installed. Web page: http://$(hostname).local:8080   Addresses now: $(hostname -I)"
