# How Edgetastic is put together

**Built** means it is in this code. **Planned** means it is an idea to argue about. SIMULATED means it has only met a made-up car.

```
 car ── adapter ── link ── core ── app ── trip files ──┬── EDGE-OBD cloud, or your own GitHub or server
                                                       └── Edgetastic Server on your computer
```

| Folder | What | State |
|---|---|---|
| `core/` | permitted requests, protocol, recorder, study. Plain Kotlin without Android | built |
| `app/` | links to the adapter, screens, background recording, dashcam, sending | built |
| `cloud/` | takes cleaned trips into a private folder for each phone | online, new |
| [`edgetastic-server/`](../edgetastic-server/README.md) | compares drives on your own computer. Never talks to a car | built, basic |
| [`pi-logger/`](../pi-logger/README.md) | an earlier recorder in Python for the Raspberry Pi | paused, SIMULATED only |

Two more repositories come later: **cars**, with known failures of each car, and **receiver**, a small server for people who collect their own trips. They are apart so that a mistake in a text can never change what is sent to a car.

## Car: the fixed list

A `CarProfile` in `Cars.kt` holds everything the core knows about one car: how to connect, what to read, how often. Its `allowed` set spells out every request that car can ever be sent. `Protocol.kt` refuses anything else before a byte leaves the phone. The rules behind the list: [SAFETY.md](SAFETY.md).

The list has to live in the last device that can still say no. On a dongle that means inside the dongle, not in the phone behind it.

## Adapter: the link

The core sees an adapter only as `SerialLink` in `Contract.kt`: write bytes, read bytes.

| Link | Where | State |
|---|---|---|
| USB, FTDI serial chip | `UsbLink.kt` | built. Not tried in the car straight from the phone |
| Bluetooth, paired in Android first. No Bluetooth LE | `BluetoothLink.kt` | built, SIMULATED only |
| Simulated car | `Demo.kt`, `DemoDrive.kt` in the core | built, used by the demo |

## Core: reading and recording

`Engine.kt` waits for the car, records and ends the trip.

An adapter answers one question at a time, so asking for everything means getting everything late. That is why each reading has its own pace. On the Edge, boost, converter slip and the rail pressure target are asked more often while the engine works hard (`Effort.kt`). Temperatures wait. A value and its target are read right after each other, because even a second between them hides how well one follows the other.

`Study.kt` and `Places.kt` turn readings into a reason:

1. **Reading**: coolant 96 °C.
2. **Derived**: cylinder head minus coolant.
3. **Condition**: steady speed uphill. Only like is compared with like.
4. **Change**: more than on the car's own earlier drives.
5. **Place and meaning**: cooling. Heat leaves the head more slowly: low coolant, weak pump, blocked passage.

These are fixed rules. A learned model is planned. It needs many drives first, best with written-down repairs. No failure date comes out of either.

## App: screens and service

`RecordService.kt` records in the background. `Wakeups.kt` ends the rest of a parked car when the phone moves or gets power. The motion sensor is used for nothing else, and nothing of it is stored.

`CarGuide.kt` holds what the app shows and says about each car: gauges, limits and where to look first. The screens are Jetpack Compose, and the gauges are drawn by our own code in `Gauge.kt`.

## One trip format everywhere

| File | What |
|---|---|
| `<trip>.csv` | the truth. One row per round, a blank where nothing was read. The last column, `FRESHMASK (bits)`, says which readings are new in that row |
| `<trip>.json` | car, adapter, app version, codes, gaps |
| `<trip>.study.json` | tags: conditions, events, facts, relations, and where in the car each belongs |
| `<trip>.vectors.csv` | numbers for every stretch of up to about 20 seconds, for learning |

The last two are worked out from the first two and can be made again at any time. Every recorder writes the first two in the same way, so everything behind them keeps working.

## Cloud: where trips can go

One place at a time, chosen in Settings:

| Goes to | What is sent | Code |
|---|---|---|
| EDGE-OBD cloud | a cleaned copy, made on the phone from a list of what may go | `Cloud.kt`, `cloud/` |
| your own GitHub repository | the four trip files. Nothing is sent unless GitHub says the repository is private | `GitHub.kt` |
| your own server | the four trip files, over https | `Upload.kt` |

Nothing is sent before a yes. The first screen asks about the EDGE-OBD cloud, and the switch stands on there. Videos go to none of them. What is taken out and what stays: [TERMS.md](TERMS.md). Where keys are kept: [SECURITY.md](SECURITY.md).

## Server: drive after drive

Edgetastic Server reads the CSV files you add by hand. `trends.py` compares drives, `replay/` goes through one.

## Adding a car

**Knowledge, no code:** an issue here is enough.

**Readings, in code:**

1. A `CarProfile` in `Cars.kt`, also added to `Cars.ALL`. This is the safety list, so every new request needs its source and a review by hand.
2. A `CarGuide` in `CarGuide.kt`, also added to the list in `Guides`. A car missing there gets the guide of the Edge.
3. A place for every new reading in `Places.kt`. A test fails if one is missing.
4. Simulated drives with faults for that car in `WireTest.kt`. They must pass.
5. The car is marked SIMULATED until someone has read the real one with it.

**Car packs (planned):** small signed files with names, limits, advice and links. A pack can choose from requests already in the app. It can never bring a new one.

## Other devices and systems

Android comes first. iOS, Windows and Linux are kept possible, not started.

| Device | How it fits | State |
|---|---|---|
| Laptop in the car | the core with a small command line program and a serial link | planned |
| ESP32-S3 dongle in the OBD2 plug | its own firmware with the same list and the same trip files | planned, see [HARDWARE.md](HARDWARE.md) |
| iPhone | needs another adapter and an app of its own, see [INSTALL.md](INSTALL.md#iphone) | not being worked on |

What a version for another system could take along:

| Layer | Today | On another system |
|---|---|---|
| `core/` | Kotlin with Java's file, time and number classes | Windows and Linux: runs as it is, and its tests run on Windows. iOS: Kotlin Multiplatform once those classes are swapped, or written again against the same tests |
| Rules in `app/`: gauge values, trip report, health, graphs, service log | plain Kotlin in the Android module. `ForkTest.kt` fails if Android creeps into one of its files | move into a module of their own first |
| Limits and code texts, `CarGuide.kt` | plain apart from reading the code lists from the app's assets | give it another way to read files |
| Sending | the protocols for the cloud and GitHub are plain Kotlin with one small interface each for the network | write the interface |
| Screens | Jetpack Compose | Compose Multiplatform covers Windows, Linux and iOS |
| USB, Bluetooth, background recording, dashcam, key store, share sheet | Android only | written anew for each system |

Nobody has built any part of this on iOS yet.

## Getting it onto phones

Today you build it yourself: [INSTALL.md](INSTALL.md). Planned: signed APK files under Releases on GitHub, later perhaps F-Droid.
