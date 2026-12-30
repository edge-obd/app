# Research for a later revision: an ESP32 dongle powered from the OBD2 port

Not needed for the app as it is. What to use today: [HARDWARE.md](HARDWARE.md).

Looked up on the web on 2026-12-24. Nothing was bought, built or measured.
Prices are US dollars before tax unless marked.

How to read the marks:
- Plain link: the page was read, through a page reader that summarises it.
- **[S]**: seen only in a search result, not on the page itself. Price and stock marked [S] may be old.
- **[M]**: from memory, no source read. Check before relying on it.
- **[sum]**: own arithmetic. **[est]**: own guess at a price.

## Recommendation

1. Buy one **MeatPi WiCAN PRO**, [$89 before shipping](https://www.meatpi.com/products/wican-pro). It is an ESP32-S3 plus a separate OBD chip in one dongle, fed from pin 16.
2. It is the only device here whose maker lists CAN, ISO 9141-2, KWP2000 and J1850 together, so on paper it fits all four cars.
3. It logs to microSD, speaks ELM327 over Wi-Fi and Bluetooth LE, and its firmware is [open under GPL-3.0](https://github.com/meatpiHQ/wican-fw).
4. "Reads only" is not a switch on it. Our software must hold a list of allowed requests. Measure its sleep current before leaving it plugged in.
5. Build our own only later. For a thumb-drive stick, stick plus CAN transceiver is the way that works. Stick straight into an OBDLink EX does not.

## Comparison

### Chip, power and buses

| Device | Chip | Plugs into OBD2, runs from pin 16 | Buses listed by the maker |
|---|---|---|---|
| [WiCAN PRO](https://docs.meatpi.com/wican-pro/hardware/datasheet/) | ESP32-S3, 16 MB flash, 8 MB PSRAM, plus an unnamed OBD chip | Yes, 7 to 18 V | [HS-CAN 6/14, MS-CAN 3/11, third CAN 12/13, single-wire CAN 1, J1850 VPW and PWM 2/10, K and L line 7/15](https://docs.meatpi.com/wican-pro/hardware/pinout/). CAN FD: not stated |
| [WiCAN OBD](https://docs.meatpi.com/wican-obd/) | [ESP32-C3](https://github.com/meatpiHQ/wican-fw), not S3 | Yes | CAN 2.0A and 2.0B (11 and 29 bit) on 6/14. [No K-line, no J1850, no MS-CAN](https://github.com/meatpiHQ/wican-fw) |
| [Freematics ONE+ A](https://freematics.com/pages/products/freematics-one-plus/) | ESP32, 16 MB flash | Yes | CAN 250/500 kbit/s, 11 and 29 bit; KWP2000 fast and slow start. ISO 9141-2 and J1850 not listed |
| [Freematics ONE+ B](https://freematics.com/products/freematics-one-plus-model-b/) | ESP32 plus a helper chip | Yes (family) | Same as A |
| [Freematics ONE+ H](https://freematics.com/products/freematics-one-plus-model-h/) | ESP32, 16 MB flash, 8 MB PSRAM | Yes (family) | J1939, KWP2000, CAN sniffing 250/500 kbit/s, 11 and 29 bit |
| [Macchina A0](https://www.sparkfun.com/macchina-a0-obd-ii-development-module.html) | ESP32, not S3 | Yes | [CAN only](https://docs.macchina.cc/a0-docs). ID lengths and FD: not stated |
| [AutoPi Mini](https://docs.autopi.io/hardware/autopi_mini/device_specifications/) | Not stated | Yes, 10 to 30 V | CAN 11/29 bit, ISO 9141-2, KWP2000. J1850 not listed |
| [AutoPi CAN-FD Pro](https://shop.autopi.io/products/autopi-can-fd-pro) [S] | Raspberry Pi CM4, not ESP32 | 9 to 32 V [S] | Two CAN FD channels [S] |
| [LilyGO T-2CAN](https://wiki.lilygo.cc/products/industrial-series/t-2can/) | ESP32-S3, 16 MB flash, 8 MB PSRAM [S] | No plug. 12 to 24 V input | One CAN on the S3 itself, one on an MCP2515. [An FD version uses the MCP2518](https://github.com/Xinyuan-LilyGO/T-2Can) |
| [LilyGO T-CAN485](https://github.com/Xinyuan-LilyGO/T-CAN485) | ESP32, 4 MB flash | No plug. 5 to 12 V input, too low for a running car | One CAN (SN65HVD231), RS485 |
| [Waveshare ESP32-S3-RS485-CAN](https://www.waveshare.com/esp32-s3-rs485-can.htm) | ESP32-S3R8, 16 MB flash, 8 MB PSRAM | No plug. 7 to 36 V input | One isolated CAN, one isolated RS485 |
| [Autosport Labs ESP32-CAN-X2](https://wiki.autosportlabs.com/ESP32-CAN-X2) | ESP32-S3, 8 MB flash [S], 8 MB PSRAM | No plug. 6 to 20 V, 40 V maximum | One CAN on the S3, one on an MCP2515 |
| Plain S3 board, transceiver, converter | ESP32-S3 | Only if we add plug and converter | One classic CAN, 11 and 29 bit |
| [OBDLink EX](https://www.obdlink.com/products/obdlink-ex/) (USB adapter, no ESP32) | Not stated | Yes, 8 to 30 V | CAN, KWP2000, ISO 9141-2, J1850 VPW and PWM, Ford® MS-CAN |
| [OBDLink MX+](https://www.obdlink.com/products/obdlink-mxp/) (Bluetooth adapter, no ESP32) | Not stated | Yes | All legislated OBD2 protocols, MS-CAN, single-wire CAN |

SparkFun sells the Macchina A0; no separate SparkFun ESP32 dongle. CANable is a USB-to-CAN
interface for a computer, not a dongle that logs alone [M]. I did not research it further.

### Storage, radio and sleep

| Device | Storage | GPS, motion, LTE | Radio | Sleep current and wake |
|---|---|---|---|---|
| WiCAN PRO | [microSD up to 32 GB, FAT32](https://docs.meatpi.com/wican-pro/tools/data-logger/) | Accelerometer built in. [GPS and modem as USB add-ons](https://docs.meatpi.com/wican-pro/) | Wi-Fi, BLE 5 | **Maker disagrees with itself:** [about 3.8 mA](https://docs.meatpi.com/wican-pro/hardware/datasheet/) in the datasheet, [under 1 mA](https://github.com/meatpiHQ/wican-fw) in the repository. [Wakes on battery voltage, also on a timer](https://docs.meatpi.com/wican-pro/power/sleep-and-wake/) |
| WiCAN OBD | No SD card | Not stated | Wi-Fi, BLE | [Under 1 mA, wakes on voltage. **Sleep is off from the factory.** Hardware 2.10 cannot sleep](https://docs.meatpi.com/wican-obd/power/sleep-and-wake/) |
| Freematics A | microSD up to 32 GB | Motion yes, GPS optional, LTE by socket | Wi-Fi, Bluetooth | About 10 mA. Wake: not stated |
| Freematics B | microSD | GPS and LTE built in | Wi-Fi; Bluetooth not checked | About 10 mA. Wake: not stated |
| Freematics H | microSD | GPS, LTE, motion | Wi-Fi; Bluetooth not checked | About 10 mA with motion sensor on |
| Macchina A0 | Not stated | Not stated | Wi-Fi, BLE | Not stated |
| AutoPi Mini | Not stated | GPS, SIM fitted | Not checked | Under 3 to under 18 mA by sleep level |
| AutoPi CAN-FD Pro | 32 GB [S] | GPS, LTE [S] | Wi-Fi, BLE [S] | 1 mA claimed on a [blog page](https://www.autopi.io/blog/what-is-can-fd-adapter) [S] |
| T-2CAN | Not stated | No mention | Wi-Fi, BLE | Not stated |
| T-CAN485 | TF card | No mention | Wi-Fi, Bluetooth [M] | Not stated |
| Waveshare RS485-CAN | No SD mentioned | Clock chip only | Wi-Fi, BLE 5 | Not stated |
| ESP32-CAN-X2 | No SD mentioned | No mention | Wi-Fi, BLE [M] | Not stated. Running: 105 mA typical |
| OBDLink EX | None stated | None stated | USB only | Under 1 mA |
| OBDLink MX+ | None stated | None stated | Bluetooth 3.0 classic | About 2 mA, sleeps and wakes by itself |

### Software, listen-only and price

| Device | Commands | Firmware open, own firmware possible | Listen-only | Price, shop, stock |
|---|---|---|---|---|
| WiCAN PRO | [ELM327 v2.3, ELM329, STN, VT](https://www.meatpi.com/products/wican-pro) | GPL-3.0. USB-C is for flashing, and the repository holds ESP-IDF project files, so yes. no build guide. Status of the OBD chip's own firmware: not stated | [Yes, in the CAN monitor](https://docs.meatpi.com/wican-pro/tools/can-monitor/) | [$89](https://www.meatpi.com/products/wican-pro). [Mouser](https://www.mouser.com/c/?m=MeatPi) $89 [S]; stock results clash (0, and 429) [S] |
| WiCAN OBD | ELM327 v1.5 emulation, slcan, RealDash | GPL-3.0, same repository | Not stated | $42 at [Crowd Supply](https://crowdsupply.com/meatpi-electronics/wican) and Mouser [S]; Mouser showed 0 [S] |
| Freematics A / B / H | Not stated | ["Fully programmable", Arduino library on GitHub](https://freematics.com/pages/products/freematics-one-plus/). Licence not checked | Not stated | [$79 / $145 / $179](https://freematics.com/store/index.php?route=product/category&path=20), stock not shown |
| Macchina A0 | SavvyCAN preloaded | Programmable with Arduino. Licence not stated | Not stated | [$90.50 at SparkFun; page says both in stock and backorder](https://www.sparkfun.com/macchina-a0-obd-ii-development-module.html) |
| AutoPi Mini | Not stated | Not stated | Not stated | Not found |
| AutoPi CAN-FD Pro | Not stated | Core software described as open [S] | Not stated | From 595 euro, [shop](https://shop.autopi.io/products/autopi-can-fd-pro) showed sold out [S] |
| T-2CAN | None, a bare board | We write it | Yes on the S3's own CAN | $32.98 in Oct 2025, [CNX](https://www.cnx-software.com/2025/10/20/lilygo-t-2can-upgrades-ttgo-t-can485-with-esp32-s3-dual-isolated-can-bus/) [S] |
| T-CAN485 | None, a bare board | We write it | Not checked | 17.55 euro at [openelab](https://openelab.io/collections/lilygo) [S] |
| Waveshare RS485-CAN | None, a bare board | We write it | Yes, S3 feature | [$18.99 to $19.99](https://www.waveshare.com/esp32-s3-rs485-can.htm), stock not shown |
| ESP32-CAN-X2 | None, a bare board | We write it | Yes on the S3's own CAN | $49.95, [maker](https://autosportlabs.com/product/esp32-can-x2-dual-can-bus-automotive-grade-development-board/embed) [S] |
| OBDLink EX | ELM327 compatible | Not stated | Not stated | [$69.95, free US shipping](https://www.obdlink.com/products/obdlink-ex/), stock not shown |
| OBDLink MX+ | Not checked | Not stated | Not stated | [$139.95, free US shipping](https://www.obdlink.com/products/obdlink-mxp/), stock not shown |

### ESP32-S3 and CAN FD: confirmed

[Espressif's own page](https://docs.espressif.com/projects/esp-idf/en/stable/esp32s3/api-reference/peripherals/twai.html)
says the ESP32-S3 has **one** TWAI controller. It handles 11 and 29 bit addresses, treats CAN FD frames as
errors, has a listen-only setting that sends nothing (not even acknowledgements), and needs an outside transceiver.

## Answer 1: one 2017 car, CAN, 500 kbit/s, 11 bit

**WiCAN PRO.** It also reaches the medium-speed bus on pins 3 and 11, which the cheap boards do not.

- Cheaper: WiCAN OBD at $42 [S] is enough for plain CAN on 6/14. It is an ESP32-C3, has no SD card and no medium-speed bus, and sleep must be turned on by hand.
- Phone app: the PRO offers ELM327 over Wi-Fi and Bluetooth **LE**. If our app only opens classic Bluetooth, it needs a BLE or Wi-Fi connection added.
- Firmware: [4.52 is stable, 6 is beta](https://docs.meatpi.com/wican-pro/). The manual pages may describe version 6, so check that listen-only exists in the version we run.
- Change the factory Wi-Fi password first. [Version 6 beta forces this and adds an admin password](https://docs.meatpi.com/wican-pro/getting-started/security-update/).

## Answer 2: the three older cars as well

**WiCAN PRO again.** On paper no protocol is missing. Nobody has tried it on these cars here.

| Car | What I could confirm | Fits WiCAN PRO |
|---|---|---|
| 2004 Toyota RAV4 | A [scan tool maker's list](https://www.klavkarr.com/compatible/toyota-rav4iv-59000192) puts the 2.0 petrol of 2000 to 2004 on ISO 9141 [S]. Other engines not confirmed. ISO 9141-2 or KWP: both use the K-line | Yes, pin 7 |
| 2006 Chrysler Sebring | **Not confirmed.** No source named the protocol for this car. General sources say older Chryslers use [J1850 VPW](https://learn.sparkfun.com/tutorials/getting-started-with-obd-ii/obd-ii-protocols) on pin 2 [S]. VPW is likely, not proven | Yes either way |
| 2006 Saab 9-3 | A [parts site](https://www.go-parts.com/garage/obd-u0100-saab-9-3-2003-2012) describes CAN on pins 6 and 14 for 2003 to 2012 [S]. Bit rate not confirmed. The Saab manual site is [offline](https://saabwisonline.com/9-3-9440/2006/3-electrical-system/bus-and-diagnostics-communication/location-of-components/data-link-connector-16-pin-carb-445) | Yes. Single-wire CAN on pin 1 is also there |

What is missing on the others: Freematics and AutoPi Mini list no J1850. Freematics does not list ISO 9141-2
by name. Macchina, WiCAN OBD and every bare ESP32 board are CAN only. The other full set is an OBDLink adapter
with a phone, but then there is no ESP32.

Quick check for the Sebring: look into the plug. Metal in pin 2 points to J1850, metal in 6 and 14 points to CAN.
A metal pin is a hint, not proof.

## Answer 3: a home built one

### What it needs

| Part | Job | Example | Price |
|---|---|---|---|
| ESP32-S3 board | Brain, Wi-Fi, BLE | [Waveshare N8R8 board](https://www.waveshare.com/esp32-s3-dev-kit-n8r8.htm) | $9.99 to $15.99 |
| CAN transceiver | Chip to bus | [Waveshare SN65HVD230 board](https://www.waveshare.com/product/iot-communication/wired-comm-converter/rs232-rs485-can-dali2/sn65hvd230-can-board.htm). Car grade for our own board: [TCAN1044A-Q1](https://www.ti.com/product/TCAN1044A-Q1), survives 58 V on the bus wires. It has no silent mode; the page names TCAN1057A-Q1 for that | $4.99 |
| 12 V converter | 12 V to 5 or 3.3 V | [Pololu D36V28F5](https://www.pololu.com/product/3782), 5.3 to 50 V in, reverse protection to 40 V. No car rating stated. Car grade: [LMR36506-Q1](https://www.ti.com/product/LMR36506-Q1), 65 V, 70 V spikes, 4 uA idle | $31.95, rationed, backorder allowed |
| Surge clamp | Soaks up load dump | TVS diode sized to the converter. TI says the [SMBJ size is enough for a suppressed load dump](https://www.ti.com/document-viewer/LM74703-Q1/datasheet/GUID-02D6C822-24F0-4B50-BFA8-2BAEFD40B21F) [S]; an unsuppressed one needs more | $1 [est] |
| Fuse | Protects the wire | 1 A, first thing after pin 16 [est, size to the real load] | $1 [est] |
| Sleep circuit | Stops battery drain | Voltage divider that can be cut off, plus the converter's enable pin. Pololu off state: [10 to 20 uA per volt](https://www.pololu.com/product/3782) | $3 [est] |
| microSD socket and card | Log | Any | $8 [est] |
| Plug and case | Fits the port | [Elecbee mini shell with plug](https://www.elecbee.com/en-52047-automobile-obd-shell-obd2-male-plug-connector-elm327-bluetooth-minishell-j1962m-diagnostic). Inside size not stated | $2.32, $2.20 from 10 |

Two traps:
- **Remove the 120 ohm resistor.** A car bus already has its own [M]. The Waveshare transceiver board comes with one [soldered on](https://core-electronics.com.au/sn65hvd230-can-bus-transceiver-board-3-3v.html) [S], and the ESP32-CAN-X2 has it [on by default](https://wiki.autosportlabs.com/ESP32-CAN-X2). The Waveshare RS485-CAN has it [off by default](https://www.waveshare.com/wiki/ESP32-S3-RS485-CAN).
- This parts list talks CAN only. K-line needs its own driver chip and J1850 needs its own circuit and timing code [M]. That is why the WiCAN PRO is the better buy for the older cars.

### Cost for 1, 5 and 10

All totals are [sum]. Tax is left out. Shipping is included only where the table says so.

| Build | 1 | 5 | 10 | What is in it |
|---|---|---|---|---|
| WiCAN PRO | $89 | $445 | $890 | List price times count. [Maker's page](https://www.meatpi.com/products/wican-pro) names no volume discount. [Crowd Supply](https://www.crowdsupply.com/meatpi-electronics/wican-pro) shipping $8 US, $18 elsewhere [S]; per piece or per order is unclear |
| Waveshare box on a pigtail | $34 | $170 | $340 | Box $18.99, pigtail $10 [S, the shop page has gone since], fuse and clamp $5 [est]. No shipping. 91.6 mm box, no SD card, sleep current unknown |
| Loose modules | $62 | $311 | $621 | Board $9.99, transceiver $4.99, converter $31.95, plug $2.32 (10: $2.20), the rest $13 [est]. No shipping. Will not fit the mini shell |
| Our own circuit board | $60 | $124 | $226 | See below. **Rough: more than half is my guess** |

Own circuit board, worked out: bare boards [$2 for 5](https://jlcpcb.com/help/article/how-do-i-place-an-order),
taken twice for 10; assembly setup [from $8](https://lcsc.com/pcba) [S]; shipping $12 from an
[old user post](https://easyeda.com/Amy14/Prototype_PCBs_for_Only_2_with_JLCPCB-ac671d662f06446f8930849caa25f641) [S];
parts $18 per board [est]; plug as above. Assembly [starts at 2 boards](https://lcsc.com/pcba) [S],
so "1" pays for two assembled boards. Not included: assembly cost per part, a failed first version, design hours,
and radio approval if it is ever sold.

Result: for one to three pieces, buy. Our own board only pays off at five or more, and only for CAN cars.

## Second build: a USB stick with screen and microSD

Stick looked at: **LilyGO T-Dongle-S3**. [ESP32-S3, 16 MB flash, no PSRAM](https://github.com/Xinyuan-LilyGO/T-Dongle-S3/blob/main/docs/en/t-dongle-s3/REAMDE.MD),
USB-A plug, 0.96 inch screen, microSD slot. [Power in: 4.8 to 5.5 V](https://wiki.lilygo.cc/products/t-dongle-series/t-dongle-s3/).
LilyGO's shop page would not load. Prices seen: $15.98 with screen in [2022](https://www.cnx-software.com/2022/10/24/t-dongle-s3-usb-dongle-esp32-s3-color-display/) [S];
the Plus model $16.71 in the [maker's shop](https://lilygo.cc/) [S].

**Plain answer: (a) works in principle and is the one to build. (b) does not work as sold.** Neither was tested.

### Pins on the stick

| Pins | Used by | Free for CAN |
|---|---|---|
| 1, 2, 3, 4, 5, 38 | [Screen](https://devices.esphome.io/devices/Lilygo-TDongle-S3/) | No |
| 12, 14, 16, 17, 18, 21 | [microSD](https://wiki.lilygo.cc/products/t-dongle-series/t-dongle-s3/) | No |
| 39, 40 | LED | No |
| 0 | Button and boot mode | No |
| 19, 20 | [USB](https://docs.espressif.com/projects/esp-faq/en/latest/software-framework/peripherals/usb.html) | No |
| **43, 44** | [Small QWIIC plug](https://wiki.lilygo.cc/products/t-dongle-series/t-dongle-s3/), serial by default | **Yes, both. Exactly the two that CAN needs** |

The S3 can route its CAN signals to these pins [M]. No other pins are named as brought out.

Boot trap [M]: pin 43 is the chip's default serial output and prints text at every start. If it drives the
transceiver's send input, that text goes onto the car's bus. So use **44 for CAN send** with a pull-up, and **43 for
CAN receive** with a series resistor of about 1 kilo-ohm. Better still, hold the transceiver in silent mode until our
firmware is running. Check with a scope on the bench, away from the car.

### (a) Stick, transceiver, 12 V to 5 V converter, OBD2 pigtail

- Reads CAN on 6/14 only. No medium-speed bus, K-line or J1850.
- Uses the S3's built-in CAN, so no second adapter is needed.
- The stick has no 12 V sleep circuit. The converter must be switched off or the stick put to sleep, or it drains the battery.
- Cost [sum]: about **$68 for 1, $340 for 5, $679 for 10**. That is stick $15.98 (2022 price) [S], transceiver $4.99, converter $31.95, pigtail $10 [S], fuse and clamp $5 [est], no shipping. A cheaper car-grade converter would cut this most.

### (b) Stick as USB host for an OBDLink EX

| Question | Answer |
|---|---|
| Does Espressif support FTDI chips as host? | Yes. [usb_host_ftdi_vcp 2.1.1](https://components.espressif.com/components/espressif/usb_host_ftdi_vcp), Apache-2.0, lists FT231 and FT232 and all its chips |
| Is the EX an FTDI device? | OBDLink offers an [FTDI driver](https://www.obdlink.com/support/ex/) for it. Exact chip and USB ID: not stated |
| Can the stick plug into the EX? | No. The stick has a plug, not a socket. It needs a socket-to-socket coupler |
| Who supplies 5 V? | Espressif says a host needs a [sourced and protected 5 V rail](https://docs.espressif.com/projects/esp-usb/en/latest/esp32s3/usb_host.html). On this stick the USB plug is the power **input**, so nothing feeds the EX. The coupler must feed 5 V to both |
| Does the EX need that 5 V? | It takes [12 V from the car](https://www.obdlink.com/products/obdlink-ex/). Whether its USB side also needs 5 V: not stated. Likely [M] |
| What else is in the way? | The EX fills the OBD2 port, so the 5 V must come from a splitter or the 12 V socket. In host mode the stick's [USB flashing and debug link is off](https://docs.espressif.com/projects/esp-faq/en/latest/software-framework/peripherals/usb.html). OBDLink warns that the [latest EX batch fails with some computers](https://www.obdlink.com/support/ex/) |

With a powered coupler, (b) could work and would bring every protocol the EX has. It is unproven, bulky and costs about
$101 [sum: EX $69.95, stick $15.98 [S], coupler and 5 V $15 [est]]. That is more than a WiCAN PRO, which does the same job
in one piece. If we want USB host anyway, use an S3 board with a real USB-A **socket**, not a stick.

## Answer 4: risks and how to avoid them

**Battery drain, pin 16 is always live.** Draw over 30 days [sum]:

| Draw | Per 30 days |
|---|---|
| 1 mA | 0.7 Ah |
| 3.8 mA (WiCAN PRO datasheet) | 2.7 Ah |
| 10 mA (Freematics low power) | 7.2 Ah |
| 35 mA (WiCAN PRO awake, [CNX](https://cnx-software.com/2024/08/22/wican-pro-esp32-s3-powered-obd-scanner-for-vehicle-diagnostics-with-smart-home-integration) [S]) | 25 Ah |
| 105 mA (ESP32-CAN-X2 running) | 76 Ah |

- Turn sleep on, measure the real current with a meter, unplug if the car stands for weeks.
- WiCAN PRO sleeps [below 13.1 V after 5 minutes and wakes above 13.2 V](https://docs.meatpi.com/wican-pro/power/sleep-and-wake/). If a car lets its charging voltage drop while driving, logging can stop mid-drive. Check the voltage in our own logs, then set the limits.
- The repository says the PRO can wake on motion. The manual says motion does not wake it. Trust the manual until tested.

**Two devices asking at once.** Replies get mixed up or time out. One asker at a time: no splitter with two active tools.
WiCAN's own polling is [off on a new device, and steps aside until 10 seconds after an app's last command](https://docs.meatpi.com/wican-pro/vehicle-data/autopid/).
Leave it off while the app is asking. Never run it beside FORScan.

**Sending something other than reads.** This matters most.
- Listen-only cannot do Mode 01 or Mode 22: every read is a question, and a question is a transmission. Listen-only is for watching the bus.
- WiCAN PRO can also send raw frames, run a [UDS tool](https://docs.meatpi.com/wican-pro/) and act as a J2534 programming interface. No read-only lock is stated. Do not use those, set strong passwords, and never expose it to the internet.
- In our app and firmware: a fixed list of allowed requests, refuse all else. Mode 04 is not in the code at all. After a missed reply, send nothing until `ATI` answers and setup has run again.
- Best version later: our own firmware build with the allow-list inside the dongle, so no phone or script can get around it.
- A home built one starts in listen-only and has the silent pin pulled to silent, so a crash or restart sends nothing.

**Heat behind the dash.** WiCAN PRO's temperature range: not in its datasheet. Do not leave the dongle in direct sun, keep Wi-Fi
off when it is not needed, and feel it after the first long drive. For our own board use car-grade parts: both TI chips above are AEC-Q100 grade 1,
and the LMR36506-Q1 page gives -40 to +125 C. The Pololu page warns that the board can get hot enough to burn.

**A connector that hits the knee.** WiCAN PRO's size: ["to be confirmed"](https://www.meatpi.com/products/wican-pro). Measure the free space first.
A knock can bend the car's socket or pull the plug mid-log. Use a short flat right-angle extension, tie it up away from the pedals, and
unplug it if it cannot be kept clear. Pause logging before unplugging: a power cut can [damage an SQLite log](https://docs.meatpi.com/wican-pro/tools/data-logger/).

**Voltage spikes.** WiCAN PRO is rated 7 to 18 V. How it handles a load dump is not stated. Do not leave it plugged in during a jump start.

## Still unclear

- WiCAN PRO: true sleep current, size, temperature range, load dump rating, name of the OBD chip, stock today.
- 2006 Sebring: protocol. 2006 Saab: bit rate and proof from Saab. 2004 RAV4: which engine this car has.
- T-Dongle-S3: price today, and whether its QWIIC plug gives 3.3 V.
- OBDLink EX: exact FTDI chip, and whether it needs 5 V from USB.
- Freematics: licence of the library, wake method.

## Sources

Read on 2026-12-24:
- MeatPi: [product page](https://www.meatpi.com/products/wican-pro), [repository](https://github.com/meatpiHQ/wican-fw), [PRO manual](https://docs.meatpi.com/wican-pro/), [datasheet](https://docs.meatpi.com/wican-pro/hardware/datasheet/), [pinout](https://docs.meatpi.com/wican-pro/hardware/pinout/), [sleep](https://docs.meatpi.com/wican-pro/power/sleep-and-wake/), [CAN monitor](https://docs.meatpi.com/wican-pro/tools/can-monitor/), [data logger](https://docs.meatpi.com/wican-pro/tools/data-logger/), [AutoPID](https://docs.meatpi.com/wican-pro/vehicle-data/autopid/), [security update](https://docs.meatpi.com/wican-pro/getting-started/security-update/), [OBD manual](https://docs.meatpi.com/wican-obd/), [OBD sleep](https://docs.meatpi.com/wican-obd/power/sleep-and-wake/)
- Espressif: [TWAI](https://docs.espressif.com/projects/esp-idf/en/stable/esp32s3/api-reference/peripherals/twai.html), [USB host](https://docs.espressif.com/projects/esp-usb/en/latest/esp32s3/usb_host.html), [USB FAQ](https://docs.espressif.com/projects/esp-faq/en/latest/software-framework/peripherals/usb.html), [FTDI component](https://components.espressif.com/components/espressif/usb_host_ftdi_vcp)
- Freematics: [A](https://freematics.com/pages/products/freematics-one-plus/), [B](https://freematics.com/products/freematics-one-plus-model-b/), [H](https://freematics.com/products/freematics-one-plus-model-h/), [store](https://freematics.com/store/index.php?route=product/category&path=20)
- LilyGO: [T-Dongle-S3 guide](https://github.com/Xinyuan-LilyGO/T-Dongle-S3/blob/main/docs/en/t-dongle-s3/REAMDE.MD), [T-Dongle-S3 wiki](https://wiki.lilygo.cc/products/t-dongle-series/t-dongle-s3/), [T-2CAN wiki](https://wiki.lilygo.cc/products/industrial-series/t-2can/), [T-2CAN repository](https://github.com/Xinyuan-LilyGO/T-2Can), [T-CAN485](https://github.com/Xinyuan-LilyGO/T-CAN485). Screen pins: [ESPHome device page](https://devices.esphome.io/devices/Lilygo-TDongle-S3/)
- Waveshare: [RS485-CAN](https://www.waveshare.com/esp32-s3-rs485-can.htm), [its wiki](https://www.waveshare.com/wiki/ESP32-S3-RS485-CAN), [S3 board](https://www.waveshare.com/esp32-s3-dev-kit-n8r8.htm), [CAN board](https://www.waveshare.com/product/iot-communication/wired-comm-converter/rs232-rs485-can-dali2/sn65hvd230-can-board.htm)
- Others: [ESP32-CAN-X2 wiki](https://wiki.autosportlabs.com/ESP32-CAN-X2), [Macchina docs](https://docs.macchina.cc/a0-docs), [SparkFun A0](https://www.sparkfun.com/macchina-a0-obd-ii-development-module.html), [AutoPi Mini](https://docs.autopi.io/hardware/autopi_mini/device_specifications/), [OBDLink EX](https://www.obdlink.com/products/obdlink-ex/), [EX support](https://www.obdlink.com/support/ex/), [OBDLink MX+](https://www.obdlink.com/products/obdlink-mxp/), [Pololu](https://www.pololu.com/product/3782), [LMR36506-Q1](https://www.ti.com/product/LMR36506-Q1), [TCAN1044A-Q1](https://www.ti.com/product/TCAN1044A-Q1), [Elecbee](https://www.elecbee.com/en-52047-automobile-obd-shell-obd2-male-plug-connector-elm327-bluetooth-minishell-j1962m-diagnostic), [JLCPCB](https://jlcpcb.com/help/article/how-do-i-place-an-order)

Would not load: Crowd Supply, Mouser, LilyGO shop, openelab, Saab manual site. Facts from those are marked [S] or left open.
