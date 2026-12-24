# How EDGE-OBD is organized

**Built** means it is in this code. **Planned** means it is an idea to argue about.

## Three repositories

Only **app** is public now. The other two are still being prepared.

| Repository | What is in it | Who changes it |
|---|---|---|
| [**app**](https://github.com/edge-obd/app) | Edgetastic, the Android app, with the shared core: gauges, recorder, analysis, safety list. Also Edgetastic Server for the computer | people who write code |
| **cars** (later) | one folder per car: known failures, repair links, how readings might show them | anybody who knows a car. No code needed |
| **receiver** (later) | an optional small server that collects your own trips | people who want their drives off the phone |

They are apart because they change for different reasons. A better text about a water pump should not need a new app, and a mistake in a text must never be able to change what is sent to a car.

## The parts

```
 car ── OBD2 plug ── adapter ── link ── core ── screens
                                         │
                                         └── trip files ── (optional) receiver ── later: learning
```

| Part | Job | State |
|---|---|---|
| Link | carries bytes: USB, Bluetooth, demo | USB and Bluetooth built. Bluetooth is SIMULATED only |
| Core (`core/`) | safety list, protocol, reading speeds, recorder, study. Plain Kotlin without Android | built |
| App (`app/`) | screens, background recording, export, sending | built |
| Edgetastic Server (`edgetastic-server/`) | on your own computer: one drive in detail, and drive after drive. Never talks to a car | built, basic |
| Receiver | stores packed trips and their tags | drafted, never put online |

The core knows nothing of Android on purpose. It runs on any computer with Java, and the tests run it that way.

## Which device

| Device | How it fits | State |
|---|---|---|
| **Android phone with a USB adapter** | the whole app | first and main way |
| Android phone with a Bluetooth adapter | the same app | built, SIMULATED only |
| Laptop | Edgetastic Server, for the analysis | built, basic |
| Raspberry Pi or laptop in the car | the core with a small command line program and a serial link | planned |
| ESP32-S3 dongle in the OBD2 plug | its own firmware with the same fixed list, storing the same trip files. Must sleep, or it drains the battery | planned, see [HARDWARE.md](HARDWARE.md) |
| iPhone | iOS does not let apps use ordinary USB serial adapters. It would need Bluetooth LE or Wi-Fi and its own app | not planned |

One rule for all: **the safety list lives in the last device that can still say no.** On a dongle that means inside the dongle, not in the phone behind it.

## One trip format everywhere

| File | What |
|---|---|
| `<trip>.csv` | the truth. One row per round, a blank where nothing was read. The last column says which readings are new in that row |
| `<trip>.json` | car, adapter, app version, codes, gaps |
| `<trip>.study.json` | tags: conditions, events, facts, relations, and where in the car each belongs |
| `<trip>.vectors.csv` | numbers for every stretch of up to about 20 seconds, for learning |

The last two are worked out from the first two and can be made again at any time. Whoever writes these files, phone, Pi or dongle, everything behind them keeps working.

## How fast each reading is asked

A plug answers one question at a time, so asking for everything means getting everything late. Each reading has a calm speed and a speed for hard work. Boost, converter slip and rail pressure come more often while the engine pulls. Temperatures wait. A value and its target are read right after each other, because a second between them already hides how well one follows the other.

## From readings to a reason

1. **Reading**: 96 °C.
2. **Derived**: cylinder head minus coolant.
3. **Condition**: steady speed uphill. Only like is compared with like.
4. **Change**: more than on the car's own earlier drives.
5. **Place and meaning**: cooling. Heat leaves the head more slowly: low coolant, weak pump, blocked passage.

Built with fixed rules (`Places.kt`, `Study.kt`). A learned model is planned, and needs many drives first, best with written-down repairs. One car can show that something changed against its own past. It cannot give a failure date.

## Adding a car

**Knowledge, no code:** a folder in **cars**, by pull request, once it is public. Until then, an issue here.

**Readings, in code:**
1. A `CarProfile` in `Cars.kt`: connection, readings, speeds. This is the safety list, so it is always reviewed by hand.
2. Dials, limits and advice in `CarGuide.kt`.
3. A place for every new reading in `Places.kt`. A test fails if one is missing.
4. The simulated drives must pass for that car.
5. It is marked SIMULATED until someone has read the real car with it.

**Car packs (planned):** small signed files with names, limits, advice and links, which the app fetches from **cars**. A pack can choose from requests already in the app. It can never bring a new one.

## Getting it onto phones

- Planned first: signed APK files under Releases on GitHub.
- Later maybe F-Droid, which builds from source.
- Until then: build it yourself, see the README.

## Your data stays yours

- Trips stay on the phone. Sending is off until you enter the address and token of **your own** receiver.
- The app asks for no location and does not read the car's identification number.
- Please never put trips, identification numbers, plates or places into an issue or a pull request.
