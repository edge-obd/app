# User guide

*For Edgetastic 0.10.0. Information, not a diagnosis, and no warranty: [terms of use](TERMS_OF_USE.md).*

Edgetastic reads your car, shows it on gauges and records your trips. It only reads and cannot change anything in the car.

Not on your phone yet? Start with the [install guide](INSTALL.md). The pictures show made-up data.

**Find it fast:** [What you need](#what-you-need) · [First start](#first-start) · [A drive](#a-drive) · [Drive](#drive) · [Readings](#readings) · [Trips](#trips) · [Health](#health) · [Codes](#codes) · [Settings](#settings) · [Dashcam](#dashcam) · [Sharing with EDGE-OBD](#sharing-with-edge-obd) · [When something does not work](#when-something-does-not-work)

## Safety first

- **Do not look at the phone while you drive.** Set everything up while parked.
- **Warnings are hints where to look first, not a diagnosis.** The limits are provisional. "Nothing stood out" does not mean that the car is safe.
- **First time with a car:** parked, key on, engine off. If a light comes on in the car that was not on before, unplug the adapter.
- **Not for electric cars.** Never plug it into an electric Smart: it could leave that car unable to drive.

**What has been tried:** an earlier version read one real car, a 2017 Ford Edge 2.0L, through a laptop between the adapter and the phone. The adapter plugged straight into the phone has not been tried in the car yet. The other cars in the list are only simulated.

## What you need

- An Android phone, Android 8 or newer, that can use USB devices (USB OTG).
- A USB OBD2 adapter with an FTDI chip. The one used here is the OBDLink SX.
- A USB **OTG** adapter between the two. A plain charging adapter does not work.

More, also on Bluetooth adapters (not tried in a car yet): [hardware](HARDWARE.md).

## First start

1. Read *Before you start*. The switch *Share my drives with EDGE-OBD* **starts switched on**. Turn it off if you do not want to [share](#sharing-with-edge-obd). Then tap *Agree and share* or *I agree*.
2. In Settings, *Car*, choose your car. It must be the right one, because what the app asks the car follows it. Not in the list? Choose *Any other car*.
3. In Settings, *Phone*, tap *Battery settings* and allow Edgetastic. On a Samsung also add it to *Never sleeping apps*. Otherwise Android may stop a recording.
4. Park, key on, engine off. Plug the adapter into the car, then into the phone with the OTG adapter.
5. When the phone asks about the adapter, tick *always* and allow it.

**Without a car:** tap *Start demo* in Settings. It simulates one until you leave the app.

**Bluetooth:** pair the adapter in the phone's own settings, then choose it in Settings, *Adapter*. A cable that is plugged in goes first.

## A drive

With the adapter plugged in, the recording starts when the car answers. It goes on with the screen off and ends about ten minutes after the engine is off. To end it sooner, tap *Stop recording* in Settings or *Stop* in the notification.

**While the car moves only the Drive page is there.** The others come back about ten seconds after it stops.

### Recording by itself

*Record every drive by itself* is on from the start. Leave the phone and the adapter in the car. The USB adapter does not charge the phone.

- In a parked car the app rests after 10 to 30 minutes, or after 12 hours on a charger. Motion, power or plugging in the adapter wakes it.
- After a restart of the phone it goes on by itself. The phone may ask about the USB adapter again, unless you ticked *always*.
- After *Stop* it waits until you press *Start* or plug the adapter in again.

Only simulated so far: check under Trips that your first drives are there.

## Finding your way around

Slide between the six pages, or tap a name. The names are at the bottom, or at the side when the phone is sideways.

| Sign | Meaning |
|---|---|
| Blue | cold, or a reading without limits |
| Green | normal |
| Yellow | watch it |
| Red | over the limit |
| `--` | the car did not answer. A value is never guessed |

## Drive

![Drive page](../media/drive-upright.gif)

The gauges are chosen for your car, the most telling first. On the Ford Edge:

| Gauge | What it tells |
|---|---|
| Coolant | whether the engine is warm, and whether it gets too hot |
| Transmission | how hot its fluid is. Heat wears it out |
| Boost | the pressure the turbo makes. A gap to the mark that stays can point to a leak or the wastegate |
| Slip | how much the torque converter slips. Blue while it may slip, green when it holds. Yellow and red when it slips although it should hold |
| Fuel rail | the fuel pressure in front of the injectors |
| Fuel trim | how much fuel the car adds or takes away. Far from zero can point to an air leak, a sensor or the fuel supply |

On Boost and Fuel rail the mark shows what the car asked for. These two have no limits, so they never turn yellow or red. The brighter part of a bar is where the reading usually is.

*Allow* lets the app use the adapter. *Start* starts a recording if it did not start by itself.

## Readings

![Readings page](../media/readings.gif)

Live graphs of the last 1, 5 or 15 minutes. Readings that belong together share one, such as boost and its target.

Tap a graph to look back, and the time with the ✕ to return. *All readings* lists everything the car offers.

## Trips

Every recorded trip. A camera means that it has video, a green cloud that a copy is in the EDGE-OBD cloud. Trips that are only there stand at the end.

| Button | What it does |
|---|---|
| Open | shows [the page of the trip](#the-page-of-a-trip) |
| Share | [hands it to another app](#sharing-a-trip-or-a-video) |
| Copy | copies the data to the folder you picked |
| Delete | removes the trip and its video from this phone for good, after asking |
| Pick folder, Copy all to folder | copies the data of all trips, without videos |

The app never deletes a trip by itself.

### The page of a trip

![Page of a trip](../media/trip.png)

1. **What stood out**, with length, distance and top speed.
2. **Video**, if the dashcam filmed. *Keep* holds on to the piece you see, about a minute. *Sound on* plays an engine sound made from the recorded numbers. It is not a recording.
3. **Moments**, such as hard stops and misfires. Tap one, and the video starts five seconds before it.
4. **The whole trip as a bar.** The window in it is what the graphs show.
5. **The graphs.** Tap one, or hold and move the finger. All graphs and the video go there.
6. **EDGE-OBD AI**, coming soon. *Analyze with EDGE-OBD AI* only shows what is planned. You can leave your e-mail address for news.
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

- **Service:** *Enter* the mileage, and *Add service* for what gets done on the car, with the interval from the owner's manual. The app says what is due. Afterwards tap *Done today*.
- **Trends:** those that got worse come first. The green band is where the value was on the first trips. A trend needs at least 6 trips.
- **Battery:** its charge and age, only for the Ford Edge so far.
- **Trouble codes over time:** when a code was first and last seen. It only knows codes you read during a trip.

It cannot say when a part will fail.

## Codes

![Codes page](../media/codes.png)

Park, with the key on or the engine running. Start the recording if it is not running, then tap *Read codes*. The recording pauses for a few seconds.

For known codes you see the meaning, how urgent it is and where to look first. For others there is only a name or the area of the car. *Stored* codes are confirmed faults. *Pending* codes are an early warning. *Permanent* ones go away only when the car itself finds the fault gone.

Further down:

- *Emissions test*: whether a gasoline car in the US looks ready for one. The station decides
- *Saved when the fault happened*: the readings of that moment
- *The car's own test results*, on some cars: what is outside its limit, and what still passes but comes close

Only the engine computer is asked, not brakes, airbags or body. The app cannot clear codes. Clearing also wipes what a mechanic needs.

## Settings

| Card | What it is for |
|---|---|
| Car | your car. Stop the recording to change it |
| Adapter | USB cable or Bluetooth |
| Recording | start, stop and [*Record every drive by itself*](#recording-by-itself) |
| Dashcam | [films the road](#dashcam) |
| Phone | battery settings, and why the phone ended the app if it did |
| Share with my laptop | for *Edge Trips*, a laptop program that is not published. Use *Copy all to folder* instead |
| Send trips | [to EDGE-OBD](#sharing-with-edge-obd), or [to a place of your own](#sending-trips-to-a-place-of-your-own) |
| Help and manuals | manuals as PDF, also offline, and *Report a problem* |
| Terms and who made it | terms, privacy and security |

## Dashcam

Off until you switch it on, and not tried on a drive yet. Do not rely on it as evidence.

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

## Sharing with EDGE-OBD

Every trip you share helps to learn what comes before a part fails. Thank you! The app works without it too.

- **On or off:** the switch on the first screen starts switched on, but nothing is sent before you tap *Agree and share* there. Turn it off at any time in Settings, *Send trips*.
- **What is sent:** readings, trouble codes, the kind of car and the day. **Trips already on the phone are sent too.** *Wi-Fi only* is on from the start. **Videos are never sent to EDGE-OBD.**
- **What is taken out first, on your phone:** the time of day, the odometer and the trip's name. The app does not know your name, your plate or where you are. What "anonymized" can and cannot promise: [cloud terms](TERMS.md).
- **Who can read it:** you and the people who run EDGE-OBD. You get a private folder of your own.

| In Settings, Send trips | What it does |
|---|---|
| Show my key | the key to your folder. **Write it down** and show it to no one. Nobody can replace a lost one |
| Use a key I have | opens the same folder on another phone |
| Delete all | empties your folder and turns sending off. Trips on this phone stay |

To remove one trip from the cloud, tap *Delete* on it, then *Delete only in the cloud*. Deleting it from the phone leaves the cloud copy. The storage history can still hold an old one.

Before you remove the app, delete your trips from the cloud or keep the key. Without it nobody can tell which folder is yours.

EDGE-OBD can stop taking trips at any time. They then stay on your phone.

## Sending trips to a place of your own

Here trips are sent whole, with time and odometer, but without video. EDGE-OBD never sees them.

**To GitHub:**

1. Make a **private** repository on GitHub.
2. In Settings, *Send trips*, choose *My private GitHub repository* and enter it like `name/trips`.
3. Tap *Make a key at GitHub*. There choose *Only select repositories*, pick that one, and set *Contents* to *Read and write*.
4. Paste the key into the app and tap *Save*.
5. Switch on *Send every finished trip*.

The app checks that the repository is private. If it is not, nothing is sent. When the key runs out, make a new one.

**To your own server:** choose *My own server* and enter its key and its address, which must start with `https://`.

## When something does not work

| What you see | What to do |
|---|---|
| Plug the OBDLink into the phone | use an OTG adapter, not a charging adapter. Try it the other way round |
| The phone needs your OK | tap *Allow* and tick *always* |
| Another app may be using it | close other car apps |
| No car connected | push the adapter firmly into the car's plug |
| Waiting for the car | start the engine |
| It is not recording | tap *Start* on the Drive page. *Read codes* needs a running recording too |
| The Bluetooth adapter is not in the list | pair it in the phone's settings, then tap *Look again* |
| Phone storage is nearly full | make room. Until then nothing is recorded |
| A trip ends in the middle | see Settings, *Phone*, *Battery settings* |
| The dashcam cannot use the camera | close other camera apps. It tries again after half a minute |
| Trips are not sent | read the last line in Settings, *Send trips*. *Wi-Fi only* waits for Wi-Fi |

Still stuck? *Report a problem* in Settings opens our public page. Never put a number plate, an identification number or a key there.
