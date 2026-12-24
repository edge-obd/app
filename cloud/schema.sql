-- Which trips are in which folder. The trips themselves are at GitHub. Run once, see README.md.
CREATE TABLE IF NOT EXISTS trips (
  folder TEXT NOT NULL,           -- checksum of the phone's secret, never the secret
  trip TEXT NOT NULL,             -- car, day and a random number
  sha TEXT NOT NULL,              -- git's checksum of the file
  bytes INTEGER NOT NULL,
  PRIMARY KEY (folder, trip)
) WITHOUT ROWID;
-- Counts of today, for the limits. Folder '' is everybody. Day '' and folder '' holds the size of everything.
CREATE TABLE IF NOT EXISTS days (
  day TEXT NOT NULL,
  folder TEXT NOT NULL,
  writes INTEGER NOT NULL,
  folders INTEGER NOT NULL,
  bytes INTEGER NOT NULL,
  PRIMARY KEY (day, folder)
) WITHOUT ROWID;
-- Who wants to hear about new things. Never linked to a folder.
CREATE TABLE IF NOT EXISTS news (
  email TEXT PRIMARY KEY,
  day TEXT NOT NULL
) WITHOUT ROWID;
