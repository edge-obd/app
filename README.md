<p align="center"><img src="media/icon.png" width="120" alt="Edgetastic icon"></p>

<h1 align="center">Edgetastic for Android</h1>

<p align="center"><b>The gauges your Ford® EcoBoost® should have come with.</b></p>

<p align="center">Know before it breaks. <sub>Early signs, not a diagnosis. Never a failure date.</sub></p>

Boost falls short, one cylinder misses, fuel pressure sags. The dash says nothing until a limit is passed, and then lights the same lamp for all three.

**Edgetastic** is a free, open source Android app that puts them on gauges you read at a glance. It records every drive and shows when your car starts to drift from its own past.

![Driving with Edgetastic](media/drive-sideways.gif)

<sub>Demo data: onto the highway with the foot down. What each gauge says: [user guide](docs/USER_GUIDE.md#drive).</sub>

**[Install](docs/INSTALL.md)** · **[User guide](docs/USER_GUIDE.md)** · **[Does it read my car?](#cars)** · **[Tell us how it reads](https://github.com/edge-obd/app/issues/new?template=how-it-reads.yml)**

**[Download the app](https://github.com/edge-obd/app/releases/latest)** on the phone: the file ending in `.apk`. No account, no ads, no payment. The demo in Settings needs no car and has a tour of the gauges.

<table><tr>
<td width="50%" align="center" valign="top"><a href="https://youtu.be/VV2fpDyJfJk"><img src="media/film-ai.webp" alt="Watch on YouTube: a see-through engine next to a list of the troubles the AI looks for"></a><br><b><a href="https://youtu.be/VV2fpDyJfJk">Meet Edgetastic</a></b><br><sub>Three minutes: what each gauge shows, what the AI learns from your drives, and other car apps next to it.</sub></td>
<td width="50%" align="center" valign="top"><a href="https://youtu.be/_y8KisLb1Qo"><img src="media/film.webp" alt="Watch on YouTube: a 3D engine with a glowing gearbox and the gauges on a phone"></a><br><b><a href="https://youtu.be/_y8KisLb1Qo">Car not feeling right?</a></b><br><sub>One minute: why we made it.</sub></td>
</tr></table>

<sub>Both on YouTube, with sound. The car and the engine are animation. The AI part is still learning: early signs, not a diagnosis.</sub>

## Problems it solves

| The problem | What Edgetastic does |
|---|---|
| **The light comes on out of nowhere** | Shows the readings behind it. Misfires turn yellow at 3 in one cylinder within 1000 turns of the engine |
| **There is a code, and nobody says what it means** | Puts known codes in plain words: how urgent, where to look first, and later how each one ended |
| **It acts up, and at the shop it is gone** | Keeps the drive. Tap the moment, and all graphs go there |
| **Is this still normal for my car?** | Compares new trips with your car's own first ones, part by part, from six trips on |
| **It pulls weaker than it used to** | Shows boost and fuel pressure next to what the engine asks for*, so you see which one falls short |
| **It runs rough** | Counts misfires for each cylinder and shows whether the same one leads again and again |
| **The battery is weak in the morning** | Estimates what the parked car took from it, and over how many hours* |

<sub>\* With Ford® readings, on the 2015 to 2018 Edge 2.0L. On other cars the battery shows only a large drain. The app shows the sign, not which part is behind it.</sub>

## The approach

- **Yellow comes early.** Misfires, heat, fuel trim, slip and voltage turn yellow while there is still time to look.
- **Every drive, by itself.** With the adapter plugged in, recording starts when the car answers and ends about two minutes after the engine is off. [How that works](docs/USER_GUIDE.md#a-drive)
- **It only reads.** It cannot clear a code, reset, program or switch anything. Each car has a fixed list of permitted requests, and no setting or file can add to it. [How that works](docs/SAFETY.md)
- **It asks for what matters now.** Boost more often while it changes, slow things rarely.

## Your old phone, a second gauge display

In a mount and on a charger an old Android phone lights up with the gauges when the drive begins, records by itself and goes into standby when the car is off.

- **For this use take a Bluetooth adapter.** A USB adapter occupies the phone's plug, so the phone does not charge.
- Mount it firmly and low, clear of your view, the airbags and the controls. Cable away from the pedals.
- **Watch the road. Set it up while parked. Never touch it or study it while driving. If a gauge turns red, stop where it is safe, then look.** The car's own warning lamps always come first.
- Take the phone with you in heat and hard frost. Unplug the adapter when the car stands for days.

It adds gauges. It does not replace the ones in the car.

## Gauges that explain themselves

Blue is cold or has no limit, green is right, yellow is a warning, red means act. On the 2015 to 2018 Edge 2.0L three large gauges show temperatures, boost with slip inside, and fuel trim with rail pressure inside. Three small ones show load, misfires and battery.

![Temperature gauge: coolant, transmission and oil on a climb that is too much for the coolant](media/gauge-coolant.gif)

| | |
|---|---|
| ![Boost gauge: the needle follows the chrome pointer](media/gauge-boost.gif)<br>**Boost.** The needle should follow the chrome pointer. The white line is the most of this drive. | ![Fuel trim gauge with rail pressure inside: the fill falls behind the line](media/gauge-rail.gif)<br>**Fuel rail.** When the chrome bar keeps falling behind the white line, look at the fuel supply first. |
| ![Slip inside the boost gauge: pulling away, locked, slipping](media/gauge-slip.gif)<br>**Converter slip, inside.** Blue while the transmission slips on purpose, yellow and red when it should hold. | ![Fuel trim gauge far to the right: the engine keeps adding fuel, yellow and then red](media/gauge-trim.gif)<br>**Fuel trim.** Straight up means nothing to correct. A lean shows which way the engine corrects. |

## Six pages

| Page | What it does |
|---|---|
| Drive | the gauges, chosen for your car. While the car moves this is the only page |
| Readings | live graphs of readings that belong together |
| Trips | what stood out on each drive, all graphs on one timeline. Dashcam: coming soon |
| Health | which cylinder misfires most, wear of the parts, trends, the battery of the parked car, and what service is due |
| Codes | trouble codes in plain words, where to look first, and how each one ended: still there, went away by itself, or cleared |
| Settings | car, adapter, units, recording, sharing, and the demo |

| Drive | Readings | Codes | Health |
|---|---|---|---|
| ![Drive page upright](media/drive-upright.gif) | ![Readings page with graphs](media/readings.gif) | ![Codes page](media/codes.png) | ![Health page](media/health.png) |

## System limitations

- **It cannot see** the coolant level, the oil level, the oil pressure, leaks, a cracked flexplate, bearings or brakes. Look at the coolant tank now and then, engine cold, cap closed. Ford® has a [bulletin about coolant getting into the cylinders](https://static.nhtsa.gov/odi/tsbs/2022/MC-10214126-0001.pdf) of some 2.0L engines.
- **It shows the sign, not the part.** Warnings say where to look first. They are not a diagnosis, and never a failure date.
- **It cannot clear a code** or change anything in the car, not even on request.
- **It asks the engine computer,** and on the Edge 2.0L a few others. Brakes, airbags and body have codes of their own.
- **What you see depends on the car.** Readings marked * come with the 2015 to 2018 Edge 2.0L. Other cars run on standard OBD2 readings, checked against a simulated car.
- **Engine oil temperature and load are worked out,** not measured.
- **Over Bluetooth a row of readings takes about 0.7 seconds.** Slow readings, such as the transmission fluid, take turns and come less often.
- **It compares from six trips on.** Before that there is no normal to compare with.

## Cars

The app asks the car what it is. If the car does not tell, you choose from a list.

| Engine | Found in (US, model years) |
|---|---|
| **2.0L EcoBoost, with Ford® readings** | **Edge 2015 to 2018** |
| 2.0L, the generation of that Edge | Fusion and Lincoln MKZ 2017 to 2020, Escape and Lincoln MKC 2017 to 2019 |
| 2.0L with 8 gears | Edge 2019 to 2024, Escape and Lincoln Corsair from 2020, Lincoln Nautilus from 2019, Bronco Sport from 2021, Maverick from 2022 |
| 2.0L, first generation | Edge 2012 to 2014, Explorer 2012 to 2015, Escape, Fusion and Lincoln MKZ 2013 to 2016, Taurus 2013 to 2017, Focus ST 2013 to 2018, Lincoln MKC 2015 to 2016 |
| 1.0L, 3 cylinders | Fiesta 2014 to 2017, Focus 2015 to 2018, EcoSport 2018 to 2021 |
| 1.5L, 3 cylinders | Escape from 2020, Bronco Sport from 2021 |
| 1.5L, 4 cylinders | Fusion 2014 to 2020, Escape 2017 to 2019 |
| 1.6L | Escape 2013 to 2016, Fusion 2013 to 2014, Fiesta ST 2014 to 2019, Transit Connect 2014 to 2016 |
| 2.3L | Mustang, Explorer, Ranger, Bronco, Focus RS. Lincoln MKC, Corsair |
| 2.7L V6 | Edge Sport and ST, F-150, Bronco, Ranger, Fusion Sport. Lincoln MKX, Nautilus, Continental |
| 3.0L V6 | Explorer, Bronco Raptor, Ranger Raptor. Lincoln Aviator, MKZ, Continental |
| 3.5L V6 | F-150, Expedition, Explorer Sport, Flex, Taurus SHO, Transit. Lincoln Navigator, MKS, MKT |

<sub>Models and years from the lists of the US [fuel economy site](https://www.fueleconomy.gov/feg/download.shtml).</sub>

**What the other engines give:** boost, rail pressure, fuel trim, coolant, voltage, misfires by cylinder (3, 4 or 6), codes and the car's own test results, as far as the car answers them. Your report adds more.

**Other cars in the list:** Toyota RAV4 2004, Chrysler Sebring V6 2006, Saab 9-3 2.0T 2006, Smart fortwo 2008 to 2017 with a petrol engine (**never plug this into an electric Smart**), and *Any other car* with standard readings and codes.

### Tell us how it reads

After the [first drive](docs/USER_GUIDE.md#first-time-with-a-car) send a report, about ten minutes: [**how does it read on my car?**](https://github.com/edge-obd/app/issues/new?template=how-it-reads.yml) The form needs a free GitHub account and shows your user name. Please post no identification number (VIN), plate or trip file.

## What you need

1. An Android phone, version 8 or newer.
2. An adapter for the car's OBD2 plug, see below.
3. With a USB adapter also an **OTG adapter**. It lets a phone use USB devices. A plain charging adapter will not do.

| | Adapter |
|---|---|
| **Bluetooth**, also for a phone that stays in the car | [Vgate vLinker FD](https://www.vgatemall.com/products-detail/i-29/), tested |
| | [OBDLink MX+](https://www.obdlink.com/products/obdlink-mxp/), $139.95 at the maker, supported by specification |
| **USB**, the phone does not charge | [OBDLink SX](https://www.obdlink.com/products/obdlink-sx/), $49.95 at the maker, tested |

Do not buy a no-name "ELM327" adapter. More: [hardware](docs/HARDWARE.md).

## Edgetastic Server

**A development platform for working with your own data.** It runs on your own computer, takes the drives you recorded and gives you a place to try ideas on them:

- **See it:** all readings of a drive on one timeline, and drive after drive.
- **Compare it:** what is usual for your car, what moved, and where that points to.
- **Build on it:** Python and React, open source. The rules are plain files you can change, and a simulated car is included.

Your data stays on your computer. [Start it](edgetastic-server/README.md)

![Drive after drive](media/server-trends.png)

![One drive on one timeline](media/server-drive.png)

<sub>Demo data.</sub>

## Using AI to find the black swans in a system

A black swan is the rare thing nobody was looking for. In a car it hides between the gauges: every reading looks normal by itself, only together they do not fit.

We train on **NVIDIA graphics cards**: they model anonymized drives and work out better ways to see faults. **The model and the data behind it are private for now.** Here is what we do with them:

![Shared drives, simulated faults put in, a network on an NVIDIA graphics card, and the one drive that does not fit](media/black-swan.png)

1. **Shared drives come in.** Only from people who chose to share, and cleaned on their phone first.
2. **We put faults in.** Real faults are rare, so we simulate them in healthy drives, from tiny to large, and always know the right answer.
3. **The model trains on NVIDIA cards.** It learns how boost, fuel, heat, speed and load move together, and what one reading should be when it knows all the others.
4. **We test it on drives it has never seen.** What finds more faults with fewer false alarms stays.

The result comes back to the phone in plain words: what was unusual, and where to look. That is the [EDGE-OBD analysis](docs/USER_GUIDE.md#edge-obd-analysis), in beta.

Want to help? [Share your drives](docs/USER_GUIDE.md#sharing-with-edge-obd) in the app, or [work on it with us](CONTRIBUTING.md). What is sent and what is taken out first: [privacy](docs/PRIVACY.md) and [cloud terms](docs/TERMS.md).

## More documents

- [Install guide](docs/INSTALL.md), also how to build the app yourself. In the app: Settings, *Guide*
- **[Work on it with us](CONTRIBUTING.md):** set up, build, test, send a change. And the [architecture](docs/ARCHITECTURE.md), with how to add a car
- As PDF: [user guide](docs/pdf/Edgetastic_User_Guide.pdf), [install guide](docs/pdf/Edgetastic_Install_Guide.pdf), [terms and privacy](docs/pdf/Edgetastic_Terms_and_Privacy.pdf)
- [Terms of use](docs/TERMS_OF_USE.md), [privacy](docs/PRIVACY.md), [security](docs/SECURITY.md)
- [Pi logger](pi-logger/README.md): an earlier recorder for the Raspberry Pi, paused

## Licence

© 2026 **Revapple Labs**, owner of EDGE-OBD and Edgetastic. Code: [MIT](LICENSE). Some data comes from others under their own terms: [NOTICE.md](NOTICE.md). No warranty, use at your own risk.

**Ford® and EcoBoost® are registered trademarks of Ford Motor Company, the US car maker.** Edgetastic and EDGE-OBD are independent. They are not affiliated with, authorized, endorsed or sponsored by Ford Motor Company, nor by Edge Products or any adapter maker. Car, engine and brand names belong to their owners and only say which cars and adapters the app works with.
