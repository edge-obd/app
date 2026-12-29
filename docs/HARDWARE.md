# Hardware

This project makes no hardware. Edgetastic is a free app for adapters you can already buy.

## What to buy today

| | Adapter | State |
|---|---|---|
| **Bluetooth**, also for a phone that stays in the car | Vgate vLinker FD | used on real drives since 2026-12-27, [more below](#over-bluetooth) |
| | [OBDLink MX+](https://www.obdlink.com/products/obdlink-mxp/), $139.95 at the maker | not tried by us yet |
| **USB**, the phone does not charge | [OBDLink SX](https://www.obdlink.com/products/obdlink-sx/), $49.95 at the maker | used on real drives, but out of stock there on 2026-12-24 |

Do not buy a no-name "ELM327" adapter.

## Words

| Word | Meaning |
|---|---|
| Bluetooth Classic | the older kind of Bluetooth. The app cannot use the newer one, Bluetooth LE. Look for it in the adapter's description |
| FTDI | the kind of USB chip the app can talk to |
| OTG adapter | a small plug that lets a phone use USB devices, from USB-A to the phone's USB-C. A plain charging adapter will not do |

## Over USB

```
 car plug ── USB OBD2 adapter ── OTG adapter ── Android phone
```

| Part | What | Tried |
|---|---|---|
| Adapter | **OBDLink SX** (ScanTool.net), chip STN1130, FTDI chip `0403:6015` | on real drives of a 2017 Ford Edge, plugged straight into the phone |
| Phone | Android 8 or newer that can use USB devices. Samsung Galaxy A12 | the app runs on it |
| OTG adapter | any that is not only for charging | with a USB-C one |

The adapter takes its power from the car. The phone does not feed the car.

The [OBDLink EX](https://www.obdlink.com/products/obdlink-ex/) at $69.95 is the maker's adapter for Fords. It should work and is not tried. It adds the second Ford network, which Edgetastic does not use.

## Over Bluetooth

```
 car plug ── Bluetooth adapter ── (Bluetooth Classic) ── Android phone
```

| Part | What | Tried |
|---|---|---|
| Adapter | **Vgate vLinker FD** | on real drives of a 2017 Ford Edge since 2026-12-27 |
| Phone | Android 8 or newer. Samsung Galaxy A12 | on the same drives |

**It works.** The connection held. On the first drives some slower gauges stood blank most of the time. Since 0.11.1 they do not: measured on 2026-12-28, about one round every 0.7 seconds, as over the cable.

Pair the adapter in the phone's settings first, then choose it in the app under Settings, *Adapter*. If the phone shows two names, take the one with *Android*, not the one with *iOS*. The name must contain OBD, LINKER, ELM, VEEPEAK, VGATE or VLINK, or the app does not list it. A USB cable that is plugged in goes first.

## Why no cheap clones

Many lose characters or claim a version they are not. The app checks every answer and stops when one does not add up, but a good adapter is the better protection.

Tried another one? [Tell us](https://github.com/edge-obd/app/issues/new?template=how-it-reads.yml). Leave out serial numbers.

## Later, perhaps: a dongle that records alone

An idea. Nothing is built. A small ESP32-S3 device in the OBD2 plug, or a USB stick next to it, that records without a phone and hands the trips over later.

What a search on the web showed. Nothing was bought or measured, and prices are before shipping and tax:

| Way | Price for one | For ten | Remark |
|---|---|---|---|
| Ready-made [WiCAN PRO](https://www.meatpi.com/products/wican-pro), ESP32-S3 | $89 | $890 | speaks all four kinds of car plug, open firmware. **It has no read-only lock**, so our own list must run inside it |
| Own board, CAN only | about $60 | about $226 | more than half of it guessed prices |
| ESP32-S3 USB stick with a CAN part and a power converter | about $68 | about $679 | only two free pins, tight |

Three rules for any of them:

1. The fixed list of permitted requests runs **in the dongle**.
2. It must sleep. The battery of a parked car is small, and a device that stays awake empties it.
3. It writes the [same trip files](ARCHITECTURE.md#one-trip-format-everywhere) as the phone.

The full comparison: [DONGLE_RESEARCH.md](DONGLE_RESEARCH.md).
