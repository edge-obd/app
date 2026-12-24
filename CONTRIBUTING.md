# Helping

The most useful things now:

1. **Try it on a car** and say what happened: car, adapter, phone, app version, what was read, what was not. First time: parked, key on, engine off. Never on an electric Smart.
2. **A repair story** with readings from before and after. An issue is enough.
3. **Code**, best after an issue that says what you want to do. How it is put together, and how to add a car: [ARCHITECTURE.md](docs/ARCHITECTURE.md).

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
