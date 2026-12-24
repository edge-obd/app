# Install Edgetastic

*For Edgetastic 0.10.0.*

| Phone | Can it run Edgetastic? |
|---|---|
| Android 8 or newer | yes |
| iPhone, iPad | **no.** See [iPhone](#iphone) |

**There is no ready-made download yet.** You build the app once on a computer and put it on the phone with a cable. If you have never done that, ask somebody who has.

## 1. Build the app on a computer

1. Install [Android Studio](https://developer.android.com/studio). In its SDK Manager add Android 15 (platform 35). You also need JDK 17.
2. Get the code: `git clone https://github.com/edge-obd/app`
3. Go into the new folder: `cd app`
4. Build it. On Windows: `gradlew.bat :app:assembleRelease`. On Mac or Linux: `sh gradlew :app:assembleRelease`

The finished app is `app/build/outputs/apk/release/app-release.apk` in that folder.

If it says that the SDK location was not found, open the folder once in Android Studio and build again.

## 2. Get the phone ready

1. In the phone's settings find *Build number* and tap it seven times. On a Samsung it is under About phone, Software information.
2. Open the new *Developer options* and switch on *USB debugging*.
3. Connect the phone to the computer and allow it when the phone asks.

## 3. Put the app on the phone

On the computer, in the same folder:

`adb install -r app/build/outputs/apk/release/app-release.apk`

`adb` comes with Android Studio. It is in the folder `platform-tools` of the Android SDK.

When it is done, you can switch *USB debugging* off again.

## 4. Start it

Open Edgetastic and follow [First start](USER_GUIDE.md#first-start) in the user guide. Before you plug anything in:

- The first screen asks whether to share your drives with EDGE-OBD. **The switch starts switched on.** Turn it off if you do not want that.
- Use a new car for the first time **parked, key on, engine off**.
- **Not for electric cars.**

## Update the app

Get the new code with `git pull`, then build and install it as before. Your trips stay on the phone.

**Use the same computer.** An app built on another computer can only be installed after the old one is removed. **Removing it deletes your trips and videos.** Save them first:

- Trips: on the Trips page tap *Pick folder*, then *Copy all to folder*.
- Videos: tap *Share* on the trip, then *Save to gallery* (Android 10 or newer).
- If you share with EDGE-OBD: Settings, Send trips, *Show my key*. Write the key down.

## iPhone

**Edgetastic cannot be installed on an iPhone or iPad.** Please do not trust a page that offers it.

The part that reads the car could mostly be used again. The screens, recording in the background and the dashcam would have to be written anew. It would also need another adapter, with Bluetooth LE or Wi-Fi, because ordinary iPhone apps cannot use USB serial adapters like the one used here.

Nobody is working on it now. First the Android version has to prove itself on real drives. If you write iPhone apps and want to start one, [open an issue](https://github.com/edge-obd/app/issues).
