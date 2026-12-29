# Privacy

Version 4, 29 December 2026. Edgetastic and EDGE-OBD are published by **Revapple Labs**, which is also responsible for the data in the EDGE-OBD cloud.

**In short: no drive is sent until you tap *Agree and share* on the first screen. The switch for sharing is already on there: turn it off first if you do not want to share.** No account, no ads, no trackers, no selling of data.

## What is kept on your phone

- your trips: what the car reported, trouble codes, date and time. If you share, the readings of drives older than the newest 10 are cleared here once your folder in the cloud holds them, and are fetched from there when you open one. Settings, *Archive older drives*, turns that off
- the battery voltage of the parked car, asked of the adapter about once an hour while the phone is near it. It stays on this phone
- dashcam videos, if you turn the dashcam on. They have no sound. The oldest go when the room you allow for them is full
- your settings. Keys are kept encrypted

The app does not ask for your location, your contacts or your name. Android's cloud backup is off for all of it. Delete trips in the app, or everything by removing the app.

## The car's identification number (VIN)

When a recording starts, the app can ask the car for its identification number. It needs it for one thing only: to find out which car this is, so that it asks the right questions and shows the right gauges.

- It happens on your phone. The app checks that the number arrived whole, uses the part that says make, model, engine and year, and drops the number at once.
- What is kept is the kind of car, for example "2017 Ford Edge 2.0L".
- The number itself is **never saved, never shown, never written into a trip or a log, and never sent** to us or to anybody else.
- If you pick your car by hand in Settings, the app does not ask for it.

## What the app asks Android for, and why

| Permission | Why |
|---|---|
| USB, Bluetooth | to talk to the adapter |
| Camera | only for the dashcam, only if you turn it on |
| Notifications | to show that a recording runs |
| Start with the phone, run in the background | to record by itself when you drive |
| Internet and network | only for sending that you turned on, for the laptop on your own Wi-Fi, for signing up for news, and to look for a new version |
| Install apps | only to hand a new version of Edgetastic to Android, after you tapped *Update*. Android asks you too |

## What can leave your phone

The first four only if you say so. The last one is on until you switch it off.

| What | Where to | Your choice |
|---|---|---|
| Cleaned trips | your own folder in the EDGE-OBD cloud | only after *Agree and share*. **Trips that are already on the phone go too.** Off at any time in Settings. [What is taken out, what stays](TERMS.md) |
| Whole trips | a private folder of your own at GitHub, your own server or your own laptop | off until you set it up. We never see them |
| What you share | the app you pick, for example YouTube. That app's rules apply | each time by hand |
| Your e-mail address | the EDGE-OBD news list | only if you type it on the page "EDGE-OBD AI" |
| The question "what is the newest version?" | our page at GitHub, about once a day while the app is open. GitHub sees your internet address, as with any web page. **Nothing about you, your car or your drives is in it** | on. Settings, *Tell me about new versions* |

**Videos are never sent to us.**

## The cloud

What is stored, for what, what "anonymized" means here and how to delete it: [cloud terms](TERMS.md). We use the trips to look for better ways to see failures coming.

**A model looks at the drives you share.** It is a computer program that learns from drives. For the 2017 Ford Edge it goes through each new one and writes an answer: what was usual and what stood out. The answer lies next to your trips in the cloud, under the same random name, and your phone fetches it. Shared drives of every car can be used to teach such models. They can be wrong, and nothing is decided about you.

The ground for all of this is your consent, and you can take it back at any time in the app. The companies that carry the data for us are Cloudflare (receives it) and GitHub (stores it, and its computers run the model). Their computers can be in the United States and in other countries. Trips stay until you delete them or we end the cloud altogether.

**When you delete a trip from the cloud:** it is gone from your folder at once. An old copy stays in the storage history until we clear it, and what a model has learned from it stays. If we stop taking trips: [cloud terms](TERMS.md#if-we-stop-taking-trips).

## News by e-mail

We store the address and the day. We use it only for news about EDGE-OBD and give it to nobody else, apart from the companies that carry the mail for us. The same page takes it off the list.

## Your rights

Depending on where you live you can ask what is stored about you, get it, correct it, have it deleted, or complain to an authority. For trips the app does this directly: read and delete them there. What deleting does and does not remove stands [above](#the-cloud). We cannot tell which folder is yours without your key.

## Children

EDGE-OBD is made for people who drive. It is not for children under 16, and we do not knowingly collect anything from them.

## Changes and contact

If something important changes, this page gets a new version, and for the cloud the app asks you again. Questions: https://github.com/edge-obd/app/issues. Issues are public, so write nothing private there.
