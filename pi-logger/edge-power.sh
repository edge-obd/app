#!/bin/bash
# Runs as root. Does one of a few fixed things, whatever else the file may hold.
# Take the request away first: a new one written meanwhile makes a new file, and edge-power.path runs this again.
taken=/run/edge-power.taken
mv -T /run/edge-logger/power "$taken" 2>/dev/null || exit 0
[ -f "$taken" ] && [ ! -L "$taken" ] || exit 0
[ -s "$taken" ] || sleep 1  # Caught between create and write.
read -r wanted < "$taken" || exit 0
governor() { for f in /sys/devices/system/cpu/cpu*/cpufreq/scaling_governor; do [ -w "$f" ] && echo "$1" > "$f"; done; true; }
case "$wanted" in
  awake)    governor ondemand; rfkill unblock wifi; systemctl start edge-upload.timer edge-wifi.timer; systemctl start --no-block edge-upload.service ;;
  nap)      governor powersave ;;
  nap-dark) systemctl stop edge-upload.timer edge-wifi.timer; rfkill block wifi; governor powersave ;;
  off)      systemctl -i poweroff ;;  # -i: another program's shutdown lock must not flatten the battery.
esac
