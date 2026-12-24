# Hardware

This project makes no hardware. Edgetastic is a free app for adapters you can already buy.

## Now: your phone and a USB adapter

```
 car plug ── USB OBD2 adapter ── OTG adapter ── Android phone
```

| Part | What | Tried |
|---|---|---|
| Adapter | **OBDLink SX** (ScanTool.net), chip STN1130, FTDI serial chip `0403:6015` | on a 2017 Ford Edge, with a laptop between adapter and phone. **Not yet plugged straight into a phone in the car** |
| Phone | Android 8 or newer with USB host. Samsung Galaxy A12 | the app runs on it |
| OTG adapter | USB-A socket to the phone's USB-C. A plain charging adapter will not do | not yet |

The adapter takes its power from the car. The phone does not feed the car and the adapter does not charge the phone.

**Price and stock, looked up on 2026-12-24:** the [maker's page for the SX](https://www.obdlink.com/products/obdlink-sx/) says $49.95 and out of stock. Other shops ask other prices. The [OBDLink EX](https://www.obdlink.com/products/obdlink-ex/) at $69.95 is the maker's adapter for Fords. It adds the second Ford bus, which Edgetastic does not use.

### Other adapters

Over USB the app looks for an FTDI serial chip and then asks the adapter who it is.

| Adapter | State |
|---|---|
| OBDLink EX | should work, not tried |
| Bluetooth adapters with an STN chip, such as OBDLink MX+ | built in, SIMULATED only. Bluetooth LE is not supported |
| Cheap ELM327 clones | not advised. Many lose characters or claim a version they are not. The app checks every answer and stops when one does not add up, but a good adapter is the better protection |

Tried one? [Open an issue](https://github.com/edge-obd/app/issues): name, chip, car, what worked. Leave out serial numbers.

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
