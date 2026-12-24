#!/bin/bash
# If Wi-Fi is down, look again so NetworkManager reconnects. It stops trying after a password error,
# so if it has not started, try each saved Edge network that is in range, in order.
down() { case "$(nmcli -t -f TYPE,STATE device 2>/dev/null | grep '^wifi:' | head -n 1)" in "wifi:connected"*|"wifi:connecting"*|"") return 1 ;; esac; }
down || exit 0
rfkill unblock wifi || true
nmcli radio wifi on || true
nmcli device wifi rescan 2>/dev/null || true
sleep 20
nmcli -t -f AUTOCONNECT-PRIORITY,UUID,NAME connection show | grep ':edge-' | sort -t: -k1,1nr | while IFS=: read -r _ uuid name; do
  down || break
  ssid=$(nmcli -g 802-11-wireless.ssid connection show uuid "$uuid" </dev/null)
  nmcli -g SSID device wifi list --rescan no </dev/null | grep -qxF -- "$ssid" || continue
  timeout 40 nmcli --wait 30 connection up uuid "$uuid" </dev/null >/dev/null 2>&1 && { echo "Wi-Fi up: $name"; break; }
done
exit 0
