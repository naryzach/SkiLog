# SkiLog

An Android app that tracks a ski day on your phone's GPS: runs, lifts, speed, vertical, distance, and which mountain you
are at. Everything stays on the phone unless you back it up.

## What it does

- **Tracks a day** from one tap, with the screen off and the phone in your pocket (foreground service, GPS every second,
  barometer fused with GPS for altitude, partial wake lock).
- **Persistent notification** showing runs, distance, vertical, top speed, current speed, altitude and a running clock, with
  Pause and Stop buttons. Stop needs a second tap so a pocket can't end your day. On Android 16 the notification also asks to
  be shown as a live chip in the status bar.
- **Runs vs lifts vs rests** worked out from the track itself (see below), plus slow climbs (skinning, hiking) as a separate type.
  Wrong? Mark any run or lift as something else from its menu.
- **Knows the mountain**: a built-in list of ~1,550 ski areas (Wikidata, public domain), an optional online lookup in
  OpenStreetMap for places that aren't listed, and "add a mountain here" for the rest.
- **Analytics** for a day (map coloured by speed, altitude / speed profile with runs and lifts shaded, every run and lift), a
  season, a mountain (heat map of everywhere you skied) and all time. Records, fastest runs, season comparison, goals.
- **Import / export**: bring in days from **Ski Tracks** (`.skiz` files) and from any app that exports **GPX** (Strava, Garmin,
  Slopes, Google Earth ...), one file at a time, several at once, a zip of them, or a whole folder (it looks inside sub-folders).
  Runs, lifts and the mountain are worked out for every imported day by SkiLog itself, so imported and recorded days are counted
  the same way, and days you already have are skipped. Out: GPX (one day or all days), CSV of days and of runs, and full backup zips.
- **Backup** to any folder the system picker can open (Google Drive, OneDrive, Dropbox, Nextcloud, the phone) or to a
  WebDAV NAS (Synology, QNAP, TrueNAS, Unraid, OpenMediaVault, Nextcloud ...). Manual, after every ski day, daily or weekly;
  keeps the newest N; skips the upload when nothing changed; restore (merge or replace) from any destination.
- **Safety nets**: a day is saved to the database as it is recorded, so a killed app or flat battery offers to resume or save
  what it has; optional auto-stop when you've been idle for hours or are clearly driving home (the drive is trimmed off).

## How runs and lifts are told apart

`core/Segmenter.kt` is a pure function of the GPS track, so the live notification, a saved day, an imported GPX file and
"re-analyse" all give the same answer:

1. clean the track (drop poor-accuracy fixes and teleports; ignore a GPS speed that contradicts the positions);
2. smooth altitude and speed, find "standing still" with a median so a stray spike can't look like skiing;
3. cut the altitude curve into rising and falling legs wherever it reverses by more than a threshold (a lift is a rising leg,
   a run a falling one), trim standing-still stretches off the ends, split a falling leg where somebody stopped for a long time
   (lunch), and judge each leg on vertical, duration and speed;
4. a gondola ridden back down is recognised by being steady (much less variable than skiing) and nearly straight; it shows as
   "Lift (ride down)" and adds nothing to your vertical.

Checked against two real Ski Tracks days at Heavenly (their own run lists to compare with): the runs and lifts line up almost
minute for minute, with vertical and distance within about 1%; the one real difference is that three base-area wiggles under
15 m, which Ski Tracks counts as runs, are not counted here (Settings > Run & lift detection > "Short runs too" counts the
bigger ones).

Settings > Run & lift detection picks how small a run can be (about 10, 20 or 40 m of vertical).

## Build and test

```
set JAVA_HOME=C:\Users\ryang\.jdks\jbr-21.0.11
gradlew.bat :app:testDebugUnitTest :app:assembleRelease :app:assembleDebug
```

- `SkiLog.apk` (release, signed with the Android debug key) and `SkiLog-debug.apk` are copies of the last build. The debug build installs
  next to the release one as `com.ryang.skilog.debug`.
- 107 unit tests: the segmenter (including 180 random simulated days and an accuracy check against a noise-free copy of the same
  day), the track codec, GPX, mountain matching against the real bundled list, analytics, units, altitude fusion, the
  notification wording, auto-stop and the OpenStreetMap lookup.
- `tools/` has the scripts used for testing: `sim_day.py` makes simulated ski days as GPX, `webdav_server.py` is a tiny NAS
  stand-in, `decode_track.py` reads a track out of the app's database, `build_resorts.py` rebuilds `assets/resorts.tsv` from a Wikidata dump.

## Layout

```
core/       pure Kotlin: Segmenter, Track + codec, Gpx, Mountains, Analytics, Units, Seasons
data/       Room database (sessions, segments, compressed track blobs, live points), repositories, settings,
            backup (folder + WebDAV), import / export, OpenStreetMap lookup
tracking/   TrackingEngine (owns the day being recorded), TrackingService (foreground service + notification),
            AltitudeFuser, AutoStopPolicy
ui/         Compose screens: home / live, days, day detail, stats, mountains, settings
```

A day's GPS points are stored as one compact blob (about 5 bytes a fix, so a full day is 50 to 250 KB); backups are the same
blobs in a zip.

## Ski Tracks files

`.skiz` is a zip with `Track.xml` (day name, the mountain you typed, UTC offset, rating), `Nodes.csv` (epoch seconds, lat, lon,
altitude, heading, speed, horizontal and vertical accuracy) and `Segment.csv` (that app's own runs and lifts, ignored). The day
keeps its time zone, rating and sport; its name goes in the notes ("Imported from Ski Tracks: Day 3 2025/2026").

## Not verified on a real phone

Everything above was exercised on an emulator with simulated GPS and a simulated barometer. Real GPS, a real barometer and a real
chairlift are the things to watch on the first outing. HTTPS WebDAV with a self-signed certificate and the folder (Drive etc.)
backup use code carried over from IronLog / Gas Tracker and were not re-run here.
