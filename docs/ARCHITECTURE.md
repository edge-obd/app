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

`CarType.kt` finds the right profile from the car's identification number (`0902`) and drops the number: [how](SAFETY.md). If the car does not tell, the owner picks from the list.

### What may be sent

| Request | What it reads |
|---|---|
| Mode 01 | standard readings |
| 02 | readings saved with a fault |
| 03, 07, 0A | trouble codes |
| 06 | the car's own test results |
| `0902` | the identification number, the only Mode 09 request |
| Mode 22 | a fixed set of Ford's own readings, on the Edge 2.0L of 2015 to 2018 |
| to the adapter only | setup, `ATI`, its voltage |

On no list: clearing (04), control (08), reset, writing, routines, programming.

A busy adapter can drop the first characters: `0104` arrives as `04`, which clears codes. So `ProtocolTest.kt` checks every request for what can be left of it, and after a missed or damaged answer nothing goes out until the adapter has answered `ATI` and was set up again. `WireCar.kt` simulates such an adapter. A restart can still leave the end of a request, such as `81` from `0681`. `WireTest.kt` checks in every drive that none of these leftovers changes anything in the car.

The list has to live in the last device that can still say no. On a dongle that means inside the dongle, not in the phone behind it.

## Adapter: the link

The core sees an adapter only as `SerialLink` in `Contract.kt`: write bytes, read bytes.

| Link | Where | State |
|---|---|---|
| USB, FTDI chip | `UsbLink.kt` | built, used on real drives |
| Bluetooth, paired in Android first. No Bluetooth LE | `BluetoothLink.kt` | built, used on real drives since 2026-12-27. The cure for gauges that stood blank is confirmed: MEASURED on 2026-12-28, a row every 0.73 s, transmission and boost blank in 2 % of them |
| Simulated car | `Demo.kt`, `DemoDrive.kt` in the core | built, used by the demo |

## Core: reading and recording

`Engine.kt` waits for the car, records and ends the trip.

An adapter answers one question at a time, so asking for everything means getting everything late. That is why each reading has its own pace. With *Ask the car less* on, which it is from the start, three things set it, within at most 7.5 requests a second:

- `LIGHT` in `Cars.kt`: which of Ford's own readings are left, and their usual interval.
- `Need.kt`: what changes is asked for more often, what stands still less often, at the latest after four times its interval. A stirred up engine makes boost, slip and rail pressure quicker.
- `Focus.kt`: when something happens, such as a misfire, boost or heat, the readings that explain it come more often for a while.

A trouble code changes the order: `Fault.kt` says which readings explain it, and those come forward for as long as the code is there.

A trip need not begin with a long search. Once two trips with the same car and adapter found the same, the next one starts with that (`recall` in `Protocol.kt`). It is tried once before it counts, and dropped as soon as something in it stays silent.

SIMULATED, by playing back eight recorded drives with an early form of `Need.kt`: against fixed intervals the gauges were on average 16 % nearer to the recorded values over Bluetooth with 4 % fewer requests, and 18 % nearer over USB with 5 % more.

A value and its target are read right after each other, because even a second between them hides how well one follows the other.

`Study.kt` and `Places.kt` turn readings into a reason:

1. **Reading**: coolant 96 °C.
2. **Derived**: cylinder head minus coolant.
3. **Condition**: steady speed uphill. Only like is compared with like.
4. **Change**: more than on the car's own earlier drives.
5. **Place and meaning**: cooling. Heat leaves the head more slowly: low coolant, weak pump, blocked passage.

These are fixed rules. A learned model looks at shared drives in the cloud, for the 2017 Ford Edge so far, and is still learning. It needs many more drives, best with written-down repairs. No failure date comes out of either.

## App: screens and service

`RecordService.kt` records in the background. `Wakeups.kt` ends the rest of a parked car when the phone moves, is taken in hand or gets power, or when the car's own Bluetooth connects to it. The motion sensors are used for nothing else, and nothing of it is stored.

`CarGuide.kt` holds what the app shows and says about each car: gauges, limits and where to look first. The screens are Jetpack Compose, and the gauges are drawn by our own code: `Gauge.kt`, `SharedDial.kt` for the three large ones and `EdgeDial.kt` for the small ones. `Wear.kt` compares the parts with the car's first trips. `Tour.kt` is the tour in the demo. `Turn.kt` tells to which side the phone is turned, so that each gauge keeps its place.

## One trip format everywhere

| File | What |
|---|---|
| `<trip>.csv` | the truth. One row per round, a blank where nothing was read. The last column, `FRESHMASK (bits)`, says which readings are new in that row |
| `<trip>.json` | car, adapter, app version, codes, gaps |
| `<trip>.study.json` | tags: conditions, events, facts, relations, and where in the car each belongs |
| `<trip>.vectors.csv` | numbers for every stretch of up to about 20 seconds, for learning |

When a trip is archived, `Archive.kt` clears the CSV and the last two from the phone. It checks first that the cloud holds every row, and keeps the JSON and what Health needs (`<trip>.health`).

The last two are worked out from the first two and can be made again at any time. Every recorder writes the first two in the same way, so everything behind them keeps working.

## Cloud: where trips can go

One place at a time, chosen in Settings:

| Goes to | What is sent | Code |
|---|---|---|
| EDGE-OBD cloud | a cleaned copy, made on the phone from a list of what may go | `Cloud.kt`, `cloud/` |
| your own GitHub repository | the four trip files. Nothing is sent unless GitHub says the repository is private | `GitHub.kt` |
| your own server | the four trip files, over https | `Upload.kt` |

No drive is sent before a yes. The first screen asks about the EDGE-OBD cloud, and the switch stands on there. Videos go to none of them. What is taken out and what stays: [TERMS.md](TERMS.md). Where keys are kept: [SECURITY.md](SECURITY.md).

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

Signed APK files stand under [Releases](https://github.com/edge-obd/app/releases/latest) from 0.11.0 on. The app looks there about once a day and asks before it downloads. It takes only a file signed with the same key as itself. You can also [build it yourself](INSTALL.md#build-it-yourself). Later perhaps F-Droid.
