# How the app avoids harming your car

It only reads. But any device in the car's plug can drain the battery or bring up a warning lamp. If something looks wrong, park, then unplug it.

## While you drive

**Watch the road. Set the phone up while parked. Never touch it or study it while driving. If a gauge turns red, stop where it is safe, then look.** The car's own warning lamps always come first.

A gauge display is made for a short look, like any gauge in the car, and it is an extra to those gauges. While the car moves only the Drive page is there: no graphs, no lists, nothing to browse. If it pulls your eyes off the road, switch the screen off: the recording goes on.

## Toward the car

The car must never notice more than a few questions.

1. **A fixed list per car.** It spells out every request that car can ever be sent. Anything else is refused before it leaves the phone. No screen, setting or file can add to it.
2. **Reads only.** Standard readings, trouble codes and what was saved with them, the car's own test results, and the identification number. On the Ford® Edge 2.0L of 2015 to 2018 also a fixed set of Ford® readings. No clearing, no control, no reset, no writing, no programming.
3. **Lost characters are planned for.** A busy adapter can drop the first characters of a command. Then a harmless question can arrive as another one, in the worst case as "clear the codes". So every permitted request is checked for what can be left of it. Several useful readings are left out for that reason alone.
4. **After any missed or damaged answer the app stops.** Nothing goes to the car until the adapter has said again who it is and has been set up again.
5. **Damaged answers are thrown away.** Length, order and check numbers must fit. A value that cannot be trusted is not shown and never guessed. On the Drive page the last good value stays until a newer one comes, and turns gray when that takes long.
6. **Codes count only when read twice the same.**
7. **The identification number is for the car type only.** The answer has to come twice the same and its check digit has to be right. The phone uses the part that says make, model, engine and year, then drops the number. It is never saved, shown, put in a trip or a log, or sent.
8. **It does not hurry.** With *Ask the car less* on, which it is from the start, there are at most 7.5 requests a second. It uses them for what is changing and asks rarely for what stands still. After slow answers it waits longer.
9. **The dimmer is only listened to.** On the Ford® Edge 2.0L of 2015 to 2018 the car tells its own dash how bright to be. With *Dim at night* (Settings, *Advanced*) on *Auto* and the gauges in view, the adapter listens to that one message every 30 seconds or so. The car is asked nothing. The gauges wait one to two seconds each time, over Bluetooth up to about four (SIMULATED). It never happens in a hard pull or with the engine off, and after it the adapter is set up again before the next question.

## How this is tested

A simulated car and adapter loses characters, doubles them, restarts in the middle of a command, answers late or not at all, and drops power. Hundreds of random drives check every byte that would have reached the car.

A restart can still leave the end of a permitted request. None of the leftovers seen in tests clears, controls, resets, unlocks, writes or programs anything. One of them, from the setup for the dimmer, asks to write without saying what or where, and a car refuses that. That is checked in every one of these drives.

All of this is SIMULATED. How real adapters misbehave is only known from the two that were used, one over USB and one over Bluetooth. The requests by number and the files in the code: [architecture](ARCHITECTURE.md#what-may-be-sent).

## First time with a car

Go [step by step](USER_GUIDE.md#first-time-with-a-car). Never use this on an electric Smart.

Do not run two programs on the adapter at the same time.
