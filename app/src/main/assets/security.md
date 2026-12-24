# Security

Version 1, 24 December 2026. EDGE-OBD is owned and published by **Revapple Labs**.

A tool that plugs into a car has to earn trust. This page says what protects your car and your data, what you decide, and what stays your job. It lists only what is really built in. The code is open: check it.

## How we think about it

1. **Read, never write.** A car can be harmed by a wrong command. So there are none.
2. **Off until you say yes.** Nothing films or leaves the phone by default.
3. **When in doubt, stop.** An answer that is missing or garbled ends the reading until the connection is proven again.
4. **Say what is not known.** Limits that are not proven are called provisional. Made-up drives are marked as simulated.

## What the app may do

| By itself | Only after you allow it | Never |
|---|---|---|
| read the fixed list of values from the car | connect to an adapter (Android asks) | clear trouble codes |
| record trips on the phone | film with the camera | change, reset, unlock or program anything in the car |
| analyze trips on the phone | send trips to any place | read the identification number |
| remove the oldest videos when their room is full | share a file | ask for your location |
| | delete a trip | send videos to us |

You can take each permission back in the app or in Android's settings.

## What is built in for the car

- **A closed list.** Every request the app can send to a car is written down in advance, for each car. Anything that is not on the list is refused before it reaches the adapter.
- **No dangerous services.** Requests that clear, control, unlock, write or program are not on any list, and tests check that.
- **Protection against broken messages.** A busy adapter can swallow the first characters of a request, so that a harmless one turns into another. The app picks and orders its requests with that in mind. After any missed or unreadable answer it sends nothing to the car until the adapter has answered and was set up again.
- **Tested with a simulated car** that drops, delays and damages answers on purpose. A simulation does not prove that every real car behaves.

## What is built in for your data

- No account, no ads, no trackers, no location.
- Sending goes over encrypted connections only. The app never follows a pointer to another address with your key.
- Keys are stored encrypted, with a key held in Android's own key store. They are left out of backups.
- Trips go to a GitHub repository only if GitHub says that it is private.
- For the EDGE-OBD cloud, a trip is cleaned **on the phone**, from a list of what may go, not of what may not. See the [cloud terms](TERMS.md).
- Each trip is checked by its checksum after sending and after fetching.
- New terms ask you again. Without a yes nothing is sent.

One exception you should know: collecting trips with your own laptop over your own Wi-Fi is protected by a code but **not encrypted**. Use it only at home.

## What the cloud does

- The key that opens our storage is only on the server, never in the app.
- Each phone has a folder of its own. We store only a fingerprint of its key.
- There are limits on size and number, so that one phone cannot block the others.
- We do not store your internet address. Cloudflare and GitHub, which carry the data, have rules of their own.

## What stays your job

- Drive. Set the app up before you start.
- Get the app only from the [EDGE-OBD page at GitHub](https://github.com/edge-obd/app). Copies from other places may have been changed.
- Use an adapter you trust. The app cannot check what is inside a cheap one. Some have a pairing code that everybody knows.
- Unplug the adapter when you do not need it. It can drain the battery, and anybody near may be able to connect to a Bluetooth one.
- Read before you say yes, and look at a trip or video before you share it. A video can show people, plates and places.
- Make an access key that opens only one repository, and never post it.
- Keep Android up to date and lock the phone.
- Treat every hint as a reason to look, not as a verdict.

## Changing the code

- A new request to a car needs its source and a review of its own.
- Run the tests. They include the checks for forbidden requests.
- What others add as a fork is not checked by us. If you install one, you trust its maker.

## Found a hole?

Please do not post it publicly. Go to the [Security page of the repository](https://github.com/edge-obd/app/security) and choose "Report a vulnerability". If that button is missing, open an issue that says only that you found something, without details, and we will find a way to talk.

Say what you did, what happened, and which car, adapter, phone and version. Give us time to fix it before you tell others. If it could endanger someone on the road, write that first.

## No promise of perfection

These measures lower the risk. They do not remove it, and no system is free of faults. The [terms of use](TERMS_OF_USE.md) say what that means for liability. What happens with your data is in [privacy](PRIVACY.md).
