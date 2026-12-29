<p align="center"><img src="media/icon.png" width="120" alt="Edgetastic icon"></p>

<h1 align="center">Edgetastic by EDGE-OBD</h1>

<p align="center"><b>The gauges your EcoBoost should have come with.</b></p>

<p align="center">Know before it breaks. <sub>Early signs, not a diagnosis. Never a failure date.</sub></p>

Small turbo engines live by boost, fuel pressure, heat and clean firing. The dash shows almost none of it.

Edgetastic is a free, open source Android app that puts it on gauges you understand at a glance. It records every drive and shows when your car starts to differ from its own past. Handy on everyday drives, essential on an EcoBoost.

![Driving with Edgetastic](media/drive-sideways.gif)

<sub>Demo data: onto the highway with the foot down. What each gauge says: [user guide](docs/USER_GUIDE.md#drive).</sub>

**[Install](docs/INSTALL.md)** · **[User guide](docs/USER_GUIDE.md)** · **[Does it read my car?](#cars)** · **[Tell us how it reads](https://github.com/edge-obd/app/issues/new?template=how-it-reads.yml)**

**[Download the app](https://github.com/edge-obd/app/releases/latest)** on the phone: the file ending in `.apk`. No account, no ads, no payment. The demo in Settings needs no car and has a tour of the gauges.

## What an EcoBoost needs, and where you see it

**Only on the 2015 to 2018 Edge 2.0L so far**, marked *: what the engine asked for in boost and rail pressure, transmission temperature, estimated engine oil, cylinder head, knock, converter slip, battery charge and age. What your engine gives: [cars](#cars).

| The engine needs | Your dash¹ | Edgetastic |
|---|---|---|
| **Boost that arrives** | the check engine light, once a limit is passed | what the turbo delivers, next to what the engine asked for*. Ford's own check calls it a fault at more than 4 PSI short for 5 seconds² |
| **Fuel supply that keeps up** | the same light | rail pressure (the fuel pressure at the injectors) next to its target*, and fuel trim: how far the engine has to correct its fuel |
| **Clean firing** | the same light | misfires counted for **each cylinder**. One cylinder again and again is another story than a few spread out |
| **Heat under control** | a coolant needle | coolant, transmission fluid* and estimated engine oil* in one dial, cylinder head* in the graphs. You see when the engine is warm enough for full power |
| **Good gas** | nothing | fuel trim and knock* (fuel that burns too early), compared from tank to tank. **Still learning**: it has not caught a bad tank yet. Ford asks for at least 87 octane and recommends 91 or more for best performance³ |
| **A torque converter that holds** (it joins engine and automatic transmission) | the check engine light | slip*: how much faster the engine turns than the transmission. Yellow or red only when the two should be locked |
| **A healthy battery** | a lamp | voltage while driving, charge and age* as the car itself estimates them |

**What it cannot see:** coolant level, oil level and oil pressure, a cracked flexplate, leaks, bearings, brakes. Ford has a [bulletin about coolant getting into the cylinders](https://static.nhtsa.gov/odi/tsbs/2022/MC-10214126-0001.pdf) of the 2015 to 2018 Edge and the 2017 to 2019 Fusion, Escape, MKZ and MKC with the 2.0L. No reading shows the level, so look at the tank now and then, engine cold, cap closed. The app has not foreseen a real failure yet. If it does, or misses one, we will say so.

<sub>¹ Standard cluster of a 2017 Edge: speed, rpm, fuel level and coolant temperature, says the [owner's manual](https://www.fordservicecontent.com/Ford_Content/Catalog/owner_information/2017-Ford-Edge-Owners-Manual-version-2_om_EN-US_EN-CA_03_2017.pdf), page 96. Other clusters and cars differ. ² [Ford's OBD summary 2020 to 2023](https://www.fordservicecontent.com/Ford_Content/catalog/motorcraft/OBD-Operations-Summary-Gasoline-2020-2023.pdf), page 91. ³ The same owner's manual, "Choosing the Right Fuel".</sub>

## Your old phone, a second gauge display

Give the phone in your drawer a job. In a mount and on a charger it lights up with the gauges when the drive begins, records by itself and rests when the car is parked. A whole day with nobody touching it has not been tried yet.

- **For this use take a Bluetooth adapter.** A USB adapter occupies the phone's plug, so the phone does not charge.
- Mount it firmly and low, clear of your view, the airbags and the controls. Cable away from the pedals.
- **Watch the road. Set it up while parked. Never touch it or study it while driving. If a gauge turns red, stop where it is safe, then look.** The car's own warning lamps always come first.
- Take the phone with you in heat and hard frost. Unplug the adapter when the car stands for days.

It adds gauges. It does not replace the ones in the car.

## Why it is different

- **Requested against actual.** The needle shows the boost and the chrome bar the fuel pressure you actually have, the white line is what the engine requests. A gap that stays open is the story. So far on the [2015 to 2018 Edge 2.0L](#cars) only.
- **Yellow before the light.** Our limits are set lower than what turns on the check engine light, where that is known: misfires turn yellow at 14 per 1000 turns, the 2017 Edge's own line is about 19. That gives you time before a code surprises you. [How that works](docs/USER_GUIDE.md#why-yellow-comes-early)
- **Your car against its own past.** After six trips, new ones are compared with the first ones of the same car, not with an average of other cars.
- **It only reads.** It cannot clear a code, reset, program or switch anything. Each car has a fixed list of permitted requests, and no setting or file can add to it. [How that works](docs/SAFETY.md)
- **It asks for what matters now.** Boost more often while it changes, slow things rarely.

## Gauges that explain themselves

Blue is cold, green is right, yellow is a warning, red means act. Three gauges hold it all: temperatures, boost with slip inside, fuel trim with rail pressure inside. Slip: [Edge 2.0L](#cars) only so far.

![Temperature gauge: coolant, transmission and oil on a climb that is too much for the coolant](media/gauge-coolant.gif)

| | |
|---|---|
| ![Boost gauge: the needle follows the white line](media/gauge-boost.gif)<br>**Boost.** The needle is the actual boost, the white line what the engine requests, the small pointer on the rim the most of this drive. | ![Fuel trim gauge with rail pressure inside: the fill falls behind the line](media/gauge-rail.gif)<br>**Fuel rail.** The chrome bar is actual, the white line requested. When the bar keeps falling behind, look at the fuel supply first. |
| ![Slip inside the boost gauge: pulling away, locked, slipping](media/gauge-slip.gif)<br>**Converter slip, inside.** Blue while the transmission slips on purpose, yellow and red when it should hold. | ![Fuel trim gauge: from green to yellow and red](media/gauge-trim.gif)<br>**Fuel trim.** Straight up means nothing to correct. A lean shows which way the engine corrects. |

## Six pages

| Page | What it does |
|---|---|
| Drive | the gauges, chosen for your car. While the car moves this is the only page |
| Readings | live graphs of readings that belong together |
| Trips | every drive, recorded by itself. What stood out, all graphs on one timeline, and dashcam video if you want it |
| Health | signs of wear against your car's own first trips, not the life that is left. The EcoBoost check, trends, and what service is due |
| Codes | trouble codes in plain words, where to look first, and how each one ended: still there, went away by itself, or cleared |
| Settings | car, adapter, units, recording, sharing, and the demo |

| Drive | Readings | Codes | Health |
|---|---|---|---|
| ![Drive page upright](media/drive-upright.gif) | ![Readings page with graphs](media/readings.gif) | ![Codes page](media/codes.png) | ![Health page](media/health.png) |

## Where it stands

**Read on real drives:** one car, a 2017 Ford Edge 2.0L EcoBoost, with a USB adapter straight in the phone, and since 2026-12-27 over Bluetooth. Both work. On the first drives some slower gauges stood blank most of the time. Since 0.11.1 they do not: measured on 2026-12-28, about one round every 0.7 seconds, as over the cable.

**Tested with a simulated car only:** everything else, also every other car. These pages call that SIMULATED.

That is why this is open source: you have the car we do not have.

## Cars

The app asks the car what it is. If the car does not tell, you choose from a list. ○ means: ready to try, but not driven with yet.

| Engine | Found in (US, model years) | State |
|---|---|---|
| **2.0L EcoBoost, Ford Edge** | **2017 Edge** | **read on real drives**, with Ford's own readings |
| | 2015, 2016 and 2018 Edge | ○ the same list of readings |
| 2.0L, the generation of that Edge | Fusion and Lincoln MKZ 2017 to 2020, Escape and Lincoln MKC 2017 to 2019 | ○ |
| 2.0L with 8 gears | Edge 2019 to 2024, Escape and Lincoln Corsair from 2020, Lincoln Nautilus from 2019, Bronco Sport from 2021, Maverick from 2022 | ○ |
| 2.0L, first generation | Edge 2012 to 2014, Explorer 2012 to 2015, Escape, Fusion and Lincoln MKZ 2013 to 2016, Taurus 2013 to 2017, Focus ST 2013 to 2018, Lincoln MKC 2015 to 2016 | ○ |
| 1.0L, 3 cylinders | Fiesta 2014 to 2017, Focus 2015 to 2018, EcoSport 2018 to 2021 | ○ |
| 1.5L, 3 cylinders | Escape from 2020, Bronco Sport from 2021 | ○ |
| 1.5L, 4 cylinders | Fusion 2014 to 2020, Escape 2017 to 2019 | ○ |
| 1.6L | Escape 2013 to 2016, Fusion 2013 to 2014, Fiesta ST 2014 to 2019, Transit Connect 2014 to 2016 | ○ |
| 2.3L | Mustang, Explorer, Ranger, Bronco, Focus RS. Lincoln MKC, Corsair | ○ |
| 2.7L V6 | Edge Sport and ST, F-150, Bronco, Ranger, Fusion Sport. Lincoln MKX, Nautilus, Continental | ○ |
| 3.0L V6 | Explorer, Bronco Raptor, Ranger Raptor. Lincoln Aviator, MKZ, Continental | ○ |
| 3.5L V6 | F-150, Expedition, Explorer Sport, Flex, Taurus SHO, Transit. Lincoln Navigator, MKS, MKT | ○ |

<sub>Models and years from the lists of the US [fuel economy site](https://www.fueleconomy.gov/feg/download.shtml).</sub>

**What the other engines give:** the standard readings, as far as your car answers them. That is boost, rail pressure, fuel trim, coolant, voltage, misfires by cylinder (3, 4 or 6), codes and the car's own test results. What is marked * in the [table above](#what-an-ecoboost-needs-and-where-you-see-it) is so far on the 2015 to 2018 Edge only. Your report is how that list grows.

**Other cars in the list:** Toyota RAV4 2004, Chrysler Sebring V6 2006, Saab 9-3 2.0T 2006, Smart fortwo 2008 to 2017 with a petrol engine (**never plug this into an electric Smart**), and *Any other car* with standard readings and codes.

### Tell us how it reads

After the [first drive](docs/USER_GUIDE.md#first-time-with-a-car) the report takes about ten minutes: [**how does it read on my car?**](https://github.com/edge-obd/app/issues/new?template=how-it-reads.yml) Every report helps, also when it did not work. The form needs a free GitHub account and shows your user name. Please post no identification number (VIN), plate or trip file.

## What you need

1. An Android phone, version 8 or newer.
2. An adapter for the car's OBD2 plug, see below.
3. With a USB adapter also an **OTG adapter**. It lets a phone use USB devices. A plain charging adapter will not do.

| | Adapter | State |
|---|---|---|
| **Bluetooth**, also for a phone that stays in the car | Vgate vLinker FD | used on real drives, see [where it stands](#where-it-stands) |
| | [OBDLink MX+](https://www.obdlink.com/products/obdlink-mxp/), $139.95 at the maker | not tried by us yet |
| **USB**, the phone does not charge | [OBDLink SX](https://www.obdlink.com/products/obdlink-sx/), $49.95 at the maker | used on real drives, but out of stock there on 2026-12-24 |

Do not buy a no-name "ELM327" adapter. More: [hardware](docs/HARDWARE.md).

## Sharing and privacy

You can share your drives with EDGE-OBD, to help learn what comes before a part fails. No drive is sent until you tap *Agree and share* on the first screen. The switch for sharing is already on there: turn it off first if you do not want to share, or later in Settings.

- Trips already on the phone go too. Each is cleaned there first: no exact time, no odometer. What "anonymized" means, honestly: [cloud terms](docs/TERMS.md).
- To pick the car type the app reads the car's identification number (VIN), uses the part that says model, engine and year, and drops it at once. It is never saved, shown or sent. [Privacy](docs/PRIVACY.md)
- Videos are never sent to EDGE-OBD.
- About once a day the app looks at our release page at GitHub for a [newer version](docs/USER_GUIDE.md#new-versions). GitHub sees the phone's internet address, nothing about the car or your drives. You can switch it off.
- You can send whole trips to a **private** folder of your own at GitHub, or to your own server, instead.

**EDGE-OBD analysis**, for the 2017 Ford Edge so far: a model in the cloud looks at each drive you share, and its answer comes back to your phone. It is still learning and can be wrong. [What it does](docs/USER_GUIDE.md#edge-obd-analysis)

## Edgetastic Server

This small program for your own computer learns from the drives you add what is usual for your car, and says what changed. Still basic: [what it can and cannot do](edgetastic-server/README.md).

![Drive after drive](media/server-trends.png)

![One drive on one timeline](media/server-drive.png)

## More documents

- [Install guide](docs/INSTALL.md), also how to build the app yourself. In the app: Settings, *Guide*
- [Architecture](docs/ARCHITECTURE.md), with how to add a car, and [helping](CONTRIBUTING.md)
- As PDF: [user guide](docs/pdf/Edgetastic_User_Guide.pdf), [install guide](docs/pdf/Edgetastic_Install_Guide.pdf), [terms and privacy](docs/pdf/Edgetastic_Terms_and_Privacy.pdf)
- [Terms of use](docs/TERMS_OF_USE.md), [privacy](docs/PRIVACY.md), [security](docs/SECURITY.md)
- [Pi logger](pi-logger/README.md): an earlier recorder for the Raspberry Pi, paused, SIMULATED only

## Licence

© 2026 **Revapple Labs**, owner of EDGE-OBD and Edgetastic. Code: [MIT](LICENSE). Some data comes from others under their own terms: [NOTICE.md](NOTICE.md). No warranty, use at your own risk.

Not connected with Ford Motor Company, Edge Products or any adapter maker. Car and brand names only say what the software was made for or tried with.
