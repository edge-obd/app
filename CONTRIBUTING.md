# Helping

The most useful things now:

1. **Try it on a car** ([get the app](docs/INSTALL.md)) and [tell us how it reads](https://github.com/edge-obd/app/issues/new?template=how-it-reads.yml): car, adapter, phone, app version, what was read, what was not. Any EcoBoost is welcome, and every report helps, also when it did not work. Start with the steps for the [first time with a car](docs/USER_GUIDE.md#first-time-with-a-car). Never on an electric Smart.
2. **A repair story** with readings from before and after. Write it at [Issues](https://github.com/edge-obd/app/issues), our public page for questions and reports.
3. **Code**, best after a note there that says what you want to do. How it is put together, and how to add a car: [ARCHITECTURE.md](docs/ARCHITECTURE.md). With an AI assistant: [AGENTS.md](AGENTS.md).

## Never post

Identification numbers, plates, names, places, adapter serial numbers, keys, trip files.

Found a security hole? Not in an issue: [SECURITY.md](docs/SECURITY.md#found-a-hole).

## Rules for code

- Read only toward the car. No clearing, writing, routines, resets or programming, in any form.
- A new request goes into the car's fixed list in `Cars.kt`, with its source, and gets its own review.
- After any missed or unreadable answer nothing goes to the car until the adapter has answered `ATI` and was set up again. A busy adapter can drop the first characters, and `0104` can arrive as `04`, which clears codes.
- Never show a number that was not measured. What is made up says SIMULATED.
- `./gradlew test` passes. The simulated drives with faults are part of it.

## Whose it is

EDGE-OBD belongs to Revapple Labs. What you add stays yours too: by sending it in you confirm that it is your own work or that you may pass it on, and you allow Revapple Labs and everybody else to use it under the [licence](LICENSE) of this repository.
