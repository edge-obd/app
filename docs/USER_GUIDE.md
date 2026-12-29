# User guide

*For Edgetastic 0.11.5. Information, not a diagnosis, and no warranty: [terms of use](TERMS_OF_USE.md).*

The gauges your EcoBoost should have come with: boost, fuel pressure, heat, clean firing. Edgetastic reads your car, shows it on gauges and records your trips. It only reads and cannot change anything in the car. It works with other cars too, with fewer readings.

Not on your phone yet? Start with the [install guide](INSTALL.md). The pictures show made-up data.

**Find it fast:** [What you need](#what-you-need) · [First start](#first-start) · [A drive](#a-drive) · [Drive](#drive) · [Readings](#readings) · [Trips](#trips) · [Health](#health) · [EcoBoost check](#the-ecoboost-check) · [Codes](#codes) · [Settings](#settings) · [New versions](#new-versions) · [Dashcam](#dashcam) · [EDGE-OBD analysis](#edge-obd-analysis) · [Sharing with EDGE-OBD](#sharing-with-edge-obd) · [When something does not work](#when-something-does-not-work)

## Safety first

- **Watch the road. Set the phone up while parked. Never touch it or study it while driving. If a gauge turns red, stop where it is safe, then look.** The car's own warning lamps always come first.
- **Warnings are hints where to look first, not a diagnosis.** The limits are provisional. "Nothing stood out" does not mean that the car is safe.
- **First time with a car:** go [step by step](#first-time-with-a-car). If a light comes on in the car that was not on before, unplug the adapter.
- **Not for electric cars.** Never plug it into an electric Smart: it could leave that car unable to drive.

**Proven on the road:** a 2017 Ford Edge 2.0L, over USB with the OBDLink SX and over Bluetooth with the Vgate vLinker FD, a row of readings about every 0.7 seconds. The other cars run on standard readings and are tested against a simulated car.

A full drive with the dashcam, a whole day of recording by itself and all other cars were tested with a simulated car only.

## What you need

- An Android phone, Android 8 or newer.
- An adapter for the car's OBD2 plug, over Bluetooth or USB: [what to buy today](HARDWARE.md#what-to-buy-today).
- With a USB adapter also an **OTG adapter**, a small plug that lets a phone use USB devices. A plain charging adapter does not work.

For a phone that stays in the car: [your old phone as a gauge display](#your-old-phone-as-a-gauge-display).

## First start

1. Read *Before you start*. No drive is sent until you tap *Agree and share*. The switch *Share my drives with EDGE-OBD* **is already on**: turn it off first if you do not want to [share](#sharing-with-edge-obd). Then the button says *I agree*.
2. You need not choose a car: the app [asks the car what it is](#which-car-is-it) once it is connected.
3. In Settings, *Phone*, tap *Battery settings* and allow Edgetastic. On a Samsung also add it to *Never sleeping apps*. Otherwise Android may stop a recording.
4. **Bluetooth:** pair the adapter in the phone's own settings, then choose it in the app's Settings, *Adapter*. If the vLinker FD shows two names, take the one with *Android*. **USB:** when the phone asks about the adapter, tick *always* and allow it. A cable that is plugged in goes first.
5. Now do the four steps below.

### First time with a car

1. **Parked, key on, engine off.** Plug the adapter into the car and connect it to the phone. The Drive page says *Recording* and shows the coolant temperature. No new lamp has come on in the car? Then go on. If one has, unplug the adapter.
2. **Start the engine, still parked.** The numbers move. Look at the car's lamps again.
3. **A short normal drive.** Do not touch the phone. Afterwards, parked, the drive is under Trips.
4. **[Tell us how it reads](https://github.com/edge-obd/app/issues/new?template=how-it-reads.yml)**, also when it did not work.

### Without a car

Tap *Start demo* in Settings. It simulates a drive until you leave the app, and the yellow bar says what is going on, such as a cold start or misfires. Every four minutes the troubles change: first an engine that gets hot, misfires and a battery that is not charged, then a fuel trim that drifts, boost that falls short, a slipping transmission and falling fuel pressure. On the Drive page swipe up for one scenario at a time, and down for the one before. The two moving arrows in the yellow bar show it, and a tap on them does the same:

| Scenario | What to look at | Often behind it on an EcoBoost |
|---|---|---|
| Cold start | everything is blue, coolant warms first | nothing, this is normal |
| Healthy pull | the boost needle (actual) follows the chrome pointer on the rim (requested) | nothing, this is normal |
| Coolant leak inside | one cylinder misses after standing, then runs clean | coolant that seeps into a cylinder, known on some 1.5L and 2.0L |
| Worn plug or coil | one cylinder misses only under boost | spark plugs, coils, boots |
| Wastegate or leak | the needle, actual boost, stays short of the chrome pointer, requested boost | wastegate actuator, a loose or split charge pipe |
| Weak fuel pump | the fill, actual fuel pressure, falls behind the line, requested pressure | the high-pressure fuel pump |
| Coolant loss | the coolant needle goes to yellow and red on a climb | a leak, the coolant pump |
| Stuck purge valve | the fuel trim goes to yellow, then red | the purge valve, or air that leaks in |
| Transmission slips | the slip bar inside grows and turns yellow, then red | old fluid, a worn converter or clutch |
| Towing uphill | the transmission gets too hot | heavy load, old fluid |
| Not charging | the voltage falls | alternator, belt, cable |

Each takes a minute or less and starts again by itself. The needles move as they would in a car. Only the trouble comes faster: what takes minutes or weeks on the road is there in seconds. All of it is simulated and was worked out, not recorded on cars with these faults. The app sees the sign, not which part is behind it. A car without the reading for a scenario does not show it.

The Health page then begins with what to look at for that scenario, the first thing first.

Tap *How this works* in the yellow bar for a slide show about the gauges. Each has several slides: what you see, which numbers are read, calculated or estimated, what is normal, where each color begins, why it matters on an EcoBoost, and where to look first. The gauge moves with every slide. Swipe or tap to go on, tap a name to jump to that gauge, pause it, or move the gauge yourself.

## A drive

### Which car is it

When a recording starts, the app asks the car for its identification number (VIN), uses the part that says model, engine and year, and drops it at once. It is never saved, shown or sent. After that Settings, *Car*, shows for example "2017 Ford Edge 2.0L", with engine and transmission as far as they are known.

- **The car did not tell, or the app does not know it?** Then Settings, *Car*, asks you to pick from the list. All Ford EcoBoost engines are there. Yours is not? Choose *Any other car*.
- It must be the right one, because what the app asks the car follows it. Look once whether the name fits your car.
- Is the name wrong? Tap *Pick it* and choose from the list. The app then no longer asks the car for its number, until you tap *Read from the car* again. And please [tell us](https://github.com/edge-obd/app/issues/new?template=how-it-reads.yml), without the number itself.
- A car we have not driven with shows one short warning there.

### Recording

With the adapter plugged in, the recording starts when the car answers. It goes on with the screen off and ends about two minutes after the engine is off. With *Auto drive* off it is ten minutes. To end it sooner, tap *Stop recording* in Settings or *Stop* in the notification.

**While the car moves only the Drive page is there.** The others come back about ten seconds after it stops.

### Auto drive

*Auto drive* in Settings, *Recording*, records every drive by itself. It is on from the start. Leave the phone and the adapter in the car. The USB adapter does not charge the phone.

- Two minutes after the engine is off the trip is saved. The Drive page then says *Car is off, going into standby*. Two minutes later the app lets go of the adapter and of the phone, so both can sleep. Nothing is asked of a parked car.
- In standby the phone asks the **adapter** about once an hour for the voltage at the plug, for a few seconds. The car is not asked and not woken. It works only while the phone is near the car: about 10 m with Bluetooth, or on the cable.
- When the next drive begins after an hour or more, the Drive page tells for 20 seconds what the stop took from the battery. Tap it away if it is in the way.
- These wake it at once: power in the charger, plugging in the adapter, and the car's own Bluetooth. For the last one pair the phone with the car once, as for phone calls.
- Without any of them the phone wakes when it is taken in hand, tilted or driven off. Driving off is noticed about half a minute late (measured: 26 to 50 seconds), so the first part of such a drive is missing. A charger that comes on with the ignition is the surest way.
- Woken for nothing, it looks for the car for one minute, or for five when the adapter is near, and sleeps again.
- When a drive begins, the screen comes on with the gauges.
- *Sleep now* in Settings sends it to sleep at once. It wakes with the next drive.
- After a restart of the phone it goes on by itself. The phone may ask about the USB adapter again, unless you ticked *always*.
- After *Stop recording* on a drive it waits until you press *Start* or plug the adapter in again.

Check under Trips that your first drives are there.

### Your old phone as a gauge display

An old Android phone can stay in the car as a second gauge display, next to the car's own instruments and not instead of them.

1. Use a phone you can spare, with a healthy battery. It bulges, or the screen lifts? Do not use it.
2. Take a Bluetooth adapter. With a USB adapter the phone does not charge.
3. Mount it firmly and low, out of direct sun. Not in front of the road view, an airbag or a control. Cable away from the pedals.
4. Leave *Auto drive* on and the phone on a charger that comes on with the car.
5. Take the phone out in heat and hard frost. Unplug the adapter when the car stands for days: it can drain the battery.
6. While you drive, the rules under [Safety first](#safety-first) count.
7. Look up the rules for phones on the dash where you drive.

## Finding your way around

Slide between the six pages, or tap a name. The names are at the bottom, or at the side when the phone is sideways.

**Turn the phone and every gauge spins level**, in all four ways to hold it, also when the phone's own turning is switched off. Each keeps its place on the glass, so your eye finds it where it was.

| Sign | Meaning |
|---|---|
| Blue | cold, or a reading without limits |
| Green | normal |
| Yellow | watch it |
| Red | over the limit |
| A gray number | nothing newer came for a while. It is the [last value](#slow-readings) the car gave, never a guess |
| No number | the car has not answered yet, or does not have this reading |

### Why yellow comes early

A car turns on its check engine light only when a value has gone past a limit, often for a while. The app sets its yellow lower, so you have some time to look into it before a code surprises you.

- **Misfires:** the 2017 Edge draws its own line at about 19 within 1000 turns. The app turns yellow when 3 gather in one cylinder.
- **Heat, fuel trim, slip, voltage:** yellow begins just outside what is normal while driving. The maker does not publish every limit, so these are early signs and no promise to be ahead of the light each time. Some faults set a code without any gauge moving.

## Drive

![Drive page of the Ford Edge](../media/drive-page.png)

*Demo data.*

The gauges are chosen for your car. On the 2015 to 2018 Ford Edge 2.0L three large ones hold it all, upright and sideways. The number inside belongs to the bar inside, the number at the lower rim to the needle.

| Gauge | On the needle | Inside |
|---|---|---|
| **Temp** | the coolant | the outer bar is the engine oil, the inner one the transmission fluid. The app works the oil out from other readings, it is not measured |
| **Boost** | the boost the engine has | how much the torque converter slips (*Transf. Slip*), zero at the top |
| **Fuel Trim** | how much fuel the engine adds or takes away, zero at the top | the fuel rail pressure |

- **Actual against requested.** For boost compare the needle with the chrome pointer on the rim, for rail pressure the chrome fill with the white line inside. If it stays short in a strong pull, something is missing: air in one case, fuel in the other.
- **The small chrome pointer on the rim** adds one more thing to each: on Temp the air going into the engine, on Boost what the engine requests right now, on Fuel Trim what the engine has learned over time.
- **Slip:** a short green bar at the top is good. The converter joins the engine and the automatic transmission, and slip is how much faster the engine turns. Yellow and red only when it slips although it should hold.
- **Fuel Trim:** far from zero can point to an air leak, a sensor or the fuel supply. It warns only when the needle stays out there: 20 seconds past the yellow mark, or 10 past the red one.

A warning stands at its gauge with a sign, such as a thermometer and *Coolant HOT*, clear of the other gauges. Boost and rail pressure have no limits, so they never turn yellow or red.

### The small dials

Three half dials stand at the edge of the screen, in the gaps beside the large ones. The ring of each is the last 30 minutes. When it is full, the oldest part goes.

| Small dial | Inside | On the ring |
|---|---|---|
| **Load** | the total load of engine, transmission, turbo and alternator, [calculated](#load) | a bar is work, longer and brighter when harder. Low loads are drawn larger, so that small differences show. A dot is next to nothing. Blue means that something is still cold. Gray means that coolant, oil and transmission are warm: ready for strong acceleration |
| **Misfires** | a bar for each cylinder, and from the first misfire on the number of this drive | only dots while nothing was missed. A line where the engine missed, longer for more: light gray for single ones, yellow where they gathered |
| **Battery** | the voltage, and the charge as the car estimates it | the voltage. It should stay high while you drive. Yellow when it was too low |

**An empty bar means that this cylinder missed nothing. The more gray lines, the more misfires:** one, three and ten can be told apart at a glance. One or two far apart are light gray: the car accepts them. From 3 in the same cylinder within 1000 turns of the engine the bar turns yellow, from 19 red, and it stays so for five minutes. 19 is where the 2017 Edge itself draws the line, by its own test results. For other cars the app assumes the same share.

### Load

100 % is about the most the 2017 Edge gave on its recorded drives. It says how hard the systems work together:

- **Engine and transmission:** the force of the engine, from the pressure in its manifold, times what the torque converter makes of it while you pull away.
- **Alternator:** its current, against the most seen on that car.
- **Turbo:** its boost, against the most it can give.

Alternator and turbo fill a part of the room that the engine leaves, so the total never passes 100. On that car a warm idle is about 15 %, a steady highway about 35 %, and a hard pull 80 % and more. How much a converter adds and how much each part counts are assumed, not measured. **Air conditioning** has no reading of its own. It shows only by what it costs the engine and the alternator. 100 % is not a fault: the ring stays gray.

Right after a cold start the engine burns late on purpose, to heat its catalyst. While the car stands, that part is taken off, by an assumed share. Other cars start from the engine load they tell themselves, which is higher at idle, and leave out what they do not tell. *Total load* on the Readings page shows it over time.

### Slow readings

Every number stays until a newer one comes, so no gauge goes blank on a drive. When nothing newer came for about ten seconds longer than expected, the number turns gray. Some things change slowly, such as the transmission fluid, the intake air or the misfire count. The app reads them less often, so they can be minutes old and still white.

While the adapter connects again, all numbers stay for up to two minutes, in gray. The recording and the graphs hold only what was really read.

### Other cars

Other EcoBoost engines have three large gauges too. The second one has boost on the needle and spark timing inside. The remaining cars show single gauges for what they answer. The boost and rail pressure the engine asks for, converter slip, transmission temperature and battery charge are Ford's own readings and come with the 2015 to 2018 Edge 2.0L.

*Allow* lets the app use the adapter. *Start* starts a recording if it did not start by itself.

## Readings

![Readings page](../media/readings.gif)

Live graphs of the last 1, 5 or 15 minutes. Readings that belong together share one, such as boost and its target.

Tap a graph to look back, and the time with the ✕ to return. *All readings* lists everything the app reads from this car. With *Ask the car less* on, some are left out.

## Trips

Every recorded trip. A camera means that it has video. The cloud on the right tells where the trip is:

| Cloud | Meaning |
|---|---|
| Green with a check, *Uploaded* | a copy is in the EDGE-OBD cloud or in the place of your own |
| Blue with an arrow, *Waiting* | it goes out by itself with the next allowed network |
| Gray and crossed out, *Not sent* | only on this phone: sending is off, or it was deleted from the cloud |

Trips that are only there stand at the end, and so does the [archive](#older-drives-the-archive).

| Button | What it does |
|---|---|
| Open | shows [the page of the trip](#the-page-of-a-trip) |
| Share | [hands it to another app](#sharing-a-trip-or-a-video) |
| Copy | copies the data to the folder you picked |
| Delete | removes the trip and its video from this phone for good, after asking |
| Pick folder, Copy all to folder | copies the data of all trips, without videos |

### Older drives: the archive

The list shows the newest 10 drives. When you share with EDGE-OBD, older ones are cleared from this phone to save room, but only after the cloud has shown at that moment that it holds every row of them. They stand in one line at the end: tap *Show*, then *Open*, and the drive is fetched from the cloud.

- **It stays on the phone** when it is waiting, not sent, or just open, and whenever there is no connection.
- **Videos are never cleared this way**, and Health and code history go on counting archived drives.
- **The copy in the cloud is the cleaned one:** the readings are all there, the time of day and the odometer stay on the phone.
- **Deleting an archived drive deletes the last copy.** The app says so first.
- *Delete all* in the cloud and a change of your key bring archived drives back to the phone first.
- **To keep everything on the phone**, turn off *Archive older drives* in Settings, *Recording*. With sharing off nothing is cleared. If you send trips to a place of your own, older ones are only folded away.

Otherwise the app never deletes a trip by itself.

### The page of a trip

![Page of a trip](../media/trip.png)

1. **What stood out**, with length, distance and top speed.
2. **Video**, if the dashcam filmed. *Keep* holds on to the piece you see, about a minute. *Sound on* plays an engine sound made from the recorded numbers. It is not a recording.
3. **Moments**, such as hard stops and misfires. Tap one, and the video starts five seconds before it.
4. **The whole trip as a bar.** The window in it is what the graphs show.
5. **The graphs.** Tap one, or hold and move the finger. All graphs and the video go there.
6. **EDGE-OBD analysis**, on the Ford Edge, if you switched it on: [what the model says about this trip](#edge-obd-analysis). On other cars the page *EDGE-OBD AI* tells what is planned, and you can leave your e-mail address for news.
7. **The car**, one card for each part, those that need attention first.

### Sharing a trip or a video

Without video, *Share* hands the data to an app you pick. With video you choose first:

- *Video and data*, *Just the video* or *Just the data*, and which pieces of video
- *Another app*, or *Save to gallery* (Android 10 or newer)
- *YouTube* or *Instagram*, with *Just the video* and one piece at a time. Without that app its web page opens: use *Save to gallery* first, then pick the video there

It goes out with your own account. **Look at the video first:** it may show faces, number plates and where you live.

## Health

![Health page](../media/health.png)

The newest trips are compared with the first ones of the same car.

- **Wear of the parts:** how far the readings of each part have moved. More [below](#wear-of-the-parts).
- **EcoBoost check**, on cars with an EcoBoost engine: what such an engine lives by, line by line, and what your trips say about it. More [below](#the-ecoboost-check).
- **Service:** *Enter* the mileage, and *Add service* for what gets done on the car, with the interval from the owner's manual. The app says what is due. Afterwards tap *Done today*.
- **Trends:** those that got worse come first. The green band is where the value was on the first trips. A trend needs at least 6 trips.
- **Battery:** its charge and age, on the Ford Edge.
- **Vampire drain:** what the parked car took from the battery, over how many hours, and how much that is all the time in milliamps. **An estimate:** it takes a battery of 70 Ah for granted. Best with the charge the Ford Edge tells before and after a stop. Other cars: only from the voltage, which shows a large drain and no small one.
- **Trouble codes over time:** when a code was first and last seen. It only knows codes read during a trip.

It cannot say when a part will fail.

### Wear of the parts

**Signs of wear against your car's own first trips. Not the life that is left.** Tap a part for the numbers, then and now, and for what else can cause the same signs.

| Part | What the app compares |
|---|---|
| Spark plugs and coils | misfires |
| Turbo and charge pipes | how long the boost needs to arrive |
| High-pressure fuel pump | how far the fuel pressure stays under what is asked |
| Injectors and air leaks | how much the engine corrects its fuel |
| Cooling system | the highest coolant temperature, and the time to warm up |
| Transmission | engine turns for the same road speed, and the highest fluid temperature |
| Battery | the voltage with the engine off |
| Alternator and belt | the charging voltage |

- An empty bar means no change. Half full and yellow is where a change begins to count, full and red is twice that.
- It needs at least 6 trips. The limits are provisional. You see only the parts your car tells something about.
- Brakes, tires and filters have no reading. They go by the mileage you enter under *Service*.

### The EcoBoost check

One line for each thing a small turbo engine lives by, the most urgent first. Tap a line for what it means and where to look first.

| Line | What the app looks at |
|---|---|
| Boost, asked and arrived | how long it takes from asking for boost until it is there¹ |
| Fuel pressure, asked and arrived | how far the fuel rail stays under the pressure the engine asks for |
| Misfires by cylinder | whether the same cylinder leads again and again, above all after a cold start |
| Fuel trim and gas | fuel trim: how much the engine corrects its fuel, and whether that changed with a fill-up² |
| Charge air and knock | knock (fuel that burns too early), the engine's octane adjustment, and how hot the charge air gets |
| Coolant and oil heat | the highest temperatures, and whether the engine warms up slower than before |
| Transmission heat and slip | fluid temperature, and whether the engine turns more for the same speed |
| Battery | charge as the car estimates it, and voltage |

| It says | Meaning |
|---|---|
| Look here first | clearly out of line, or a stored trouble code belongs to it |
| Watch | it moved, or a pending code belongs to it |
| Nothing unusual seen | in the trips it counted. Not a promise that all is well |
| Not enough trips yet | most lines need at least 6 |
| This car does not tell | your car gave no such reading. Most often the case for the first two lines, except on the 2015 to 2018 Edge 2.0L |

**Gas quality** compares the trips on each tank. One odd fill-up proves nothing.

**No reading shows the coolant level.** Ford has a [bulletin about coolant getting into the cylinders](https://static.nhtsa.gov/odi/tsbs/2022/MC-10214126-0001.pdf) of the 2015 to 2018 Edge and the 2017 to 2019 Fusion, Escape, MKZ and MKC with the 2.0L. Look at the tank now and then, engine cold, and **never open a hot cap**. If the level keeps dropping, have a shop test it.

¹ Ford's own check calls it a fault at more than 4 PSI short for 5 seconds: [OBD summary 2020 to 2023](https://www.fordservicecontent.com/Ford_Content/catalog/motorcraft/OBD-Operations-Summary-Gasoline-2020-2023.pdf), page 91. ² Ford asks for at least 87 octane and recommends 91 or more for best performance: [owner's manual of the 2017 Edge](https://www.fordservicecontent.com/Ford_Content/Catalog/owner_information/2017-Ford-Edge-Owners-Manual-version-2_om_EN-US_EN-CA_03_2017.pdf), "Choosing the Right Fuel". For your car, its own manual counts.

## Codes

![Codes page](../media/codes.png)

Every two minutes the app asks one short question: is the engine light on, and how many codes are stored? Only when that is news it reads the codes by itself, at the next stop. Pending codes do not switch the light on, so read now and then yourself. For that, park with the key on or the engine running. Start the recording if it is not running, then tap *Read codes*. That also brings the readings saved with a fault and the car's own test results. The recording pauses for a few seconds each time.

For known codes you see the meaning, how urgent it is and where to look first. For others there is only a name or the area of the car. *Stored* codes are confirmed faults. *Pending* codes are an early warning. *Permanent* ones go away only when the car itself finds the fault gone.

On the Ford Edge 2.0L of 2015 to 2018 a code also changes what the app looks at. For a misfire code the counters of each cylinder come sooner, for a fuel code the trims and the fuel pumps, and so on. The boost and engine speed keep their pace, others may come a little later, and the limit on requests to the car stays the same. A few extra readings join on the next drive.

*Code history* lists every code the app has read on this car, with the day it was first and last seen and how it ended:

| It says | What that means |
|---|---|
| Still there | it was in the newest reading |
| Went away by itself | it is gone, and the car's own count since codes were cleared kept running |
| Codes were cleared | that count began anew. A scan tool does that, and a disconnected battery can too. It does not mean repaired |
| Gone, not known how | this car did not tell the count |

What comes and goes between two readings is not seen.

Further down:

- *Emissions test*: whether a gasoline car in the US looks ready for one. The station decides
- *Saved when the fault happened*: the readings of that moment
- *The car's own test results*, on some cars: what is outside its limit, and what still passes but comes close

Only the engine computer is asked, not brakes, airbags or body. The app cannot clear codes. Clearing also wipes what a mechanic needs.

## Settings

| Card | What it is for |
|---|---|
| Car | *Read from the car* or *Pick it* from the list. Stop the recording to change it |
| Adapter | USB cable or Bluetooth |
| Units | °F or °C, miles or kilometers |
| Recording | start, stop, [*Auto drive*](#auto-drive), *Read the Ford-only readings* and [*Ask the car less*](#how-much-the-car-is-asked) |
| Demo | a [simulated car](#without-a-car), to try every page |
| Dashcam | [films the road](#dashcam) |
| Phone | battery settings, and why the phone ended the app if it did |
| Share with my laptop | for *Edge Trips*, a laptop program that is not published. Use *Copy all to folder* instead |
| EDGE-OBD analysis | sends finished trips [to EDGE-OBD](#sharing-with-edge-obd), or [to a place of your own](#sending-trips-to-a-place-of-your-own) |
| Share this app | the link to this project |
| Tell me about new versions | looks for a [newer version](#new-versions) and asks you. Can be switched off |
| Guide | every page in one picture with numbers, also offline, and *Report a problem* |
| Terms and who made it | terms, privacy and security |

A crossed-out sign on a card means that this part is off or not found.

### How much the car is asked

*Ask the car less* is on from the start. The app then reads only what the gauges, Health and the analysis need, at most 7.5 requests a second, and less when the car or the adapter answers slowly.

Within that limit it looks at what is changing:

- Boost comes more often while it changes. Slip too when the engine works hard.
- What stands still is read rarely.
- When something happens, such as a misfire or high temperature, it reads what explains it more often for a while.

### New versions

About once a day the app looks at our [release page at GitHub](https://github.com/edge-obd/app/releases/latest). If there is a newer version, it asks whether you want to update.

- It asks only when the car is parked and nothing is being recorded.
- It downloads only after you tap. Then Android asks once more. Your trips stay.
- It takes only a file signed with the same key as the app on your phone. An app you [built yourself](INSTALL.md#update-the-app) has another key.
- GitHub sees the phone's internet address, as with any web page. Nothing about the car or your drives is sent.
- Do not want it? Switch off *Tell me about new versions* in Settings.

## Dashcam

Off until you switch it on. Do not rely on it as evidence.

1. In Settings, *Dashcam*, switch on *Film during trip recording* and allow the camera.
2. Choose the camera: the back one looks at the road, the one on the screen side into the car.
3. Fix the phone where it does not block your view, the airbags or the controls.
4. Tap *Film 10 seconds to check the view*.
5. Choose the picture and the room for video. The small one takes about half a gigabyte an hour.

Good to know:

- **When the room is full, the oldest video is deleted first.** What you mark with *Keep* stays until you delete the trip. A hard stop or a jolt keeps a piece longer, but not for good.
- It pauses about ten seconds after the car stops. It does **not** watch a parked car.
- It records no sound, and the video stays on this phone unless you share it.
- After a restart of the phone open the app once, or Android does not let it film.
- It stops when the phone gets too hot (Android 10 or newer).
- Some places have rules about dashcams. Please look up yours.

## EDGE-OBD analysis

Beta, for the 2017 Ford Edge. A finished trip goes to the EDGE-OBD cloud, a model on a computer there looks at it, and its answer comes back to your phone. Nothing of it runs on the phone.

- You see it on Readings, Trips and Health: what was unusual, what was as expected, and how sure that is.
- It says "still learning" until it knows enough trips of your car.
- It is a hint where to look, not a diagnosis. It can be wrong or miss a fault.
- It needs [sharing with EDGE-OBD](#sharing-with-edge-obd) to be on. Turn it off in Settings, *EDGE-OBD analysis*.

## Sharing with EDGE-OBD

Shared trips may help to learn what comes before a part fails. Everything except the EDGE-OBD analysis works without it.

- **On or off:** no drive is sent until you tap *Agree and share* on the first screen. The switch for sharing is already on there: turn it off first if you do not want to share. You can turn it off at any time in Settings, *EDGE-OBD analysis*.
- **What is sent:** readings, trouble codes, the kind of car and the day. **Trips already on the phone are sent too.** *Wi-Fi only* is on from the start. **Videos are never sent to EDGE-OBD.**
- **What is taken out first, on your phone:** the time of day, the odometer and the trip's name. The app does not know your name, your plate or where you are. What "anonymized" can and cannot promise: [cloud terms](TERMS.md).
- **Who can read it:** you and the people who run EDGE-OBD. You get a private folder of your own.

| In Settings, EDGE-OBD analysis | What it does |
|---|---|
| Show my key | the key to your folder. **Write it down** and show it to no one. Nobody can replace a lost one |
| Use a key I have | opens the same folder on another phone |
| Delete all | empties your folder and turns sending off. Trips on this phone stay, and archived ones come back to it first |

To remove one trip from the cloud, tap *Delete* on it, then *Delete only in the cloud*. Deleting it from the phone leaves the cloud copy.

**What deleting does:** It is gone from your folder at once. An old copy stays in the storage history until we clear it, and what a model has learned from it stays.

**Older drives:** once they are safe there, the phone may [clear its own copy](#older-drives-the-archive). It is not a backup service: copy what matters to you to a folder of your own.

Before you remove the app, delete your trips from the cloud or keep the key. Without it nobody can tell which folder is yours.

## Sending trips to a place of your own

Here trips are sent whole, with time and odometer, but without video. EDGE-OBD never sees them.

**To GitHub:**

1. Make a **private** repository at GitHub. That is a folder of your own there, and only you can open it.
2. In Settings, *EDGE-OBD analysis*, choose *My private GitHub repository* and enter it like `name/trips`.
3. Tap *Make a key at GitHub*. There choose *Only select repositories*, pick that one, and set *Contents* to *Read and write*.
4. Paste the key into the app and tap *Save*.
5. Switch on *Send every finished trip*.

The app checks that the repository is private. If it is not, nothing is sent. When the key runs out, make a new one.

**To your own server:** choose *My own server* and enter its key and its address, which must start with `https://`.

## When something does not work

| What you see | What to do |
|---|---|
| No adapter. Plug it in, or pick a Bluetooth one in Settings | use an OTG adapter, not a charging adapter. Try it the other way round |
| The phone needs your OK | tap *Allow* and tick *always* |
| Another app may be using it | close other car apps |
| No car connected | push the adapter firmly into the car's plug |
| Waiting for the car | turn the key on. If it still waits, start the engine |
| Asking the car which sensors it has | wait. With a new car or adapter this takes up to half a minute over Bluetooth. Once two trips gave the same answers, the app remembers them and the gauges come within seconds. After twenty trips, or when something no longer answers, it asks again |
| It is not recording | tap *Start* on the Drive page. *Read codes* needs a running recording too |
| The Bluetooth adapter is not in the list | pair it in the phone's settings, then tap *Look again*. Only Bluetooth Classic works: [which adapters](HARDWARE.md#over-bluetooth) |
| It takes the cable, not Bluetooth | a cable that is plugged in goes first. Pull it out |
| Some gauges stay empty over Bluetooth | wait a moment, slow readings take turns. If they stay empty, please [tell us](https://github.com/edge-obd/app/issues/new?template=how-it-reads.yml) |
| Phone storage is nearly full | make room. Until then nothing is recorded |
| A trip ends in the middle | see Settings, *Phone*, *Battery settings* |
| The dashcam cannot use the camera | close other camera apps. It tries again after half a minute |
| Trips are not sent | read the last line in Settings, *EDGE-OBD analysis*. *Wi-Fi only* waits for Wi-Fi |

Still stuck? *Report a problem* in Settings, *Guide*, opens our public page. Never put a number plate, an identification number or a key there.
