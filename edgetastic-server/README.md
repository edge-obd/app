# Edgetastic Server

The analysis program for your computer. It takes the drives the Edgetastic app recorded, shows how the readings move together, and compares every new drive with your car's own past.

It runs on your own computer only. Your drives are not sent anywhere.

![Drive after drive](../media/server-trends.png)

*Demo data.*

## Start it

You need [Python](https://www.python.org/downloads/) 3.11 or newer.

- **Windows:** double-click `start.bat`
- **Mac or Linux:** `sh start.sh`

The first start fetches the Python parts it needs. Then your browser opens the page. Press **Add drives** and pick the CSV files from the phone, or look at the simulated car first.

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

## What it cannot do yet

- It is the basic version. The limits and patterns come from repair knowledge, not from many cars. They are hints where to look, not a diagnosis.
- No failure dates and no learned model.
- Made for the 2017 Ford Edge 2.0L first. Other cars show only the readings they share with it.
- Drives have to be added by hand.
- Tested mostly with simulated drives.

## For people who write code

| Folder | What |
|---|---|
| `edgetastic/` | the server: Python, FastAPI, pandas. `trends.py` compares drives, `replay/` goes through one |
| `frontend/` | the page: React and TypeScript |
| `web/` | the page, already built, so nobody needs Node to use it |
| `tests/` | `python -m pytest tests` with `pytest` and `httpx` installed |

Drives are kept in `data/`, or in the folder named by `EDGETASTIC_DATA`. The server listens on 127.0.0.1 only.

Licences of the parts inside `web/`: [THIRD_PARTY.txt](THIRD_PARTY.txt).
