# How the app stays harmless

The car must never notice more than a few questions.

1. **A fixed list per car.** `CarProfile.allowed` in `core/.../Cars.kt` spells out every request that car can ever be sent. `Protocol.kt` refuses anything else before a byte leaves the phone. No screen, setting or file can add to it.
2. **Reads only.** Standard readings (Mode 01), saved readings (02), trouble codes (03, 07, 0A), test results (06), and on the Ford a fixed set of Mode 22 reads. No clearing (04), no control (08), no reset, no writing, no routines, no programming. The adapter's battery voltage comes from the adapter itself.
3. **Lost characters are planned for.** A busy adapter can drop the first characters of a command. Then `0104`, a harmless read, arrives as `04`, which clears codes. So every permitted request is checked for what can be left of it. Several useful readings are left out for that reason alone.
4. **After any missed or damaged answer the app stops.** Nothing goes to the car until the adapter has answered `ATI` and has been set up again.
5. **Damaged answers are thrown away.** Frame lengths, sequence numbers and check bytes must fit. A value that cannot be trusted stays blank. It is never guessed.
6. **Codes count only when read twice the same.**

## How this is tested

`WireCar.kt` is a simulated car and adapter that loses characters, doubles them, restarts in the middle of a command, answers late or not at all, and drops power. Hundreds of random drives check every byte that would have reached the car.

What a restart can still leave: the end of a permitted request, such as `81` from `0681`. None of the leftovers seen in tests is a clear, control, reset, security, write, routine or programming service. That rule is checked in every one of these drives.

All of this is SIMULATED. How a real adapter misbehaves is only known from the one that was used.

## First time on a car that was not tried

Parked, key on, engine off. If a light comes on that was not on before, unplug the adapter. Never use this on an electric Smart.

Do not run two programs on the adapter at the same time.
