<p align="center"><img src="media/icon.png" width="120" alt="Edgetastic icon"></p>

# Edgetastic by EDGE-OBD

**Know before it breaks.**

A free, open source Android app that reads your car through a USB OBD2 adapter, shows it on gauges you understand at a glance, records every drive, and looks for changes that may point to a part going bad. **Edgetastic Server** on your computer then compares drive after drive.

It is shared so that others can use it, learn from it and make it better. Nothing is asked in return: no account, no ads, no payment. By itself the app sends nothing anywhere.

![Driving with Edgetastic](media/drive-sideways.gif)

<sub>Pictures show demo data.</sub>

## Gauges that explain themselves

You do not have to know the right number. The needle, the colors and the marker tell you.

**Blue is cold. Green is right. Amber is a warning. Red means act.** Only the zone the needle is in lights up, and the whole face glows when it matters.

![Coolant gauge: cold, right, getting hot, too hot](media/gauge-coolant.gif)

**What was asked, and what arrived.** The chrome marker is what the engine wants. The needle is what it gets. A gap that stays open is the story.

![Boost gauge: marker and needle](media/gauge-boost.gif)

**Balance.** Straight up means nothing to correct. A lean to either side shows which way the engine has to help itself.

![Fuel trim gauge: balanced, adding, taking away](media/gauge-trim.gif)

**Slip you cannot feel yet.** Blue while the transmission slips on purpose. Once it locks, the needle belongs in the green. Amber and red show up only when it slips although it should hold.

![Slip gauge: pulling away, locked, slipping](media/gauge-slip.gif)

**A pump that keeps up.** Marker and needle climb together. When the needle falls behind, look at the fuel pump before the engine runs lean.

![Fuel rail gauge: idle, full load, falling behind](media/gauge-rail.gif)

## Very early. Read this first

- The project is **EDGE-OBD**. The app and the server are called **Edgetastic**.
- It started with **one car**, a 2017 Ford Edge 2.0L EcoBoost. Version 0.4.0 read that car, parked and on a short ride, through a laptop placed between the adapter and the phone.
- **The adapter plugged straight into the phone has not been tried in the car yet.** Everything since 0.4.0 is tested against a simulated car and adapter only.
- The warnings are hints where to look first. They are not a diagnosis, and no failure date is ever given.
- Do not look at the phone while you drive.

## What it does

Six pages. Slide between them with a finger, or tap a name. While the car moves only the gauges are there.

| | |
|---|---|
| Gauges | six dials chosen for the car: coolant, transmission, boost with its target, converter slip, fuel rail, fuel trim |
| Readings | live graphs of pairs that belong together, such as boost and its target |
| Trips | records every drive to a plain CSV file on the phone |
| Trip analysis | goes through a drive and says what looked odd, and where in the car that is |
| Health | compares new trips with the car's own past |
| Codes | reads trouble codes, freeze frame and the car's own test results |

| Gauges | Graphs |
|---|---|
| ![Gauges upright](media/drive-upright.gif) | ![Graphs](media/readings.gif) |

| Trouble codes, and where to look | How the car changes over time |
|---|---|
| ![Codes page](media/codes.png) | ![Health page](media/health.png) |

## Edgetastic Server: the bigger picture

One drive says little. Many drives of the same car say a lot. Edgetastic Server is a small program for your own computer. Give it the drives from the phone, and it learns what is usual for your car, says what has changed, where in the car that points to, and what to look at first.

![Drive after drive](media/server-trends.png)

![One drive on one timeline](media/server-drive.png)

What it can do now, and what not yet: [edgetastic-server](edgetastic-server/README.md). It is the basic version and will grow.

## It only reads

The app can never clear a code, reset, program or switch anything in the car. Each car has a fixed list of permitted read requests, and anything else is refused before it reaches the adapter. No setting and no file can add to that list. See [docs/SAFETY.md](docs/SAFETY.md).

## What you need

1. An Android phone, version 8 or newer, with USB host (OTG) support.
2. A USB OBD2 adapter with an ELM327 compatible chip and an FTDI serial chip. The one used here is an **OBDLink SX**. Its maker listed it as out of stock on 2026-12-24. The **OBDLink EX** is the maker's current one for Fords and should work the same way, but nobody here has tried it.
3. A USB-A to USB-C **OTG** adapter. A plain charging adapter will not do.

No special hardware is needed. A small ESP32-S3 dongle is an idea for later: [docs/HARDWARE.md](docs/HARDWARE.md).

Please be careful with cheap clone adapters. Many lose characters or pretend to be a newer chip than they are.

## Cars

| Car | State |
|---|---|
| 2017 Ford Edge 2.0L EcoBoost | the first car. Standard readings plus 57 of Ford's own |
| 2004 Toyota RAV4 2.4L | being worked on. SIMULATED only |
| 2006 Chrysler Sebring V6 | being worked on. SIMULATED only |
| 2006 Saab 9-3 2.0T | being worked on. Its engine computer has answered this adapter in another program, not in this app |
| Smart fortwo, petrol | in the app. SIMULATED only. **Never plug this into an electric Smart** |
| Any other car | standard readings and codes. SIMULATED only |

Notes about each car, its usual failures and how readings might show them are being collected and will be shared later, together with links to other people's projects for their own cars.

## Build it

JDK 17 and the Android SDK (platform 35), then:

```
./gradlew :app:assembleRelease
./gradlew test
```

## How it is put together

[docs/ARCHITECTURE.md](docs/ARCHITECTURE.md): the parts, how another car is added, and how phones, a Raspberry Pi or a dongle fit in.

## Not connected with Ford or Edge Products

This is a hobby project. It has nothing to do with Ford Motor Company, with Edge Products, or with any adapter maker. Car and brand names only say what the software was tried with.

## Licence

Code: [MIT](LICENSE). Some data comes from others under their own terms: [NOTICE.md](NOTICE.md). There is no warranty. You use it at your own risk.
