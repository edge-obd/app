# Install Edgetastic

*For Edgetastic 0.11.0.*

| Phone | Can it run Edgetastic? |
|---|---|
| Android 8 or newer | yes |
| iPhone, iPad | **no.** See [iPhone](#iphone) |

## The easy way: download it

1. **On the phone**, open **https://github.com/edge-obd/app/releases/latest**
2. Under *Assets* tap the file that ends in `.apk`.
3. Open it when the download is done.
4. Android asks whether your browser may install apps. Allow it, go back and tap *Install*. You can take that permission back afterwards.
5. [Start it](#start-it).

Get it only from that page. Copies from other places may have been changed.

**Did you build an earlier version yourself?** The ready-made app is signed with another key, so it cannot go over yours. First [save your trips](#before-you-remove-the-app), then remove the old app, then install this one.

## Start it

Open Edgetastic and follow [First start](USER_GUIDE.md#first-start) in the user guide. Before you plug anything in:

- No drive is sent until you tap *Agree and share* on the first screen. The switch for sharing is already on there: turn it off first if you do not want to share.
- Follow the steps for the [first time with a car](USER_GUIDE.md#first-time-with-a-car).
- **Not for electric cars.**

## Update the app

**The ready-made app** looks about once a day for a new version and asks you, only when the car is parked and nothing is being recorded. Tap to download it, and Android asks once more. Your trips stay on the phone. More, and how to switch it off: [new versions](USER_GUIDE.md#new-versions). You can also download the new file from the page above and open it.

**An app you built yourself:** in the folder `app` type `git pull` to get the new code, then build and install it as before. Your trips stay on the phone. Use the same computer: an app built on another one has another key and can only be installed after the old one is removed.

## Before you remove the app

**Removing it deletes your trips and videos.** Archived drives are only in the cloud: with your key you can open them again. Save the others first:

- Trips: on the Trips page tap *Pick folder*, then *Copy all to folder*. The files are yours to keep. The app cannot read them in again.
- Videos: tap *Share* on the trip, then *Save to gallery* (Android 10 or newer).
- If you share with EDGE-OBD: Settings, EDGE-OBD analysis, *Show my key*. Write the key down.

## Build it yourself

For people who want to look inside or change something. You build the app on a computer and put it on the phone with a cable.

**It gets a key of its own.** The ready-made app cannot go over it, and it cannot go over the ready-made app. To change from one to the other, [save your trips](#before-you-remove-the-app) and remove the app first.

### 1. Build the app on a computer

**Install first:**

- [Android Studio](https://developer.android.com/studio). Open it once. In its SDK Manager add Android 15 (platform 35)
- [Git](https://git-scm.com/downloads), which fetches the code
- [JDK 17](https://adoptium.net/temurin/releases/?version=17), which builds it

**Then open a window for typing commands.** On Windows: Start menu, type `cmd`, open *Command Prompt*. On a Mac: open *Terminal*. Type these lines one after the other, with Enter after each:

```
git clone https://github.com/edge-obd/app
cd app
```

| Computer | Build it with |
|---|---|
| Windows | `gradlew.bat :app:assembleRelease` |
| Mac, Linux | `sh gradlew :app:assembleRelease` |

The first time takes a while. At the end it says `BUILD SUCCESSFUL`. Leave the window open for step 3.

If it says that the SDK location was not found, open the folder `app` once in Android Studio and build again.

### 2. Get the phone ready

1. In the phone's settings find *Build number* and tap it seven times. On a Samsung it is under About phone, Software information.
2. Open the new *Developer options* and switch on *USB debugging*.
3. Connect the phone to the computer and allow it when the phone asks.

### 3. Put the app on the phone

`adb` is the program that does it. It came with Android Studio. In the same window type one line:

Windows:

```
"%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe" install -r app\build\outputs\apk\release\app-release.apk
```

Mac:

```
~/Library/Android/sdk/platform-tools/adb install -r app/build/outputs/apk/release/app-release.apk
```

On Linux it is `~/Android/Sdk/platform-tools/adb`, and the rest is the same.

It says `Success`. If the file `adb` is not found, look in Android Studio's SDK Manager: the folder of the SDK stands at the top, and `platform-tools` is in it.

When it is done, you can switch *USB debugging* off again and [start the app](#start-it).

## iPhone

**Edgetastic cannot be installed on an iPhone or iPad.** Please do not trust a page that offers it.

The part that reads the car could mostly be used again. The screens, recording in the background and the dashcam would have to be written anew. It would also need another adapter, with Bluetooth LE or Wi-Fi, because ordinary iPhone apps cannot use USB serial adapters like the one used here.

Nobody is working on it now. First the Android version has to prove itself on real drives. If you write iPhone apps and want to start one, [write to us at GitHub](https://github.com/edge-obd/app/issues).
