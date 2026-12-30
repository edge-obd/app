# Working on Edgetastic

You can help with a car, with words or with code. Looking for a start? See the issues marked [good first issue](https://github.com/edge-obd/app/labels/good%20first%20issue) and [help wanted](https://github.com/edge-obd/app/labels/help%20wanted).

## Without code

1. **Try it on a car** ([get the app](docs/INSTALL.md)) and [tell us how it reads](https://github.com/edge-obd/app/issues/new?template=how-it-reads.yml). Every report helps, also when it did not work. Start with the steps for the [first time with a car](docs/USER_GUIDE.md#first-time-with-a-car). Never on an electric Smart.
2. **A repair story** with readings from before and after, as an [issue](https://github.com/edge-obd/app/issues).
3. **Words.** Something in the app or the guide is hard to understand? Say so, or send a better sentence.

## With code

### Set up

You need [Git](https://git-scm.com/downloads), [JDK 17](https://adoptium.net/temurin/releases/?version=17) and [Android Studio](https://developer.android.com/studio), which brings the Android SDK. No car and no adapter: the tests and the demo have a simulated one.

```
git clone https://github.com/edge-obd/app
cd app
```

Open the folder in Android Studio once, so that it finds the SDK. Then, on Windows with `gradlew.bat`, elsewhere with `sh gradlew`:

| Command | What it does |
|---|---|
| `gradlew :core:test` | the part that talks to the car, against the simulated car. No phone needed |
| `gradlew :app:testDebugUnitTest` | the app: rules, screens, recording. Takes several minutes |
| `gradlew :app:testDebugUnitTest --tests "*ScreenPictureTest*"` | draws the screens as pictures into `app/build/screens` |
| `gradlew :app:installDebug` | puts the app on a connected phone. An Edgetastic from our page has another key: remove it first, which **deletes its trips** |

In the app: Settings, *Start demo*.

### Where things are

| Place | What is in it |
|---|---|
| `core/` | cars, requests, recording, the simulated car. Plain Kotlin without Android |
| `app/` | screens, gauges, trip report, health, sending |
| `app/.../CarGuide.kt` | limits, gauges and advice for each car |
| `app/.../Gauge.kt`, `DriveScreen.kt` | how the gauges are drawn and placed |
| `cloud/` | the receiver for shared trips, a Cloudflare worker |
| `edgetastic-server/` | the analysis program for your own computer, Python |

How it fits together, and how to add a car: [ARCHITECTURE.md](docs/ARCHITECTURE.md). With an AI assistant: [AGENTS.md](AGENTS.md).

### Send a change

1. Say in the issue that you are working on it, or open one first. For a small fix just send it.
2. Make a fork and a branch. One subject for each pull request.
3. Add a test for what you changed. Run both test commands.
4. Open the pull request against `main` and fill in the form. The tests run there by themselves, too.
5. We look at it and answer there. Changes to `Cars.kt`, `Protocol.kt`, `Wire.kt` and `Engine.kt` take longer, because they reach a car.

`main` is always what the newest release was built from, or newer.

## Rules for code

- **Read only toward the car.** No clearing, writing, routines, resets or programming, in any form.
- A new request goes into the car's fixed list in `Cars.kt`, with its source, and gets its own review.
- After any missed or unreadable answer nothing goes to the car until the adapter has answered `ATI` and was set up again. A busy adapter can drop the first characters, and `0104` can arrive as `04`, which clears codes.
- Never show a number that was not measured. What is made up says SIMULATED.
- New logic goes into `core/`, or into plain Kotlin without Android, so that other systems can use it later.
- Short, plain words on the screens. All of them fit upright and sideways.

## Never post

Identification numbers, plates, names, places, adapter serial numbers, keys, trip files.

Found a security hole? Not in an issue: [SECURITY.md](docs/SECURITY.md#found-a-hole). How we treat each other: [CODE_OF_CONDUCT.md](CODE_OF_CONDUCT.md).

## Whose it is

EDGE-OBD belongs to Revapple Labs. What you add stays yours too: by sending it in you confirm that it is your own work or that you may pass it on, and you allow Revapple Labs and everybody else to use it under the [licence](LICENSE) of this repository.
