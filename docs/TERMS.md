# EDGE-OBD cloud: what you say yes to

Version 2, 27 December 2026. The cloud is run by **Revapple Labs**, the owner of EDGE-OBD ("we"). The [terms of use](TERMS_OF_USE.md) and [privacy](PRIVACY.md) apply as well.

**Nothing is sent until you tap *Agree and share* on the first screen. The switch for sharing is already on there: turn it off first if you do not want to share.** Everything except the EDGE-OBD analysis works without the cloud.

**Thank you to everyone who shares.** Your drives may help to learn what comes before a part fails. We are not there yet.

## What it is for

Your drives are used to build better ways to see a failure coming, for your car and for others like it. They are not sold and not used for ads.

## A model looks at them and answers

- **It looks:** a model, which is a computer program that learns from drives, goes through the drives you share. So far it answers for the 2017 Ford® Edge only.
- **It answers:** what was usual on the drive and what stood out. The answer is stored under the random name of your folder, and your phone fetches it. Nothing of this runs on your phone.
- **It learns:** your drives are used to teach this model and later ones, also for other cars like yours.
- **It can be wrong.** It can miss a fault or see one that is not there. It is a hint where to look, never a diagnosis and never a failure date.

## What is sent

One packed file for each drive. **Drives that are already on the phone go too**, not only new ones. In each file:

- what the car reported over time: engine speed, road speed, temperatures, pressures, fuel trims, voltages and so on
- trouble codes and the car's own test results
- which kind of car it is, for example "Ford® Edge 2.0 EcoBoost"
- the day of the drive, without the time

## What is taken out before it leaves the phone

- the exact time. Only the day stays
- the odometer. Distances since the last clearing of codes are rounded to 1,000 km
- the name of the adapter and details of the phone and the app's recordings folder
- the trip's name. It gets a random one

The car's identification number is not in a drive. The app reads it only to find out which car this is, uses a part of it on the phone and drops it at once. It is never saved, shown or sent: [privacy](PRIVACY.md). The app never asks for your location and does not know your name.

## What "anonymized" means here, honestly

There is no name, no number plate, no identification number and no place in the data. Your folder has a random name that nobody can look up. But:

- all drives in your folder belong together, so they can be seen to come from one car
- a speed trace together with air pressure could in theory be matched to a road by someone who tries hard

The law in some countries calls this "pseudonymous", not "anonymous", and treats it as personal data. We say so instead of promising more than is true.

## Videos

**Dashcam videos are never sent to EDGE-OBD.** There is no place on our side that takes them. If you share a video, you send it yourself to the app you choose, and that app's rules apply.

## Where it is kept

- It passes through a small program at Cloudflare and is stored in a private folder (a "repository") at GitHub. The model that answers runs on GitHub's computers too. Both companies carry the data for us under their own rules. Like any website, they see your internet address while you are connected. We do not store it.
- Every phone has its own folder. The key to it is made on your phone and kept there encrypted. We store only a fingerprint of it, so we cannot give you a lost key again.
- People who run EDGE-OBD can read the drives. Other users cannot.

## Your say

- **Stop** at any time in Settings. Nothing more is sent.
- **Delete** a drive, or all of them, from the cloud in the app. It is gone from your folder at once. An old copy stays in the storage history until we clear it, and what a model has learned from it stays. An answer that was already written can stay until the next one replaces it.
- **Take it with you**: the drives in your folder can be opened on another phone with your key.
- Without your key we cannot tell which folder is yours. Delete before you remove the app, or write the key down.

## If we stop taking trips

We can stop taking trips at any time, for a while or for good. Then nothing new goes into the cloud, and trips that are not sent stay on your phone. The app goes on working. While the cloud is closed to new trips, you can still read and delete what you sent.

If it opens again and sharing is still on, the app sends the waiting trips by itself. If you do not want that, turn sharing off in Settings. You can do that at any time, also while the cloud is closed.

## E-mail for news

If you type your e-mail address on the page "EDGE-OBD AI", it is used only to tell you about that feature and other news of the project. It is kept apart from your drives and never linked to your folder. The same page takes you off the list.

## If these terms change

A new version asks you again. Until you say yes to it, nothing is sent.

## No promises

EDGE-OBD is free and comes as it is, without warranty. It may miss a failure or warn without reason. The cloud may be slow, full or switched off. Keep driving with your own eyes and ears, and let a mechanic look at anything that worries you.

Questions: write to us at https://github.com/edge-obd/app/issues. That page is public. Never put your key, plate or identification number there.
