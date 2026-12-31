# Edgetastic Server

A development platform for working with your own data. It takes the drives the Edgetastic app recorded, shows how the readings move together, compares every new drive with your car's own past, and is open for you to change: rules, readings and pages.

It runs on your own computer only. Your drives are not sent anywhere.

![Drive after drive](../media/server-trends.png)

*Demo data.*

## Start it

You need [Python](https://www.python.org/downloads/) 3.11 or newer.

- **Windows:** double-click `start.bat`
- **Mac or Linux:** `sh start.sh`

The first start fetches the Python parts it needs. Then your browser opens the page. Press **Add a drive** and pick the trip files from the phone, or look at the simulated car first.

## What it can do now

**Drive after drive**
- Takes nine readings only while the car does the same thing, such as warm and cruising.
- Learns from the first drives what is usual for this car. It takes 8 drives.
- Says when a reading has left its usual range on three drives in a row, where in the car that points to, and what to look at first.

**One drive**
- All readings on one timeline, with a cursor through every graph and the values at that moment.
- Marks events: cold start, fan on, shutters open, a target that was missed.
- Shows derived readings, such as head metal above coolant.
- Shows on a drawing of the car where each sensor sits.

![One drive](../media/server-drive.png)

*Demo data.*

**Engine**
- A 3D engine that runs on the readings of one drive, with each reading at the part it belongs to. The turbo sits where it sits in the car: behind the engine.
- Keeps apart what is read from the car and what is worked out from it: pressure and heat in a cylinder, how hot the metal gets, power at the pistons.
- Marks each misfire on the timeline with its cylinder, and adds up all drives: which cylinder misfires, and what the car was doing.

![Engine](../media/server-engine.png)

*Demo data.*

## Limits

- Pressure and heat inside the engine are calculated, for a healthy cylinder. The car has no sensor there.
- The 3D drawing fetches its drawing library (three.js) from the internet. No reading is sent. Without internet the values still show.
- Its warnings come from repair knowledge. They are hints where to look, not a diagnosis.
- No failure dates and no learned model.
- Rules and drawing are made for the Ford® Edge 2.0L. Other cars show the readings they share with it.
- Drives have to be added by hand.

## Build on it

Good places to start: `limits.py` holds what is usual, `trends.py` compares drives, and `replay/` finds events in one drive. Change a rule, add your drives and look at what it says. Then [send us what works](../CONTRIBUTING.md).

| Folder | What |
|---|---|
| `edgetastic/` | the server: Python, FastAPI, pandas. `trends.py` compares drives, `replay/` goes through one |
| `frontend/` | the page: React and TypeScript |
| `web/` | the page, already built, so nobody needs Node to use it |
| `tests/` | `python -m pytest tests` with `pytest` and `httpx` installed |

Drives are kept in `data/`, or in the folder named by `EDGETASTIC_DATA`. The server listens on 127.0.0.1 only.

Licences of the parts inside `web/`: [THIRD_PARTY.txt](THIRD_PARTY.txt).
