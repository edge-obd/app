# Pi logger

**Know before it breaks.**

A Raspberry Pi in place of the phone. It records every drive through the OBDLink SX, shows the readings on a small web page, and sends finished trips when there is internet. It only reads: a fixed list of read requests is all it can send to the car.

**State: an early version, 0.2.0, and paused.** The phone app is the way forward now. This is shared as far as it got, for anybody who wants to go on with it.

## What is done

- Records 28 readings: the standard ones plus Ford's own, such as transmission temperature, converter slip and the fuel pressure target.
- Starts a trip when the car answers and ends it when the car goes to sleep, or after 10 minutes with the key on and the engine off.
- Between trips it only measures the battery voltage through the adapter, so the car can sleep. Parked for 10 minutes it slows down. Parked for 48 hours, or with the battery under 12.1 V for 10 minutes, it shuts down.
- Pulling the power costs about the last 5 seconds. The trip is finished at the next start.
- Joins several Wi-Fi networks in order of priority, including a phone's hotspot, and keeps trying.
- Sends trips to Google Drive through rclone or to a server of your own. Unsent trips are never deleted.
- After a missed or unreadable answer nothing goes to the car until the adapter has answered and is set up again. A busy adapter can drop letters, and a shortened request could mean something else.

## What was tested, and what not

Everything here is SIMULATED. **It has never run on a real Raspberry Pi or in a car.**

| Test | Result |
|---|---|
| 42 automated tests with a simulated adapter and car | passed. Not run again since the last changes to `edge_obd.py` |
| `tests/sim_rule.py`: spoils every reply in turn | after each one the adapter is asked and set up first |
| The real Raspberry Pi OS (2025-11-24) in an emulated Pi | installs, updates, records, saves Wi-Fi networks |
| About 100,000 rows in a row | memory stays at 24 MB |
| Killed 45 times at random moments | no trip lost |

Not tried: a real Pi, a real Wi-Fi stick, the adapter on it, the car, a real power cut on an SD card, how much current it draws.

## Known faults

The phone app compared its readings with a diagnostic program on the real car. That showed three things that are still wrong here:

| Reading | Here | Right on the 2017 Edge |
|---|---|---|
| `220466`, boost target | 2.4 % too low | raw value times 1/128 kPa |
| `2203CA`, manifold charge temperature | 40 °C too high | raw value minus 40 °C |
| `220334`, corrected cylinder head temperature | asked for | this car refuses it. The logger then leaves it out by itself |

The right list is in the app: `core/src/main/kotlin/com/edge/core/Cars.kt`.

A cold start loses the first 4 to 6 seconds (simulated). The Pi has no clock battery, so a trip that never gets online keeps the name `noclock`.

## Install

You need a Raspberry Pi with Raspberry Pi OS, an OBDLink SX and a steady 5 V supply. A Pi without Wi-Fi needs a USB stick for it.

1. Copy this folder to the Pi.
2. For Wi-Fi: copy `wifi.example.ini` to `wifi.ini` and fill in your networks. It holds passwords in plain text, so never upload it, and delete it after installing.
3. `sudo bash install.sh`. It works without internet. Run it once more online to add rclone. It also switches on SSH with the login your Pi already has.

Running it again updates the logger and keeps settings and trips.

**On the bench, without a car:**

    sudo systemctl stop edge-logger
    sudo -u edge python3 /opt/edge-logger/edge_logger.py --check
    sudo systemctl start edge-logger

You want "Adapter answers".

**First time in the car:** parked, key on, the same check. Only one program can use the adapter at a time. `ford_reads = no` in `/etc/edge-logger/edge.ini` leaves out Ford's own readings.

The web page is at `http://<name or address of the Pi>:8080`. Anybody on the same network can open it.

**Phone hotspot:** the older USB sticks need 2.4 GHz. On an iPhone switch on *Maximize Compatibility* and keep the hotspot page open until the Pi has joined.

## Sending trips

Google Drive: `sudo -u edge rclone --config /etc/edge-logger/rclone.conf config`, name it `gdrive`, choose access level 3 (drive.file), so the Pi only sees files it made. Then set `rclone_remotes = gdrive:Edge-Logs` in `/etc/edge-logger/edge.ini`.

Your own server: run `server/edge_receiver.py` behind HTTPS with the `server_token` from `edge.ini`, and set `server_url`.

## Files

| File | Job |
|---|---|
| `edge_obd.py` | the list of permitted requests, and everything said to the adapter |
| `edge_logger.py`, `page.html` | recording, trips, web page |
| `edge_upload.py`, `server/` | sending, and the other end |
| `wifi_setup.py`, `edge-wifi.*` | Wi-Fi |
| `edge-power.*` | naps and shutdown |
| `serial/` | pySerial 3.5, unchanged, so that it installs without internet |

Trips have the same CSV format as the app's. [FRESHMASK](../docs/ARCHITECTURE.md#one-trip-format-everywhere) shows which readings are new in each row.

## Tests

    python3 -m pytest tests     (Linux or WSL, about 4.5 minutes)
    python3 tests/sim_rule.py   (Windows too)

## Licence

© 2026 Revapple Labs, [MIT](../LICENSE). `serial/` is pySerial by Chris Liechti under the [BSD licence](LICENSE.pyserial.txt). The codes for Ford's own readings come partly from [OBDb](https://github.com/OBDb/Ford) under [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/): that table stays under those terms. No warranty, and at your own risk: [terms of use](../docs/TERMS_OF_USE.md).
