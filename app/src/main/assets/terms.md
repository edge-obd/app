# EDGE-OBD cloud: what you say yes to

Version 1, 24 December 2026. The cloud is run by **Revapple Labs**, the owner of EDGE-OBD ("we"). The [terms of use](TERMS_OF_USE.md) and [privacy](PRIVACY.md) apply as well.

**Nothing leaves your phone before you say yes.** The app asks on its first screen. The switch for sharing stands on there, so that a tap on *Agree and share* is your yes. Turn the switch off first if you do not want it. The app works fully without the cloud.

**Thank you to everyone who shares.** Without your drives nobody learns what a failure looks like before it happens.

## What it is for

Your drives are used to build better ways to see a failure coming, for your car and for others like it. They are not sold and not used for ads.

## What is sent

One packed file for each drive:

- what the car reported over time: engine speed, road speed, temperatures, pressures, fuel trims, voltages and so on
- trouble codes and the car's own test results
- which kind of car it is, for example "Ford Edge 2.0 EcoBoost"
- the day of the drive, without the time

## What is taken out before it leaves the phone

- the exact time. Only the day stays
- the odometer. Distances since the last clearing of codes are rounded to 1,000 km
- the name of the adapter and details of the phone and the app's recordings folder
- the trip's name. It gets a random one

The app never reads the car's identification number, never asks for your location, and does not know your name.

## What "anonymized" means here, honestly

There is no name, no number plate, no identification number and no place in the data. Your folder has a random name that nobody can look up. But:

- all drives in your folder belong together, so they can be seen to come from one car
- a speed trace together with air pressure could in theory be matched to a road by someone who tries hard

The law in some countries calls this "pseudonymous", not "anonymous", and treats it as personal data. We say so instead of promising more than is true.

## Videos

**Dashcam videos are never sent to EDGE-OBD.** There is no place on our side that takes them. If you share a video, you send it yourself to the app you choose, and that app's rules apply.

## Where it is kept

- It passes through a small program at Cloudflare and is stored in a private repository at GitHub. Both companies carry the data for us under their own rules. Like any website, they see your internet address while you are connected. We do not store it.
- Every phone has its own folder. The key to it is made on your phone and kept there encrypted. We store only a fingerprint of it, so we cannot give you a lost key again.
- People who run EDGE-OBD can read the drives. Other users cannot.

## Your say

- **Stop** at any time in Settings. Nothing more is sent.
- **Delete** a drive, or all of them, from the cloud in the app. It is gone from your folder at once. The history of the repository keeps an old copy until EDGE-OBD clears that history.
- **Take it with you**: the drives in your folder can be opened on another phone with your key.
- Without your key we cannot tell which folder is yours. Delete before you remove the app, or write the key down.

## If we stop taking trips

We can stop taking trips at any time, for a while or for good. Then nothing new goes into the cloud. Your trips stay on your phone and the app goes on working. While the cloud is closed to new trips, you can still read and delete what you sent.

If it opens again and sharing is still on, the app sends the waiting trips by itself. If you do not want that, turn sharing off in Settings. You can do that at any time, also while the cloud is closed.

## E-mail for news

If you type your e-mail address on the page "EDGE-OBD AI", it is used only to tell you about that feature and other news of the project. It is kept apart from your drives and never linked to your folder. The same page takes you off the list.

## If these terms change

A new version asks you again. Until you say yes to it, nothing is sent.

## No promises

EDGE-OBD is free and comes as it is, without warranty. It may miss a failure or warn without reason. The cloud may be slow, full or switched off. Keep driving with your own eyes and ears, and let a mechanic look at anything that worries you.

Questions: open an issue at https://github.com/edge-obd/app/issues. Never put your key, plate or identification number there.
