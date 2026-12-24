# Helping

The most useful things now:
1. **Try it on a car** and say what happened: car, adapter, phone, what was read, what was not.
2. **A repair story** with readings from before and after. Open an issue for it.
3. Code, best after an issue that says what you want to do.

## Rules for code

- Read only toward the car. No clearing, writing, routines, resets or programming, in any form.
- A new request goes into the car's fixed list in `Cars.kt`, with its source, and gets its own review.
- After any missed or unreadable answer nothing goes to the car until the adapter has answered `ATI` and was set up again. A busy adapter can drop the first characters, and `0104` can arrive as `04`, which clears codes.
- Never show a number that was not measured. What is made up says SIMULATED.
- `./gradlew test` passes. The simulated drives with faults are part of it.

## Never post

Identification numbers, plates, names, places, adapter serial numbers, trip files.
