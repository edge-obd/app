<p align="center"><img src="media/icon.png" width="120" alt="Edgetastic icon"></p>

<h1 align="center">Edgetastic by EDGE-OBD</h1>

<p align="center"><b>Know before it breaks.</b></p>

A free Android app that reads your car through an OBD2 adapter and shows it on gauges you understand at a glance. It records your drives and looks for changes that may point to a part going bad.

![Driving with Edgetastic](media/drive-sideways.gif)

<sub>Pictures show demo data.</sub>

**[Install](docs/INSTALL.md)** · **[User guide](docs/USER_GUIDE.md)** · **[User guide as PDF](docs/pdf/Edgetastic_User_Guide.pdf)**

## Why it is different

- **Asked against arrived.** The engine asks for boost and fuel pressure. You see what it asked for next to what it got. A gap that stays open is the story.
- **Your car against its own past.** New trips are compared with the first ones of the same car, not with an average of other cars.
- **It only reads.** It cannot clear a code, reset, program or switch anything. Each car has a fixed list of permitted requests, and no setting or file can add to it. [How that works](docs/SAFETY.md)

Open source, no account, no ads, no payment.

## Gauges that explain themselves

Blue is cold, green is right, amber is a warning, red means act.

![Coolant gauge: cold, right, getting hot, too hot](media/gauge-coolant.gif)

| | |
|---|---|
| ![Boost gauge: marker and needle](media/gauge-boost.gif)<br>**Boost.** The chrome marker is what the engine wants, the needle what the turbo delivers. | ![Fuel rail gauge: idle, full load, falling behind](media/gauge-rail.gif)<br>**Fuel rail.** When the needle falls behind, look at the fuel pump before the engine runs lean. |
| ![Slip gauge: pulling away, locked, slipping](media/gauge-slip.gif)<br>**Slip you cannot feel yet.** Blue while the transmission slips on purpose, amber and red when it should hold. | ![Fuel trim gauge: balanced, adding, taking away](media/gauge-trim.gif)<br>**Fuel trim.** Straight up means nothing to correct. A lean shows which way the engine has to help itself. |

## Six pages

| Page | What it does |
|---|---|
| Drive | the gauges, chosen for your car. While the car moves this is the only page |
| Readings | live graphs of readings that belong together |
| Trips | every drive, recorded by itself. What stood out, all graphs on one timeline, and dashcam video if you want it |
| Health | how the car changes from trip to trip, and what service is due |
| Codes | trouble codes in plain words, and where to look first |
| Settings | car, adapter, recording, sharing, and a demo that needs no car |

| Drive | Readings | Codes | Health |
|---|---|---|---|
| ![Drive page upright](media/drive-upright.gif) | ![Readings page with graphs](media/readings.gif) | ![Codes page](media/codes.png) | ![Health page](media/health.png) |

## Very early

- Only version 0.4.0 has read a real car: a 2017 Ford Edge, parked and on a short ride, through a laptop between adapter and phone.
- The adapter plugged **straight into the phone has not been tried in the car**.
- Everything newer, such as recording by itself and the dashcam, has only been tested without a real car. That is what SIMULATED means on this page.
- Warnings are hints where to look first. They are no diagnosis, and there is never a failure date.
- **Never look at the phone while you drive.**

## What you need

1. An Android phone, version 8 or newer, with USB host (OTG).
2. A USB OBD2 adapter with an ELM327 compatible chip and an FTDI serial chip. Used here: the OBDLink SX. Bluetooth is built in, but SIMULATED only.
3. A USB-A to USB-C **OTG** adapter. A plain charging adapter will not do.

No ready-made download yet: for now you [build the app yourself](docs/INSTALL.md). Other adapters, prices and why to avoid cheap clones: [hardware](docs/HARDWARE.md).

## Cars

| Car | State |
|---|---|
| 2017 Ford Edge 2.0L EcoBoost | the first car, read by 0.4.0. Standard readings plus 57 of Ford's own, 7 of them not tried on the car yet |
| 2004 Toyota RAV4 2.4L | SIMULATED only |
| 2006 Chrysler Sebring V6 | SIMULATED only |
| 2006 Saab 9-3 2.0T | SIMULATED only. Its engine computer has answered this adapter in another program |
| Smart fortwo 2008 to 2017, petrol | SIMULATED only. **Never plug this into an electric Smart** |
| Any other car with an OBD2 plug | standard readings and codes. SIMULATED only |

You know a car well? [Open an issue](https://github.com/edge-obd/app/issues), no code needed. A collection of what usually breaks on each car comes later.

## Sharing and privacy

The first screen asks whether you want to share your drives with EDGE-OBD, to help see failures coming. **The switch stands on there.** Turn it off, there or later in Settings, and your trips stay on your phone.

- Each trip is cleaned on the phone first: no exact time, no odometer. What "anonymized" means, honestly: [cloud terms](docs/TERMS.md).
- Videos are never sent to EDGE-OBD.
- You can send whole trips to your own **private** GitHub repository or your own server instead.

**EDGE-OBD AI** is coming soon: a model that learns from many cars and looks at your drive. Nothing of it runs yet.

## Edgetastic Server

One drive says little, many drives of the same car say a lot. This small program for your own computer learns what is usual for your car from the drives you add, then says what changed and what to look at first. Still basic: [what it can and cannot do](edgetastic-server/README.md).

![Drive after drive](media/server-trends.png)

![One drive on one timeline](media/server-drive.png)

## Build it

JDK 17 and the Android SDK (platform 35), then:

```
./gradlew :app:assembleRelease
./gradlew test
```

## More documents

- [Architecture](docs/ARCHITECTURE.md), with how to add a car, and [helping](CONTRIBUTING.md)
- As PDF, also inside the app under Settings: [install guide](docs/pdf/Edgetastic_Install_Guide.pdf), [terms and privacy](docs/pdf/Edgetastic_Terms_and_Privacy.pdf)
- [Terms of use](docs/TERMS_OF_USE.md), [privacy](docs/PRIVACY.md), [security](docs/SECURITY.md)
- [Pi logger](pi-logger/README.md): an earlier recorder for the Raspberry Pi, paused, SIMULATED only

## Licence

© 2026 **Revapple Labs**, owner of EDGE-OBD and Edgetastic. Code: [MIT](LICENSE). Some data comes from others under their own terms: [NOTICE.md](NOTICE.md). No warranty, use at your own risk.

Not connected with Ford Motor Company, Edge Products or any adapter maker. Car and brand names only say what the software was made for or tried with.
