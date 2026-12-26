# SkiLog

An Android app that tracks a ski day on your phone's GPS: runs, lifts, speed, vertical, distance, and which mountain you
are at. Everything stays on the phone unless you back it up.

<p>
  <img src="docs/play-store/screenshots/05-record-ski.png" alt="Recording a ski day" width="200">
  <img src="docs/play-store/screenshots/01-days.png" alt="Days" width="200">
  <img src="docs/play-store/screenshots/02-day-detail.png" alt="Day detail" width="200">
  <img src="docs/play-store/screenshots/03-stats.png" alt="Stats" width="200">
  <img src="docs/play-store/screenshots/04-mountains.png" alt="Mountains" width="200">
</p>

## What it does

- **Tracks a day** from one tap, with the screen off and the phone in your pocket (foreground service, GPS every second,
  barometer fused with GPS for altitude, partial wake lock).
- **Persistent notification** showing runs, distance, vertical, top speed, current speed, altitude and a running clock, with
  Pause and Stop buttons. Stop needs a second tap so a pocket can't end your day. On Android 16 the notification also asks to
  be shown as a live chip in the status bar.
- **Runs vs lifts vs rests** worked out from the track itself (see below), plus slow climbs (skinning, hiking) as a separate type.
  Wrong? Mark any run or lift as something else from its menu.
- **Maps**: your tracks drawn on a trail map (Esri topo or imagery with OpenSnowMap pistes, or a clean background with no network),
  on a day, on a mountain, and full screen with your live position. Tiles are cached on the phone and *Save offline* keeps a
  whole mountain, so the map works without signal. Tiles load in the background and a coarser tile stands in until the sharp one arrives.
- **Knows the mountain**: a built-in list of ~1,550 ski areas (Wikidata, public domain), an optional online lookup in
  OpenStreetMap for places that aren't listed, and "add a mountain here" for the rest.
- **Analytics** for a day (map colored by speed, altitude / speed profile with runs and lifts shaded, every run and lift), a
  season, a mountain (heat map of everywhere you skied) and all time. Records, fastest runs, season comparison, goals.
- **Any run or lift up close**: tap it in a day's list or on the day's map (or in *Today's runs* while recording) for its own map,
  speed or altitude profile, and numbers: vertical, distance, time, top and average speed, pitch, start and end altitude.
  Drag a finger along the profile (the day's, or a run's) and a dot on the map shows where you were at that moment.
- **Photos on the map**: the camera button (on the live screen and the full-screen map) opens your phone's camera app; the picture is
  saved in the phone's own library (album *SkiLog* in Photos or any gallery) and pinned on the map where you were when you pressed the
  shutter. SkiLog stores only a link, a time and a position (a few hundred bytes a picture), never the picture, so the app and its backups
  stay small and the pictures are as much yours as any other. Pins show on the day's map, in the day's photo strip and on the run or
  lift they were taken on; tap one to see it, add a caption, open it in Photos, or take the pin off. Deleting a day leaves its pictures.
- **Fast laps**: tap *Fast lap* (on the Ski screen or in the notification), then ski. Timing counts from when you set off and ends when
  you stop (or start and end it by hand; both are options, and *Auto* beside the button switches automatic starting off). With no
  sign of a lift, the clock starts as soon as you pass about 9 km/h (6 mph), and the lap is thrown away if you then climb instead of
  going down (a chair pulling away). After a lift ride, or armed at the bottom of a run, it waits until you have dropped a few
  meters, still counting from your push-off. The armed card and the notification say which of these it is waiting for. While a lap is armed or running SkiLog asks the GPS for its fastest rate
  (every 100 ms; the screen shows the rate your phone really delivers), reads the motion sensor for G-force, and records
  heading and satellite count with every fix. The phone buzzes when it is ready, when timing starts and when it ends, so it
  can stay in a pocket. Each lap gets its time to the hundredth, splits at 25 / 50 / 75 % of the vertical, top and average speed,
  distance, vertical, slope, steepest pitch, peak G, GPS rate and fewest satellites. Laps that start and finish in the same
  places are the same **course**: you get a rank, your best, and a comparison of any two laps (speed, time gap, G-force and
  altitude along the course, plus the line on a map). Laps are in the backup, in a CSV, and as GPX with speed, heading, G and sats.
- **Import / export**: bring in days from **Ski Tracks** (`.skiz` files) and from any app that exports **GPX** (Strava, Garmin,
  Slopes, Google Earth ...), one file at a time, several at once, a zip of them, or a whole folder (it looks inside sub-folders).
  Runs, lifts and the mountain are worked out for every imported day by SkiLog itself, so imported and recorded days are counted
  the same way, and days you already have are skipped. Out: GPX (one day or all days), CSV of days and of runs, and full backup zips.
- **Backup** to any folder the system picker can open (Google Drive, OneDrive, Dropbox, Nextcloud, the phone) or to a
  WebDAV NAS (Synology, QNAP, TrueNAS, Unraid, OpenMediaVault, Nextcloud ...). Manual, after every ski day, daily or weekly;
  keeps the newest N; skips the upload when nothing changed; restore (merge or replace) from any destination. A backup you start
  by hand goes on when you leave the app or the screen goes off (it is a job of its own, because Android closes an app's connections
  a few seconds after that). On a NAS a backup is called `.<name>.tmp` until all of it has arrived, so one that broke off never
  shows up as a backup; the next good backup clears it away.
- **Safety nets**: a day is saved to the database as it is recorded, so a killed app or flat battery offers to resume or save
  what it has; optional auto-stop when you've been idle for hours or are clearly driving home (the drive is trimmed off).

## How runs and lifts are told apart

`core/Segmenter.kt` is a pure function of the GPS track, so the live notification, a saved day, an imported GPX file and
"re-analyze" all give the same answer:

1. clean the track (drop poor-accuracy fixes and teleports; ignore a GPS speed that contradicts the positions);
2. smooth altitude and speed, find "standing still" with a median so a stray spike can't look like skiing;
3. cut the altitude curve into rising and falling legs wherever it reverses by more than a threshold (a lift is a rising leg,
   a run a falling one), trim standing-still stretches off the ends, split a falling leg where somebody stopped for a long time
   (lunch), and judge each leg on vertical, duration and speed;
4. a gondola ridden back down is recognized by being steady (much less variable than skiing) and nearly straight; it shows as
   "Lift (ride down)" and adds nothing to your vertical.

Checked against two real Ski Tracks days at Heavenly (their own run lists to compare with): the runs and lifts line up almost
minute for minute, with vertical and distance within about 1%; the one real difference is that three base-area wiggles under
15 m, which Ski Tracks counts as runs, are not counted here (Settings > Run & lift detection > "Short runs too" counts the
bigger ones).

Settings > Run & lift detection picks how small a run can be (about 10, 20 or 40 m of vertical).

## Build and test

```
gradlew.bat :app:testDebugUnitTest :app:lintRelease :app:assembleDebug :app:bundleRelease
```

- Package / application id `com.naryzach.skilog`; the debug build is `com.naryzach.skilog.debug` and installs next to the release one.
  Android 8+ (minSdk 26), built for Android 16 (target and compile SDK 36), AGP 9.4, Kotlin 2.2. Use JDK 21 (set `JAVA_HOME` if it is not the default); on Linux or macOS run `sh ./gradlew` instead of `gradlew.bat`.
- **Photos** (`data/media/`): `PhotoStore` makes the entry in `Pictures/SkiLog` for the camera to write into (MediaStore on Android 10+, so
  no storage permission; on Android 8 and 9 the app's own picture folder, told to the gallery afterwards), reads the picture's time, and makes
  thumbnails on demand (in memory only). `PhotoGeo` is the pure part: when the shutter was pressed and where the recorded track was
  then. `PhotoPinner` saves the pin. A pin is a row in the `photos` table (database version 3).
- **Merging recordings**: two or more recordings of the same ski day can be combined (from the Days list or inside a day). Where
  they overlap in time only one of them supplies the GPS points, hand corrections are kept, and the merge can be undone from the
  message that follows it.
- The release build is shrunk with R8 and signed only when a key is configured (`keystore.properties`, see `RELEASING.md`, which also
  lists the Google Play steps). `PRIVACY.md` is the privacy policy. `SkiLog-debug.apk` in the project folder is a copy of the last debug build.
- 201 unit tests: the segmenter (including 180 random simulated days and an accuracy check against a noise-free copy of the same
  day), the track codec, GPX, mountain matching against the real bundled list, analytics, units, altitude fusion, the
  notification wording (including the fast-lap states), auto-stop, the OpenStreetMap lookup, pinned self-signed HTTPS (against a
  local test server), NAS uploads that break off or are refused, and the fast-lap pieces (timing
  state machine, lap measuring and course matching, the extended track format).
- `tools/` has the scripts used for testing: `sim_day.py` makes simulated ski days as GPX, `decode_track.py` reads a track out of the app's database, `build_resorts.py` rebuilds `assets/resorts.tsv` from a Wikidata dump.

## Layout

Source folders under `app/src/main/java/com/naryzach/skilog/`:

```
core/       pure Kotlin: Segmenter, Lap (lap measuring, courses), Track + codec, Gpx, Mountains, Analytics, Units, Seasons
data/       Room database (sessions, segments, laps, compressed track blobs, live points), repositories, settings,
            backup (folder + WebDAV), import / export, OpenStreetMap lookup, photo pins (data/media)
tracking/   TrackingEngine (owns the day being recorded), TrackingService (foreground service + notification),
            AltitudeFuser, AutoStopPolicy, LapDetector (when a fast lap starts and ends)
ui/         Compose screens: home / live, days, day detail, stats, fast laps, mountains, settings
```

A day's GPS points are stored as one compact blob (about 5 bytes a fix, so a full day is 50 to 250 KB); backups are the same
blobs in a zip. Fast-lap days store a second track format (`SKT2`) that adds heading, G-force and satellite columns; old `SKT1`
tracks still open.

## Ski Tracks files

`.skiz` is a zip with `Track.xml` (day name, the mountain you typed, UTC offset, rating), `Nodes.csv` (epoch seconds, lat, lon,
altitude, heading, speed, horizontal and vertical accuracy) and `Segment.csv` (that app's own runs and lifts, ignored). The day
keeps its time zone, rating and sport; its name goes in the notes ("Imported from Ski Tracks: Day 3 2025/2026").

## Not verified on a real phone

Everything above was exercised on an emulator with simulated GPS and a simulated barometer. Real GPS, a real barometer and a real
chairlift are the things to watch on the first outing. For fast laps in particular: whether your phone really delivers more than one
GPS fix a second is up to the phone (the app asks for the maximum and shows what it gets), and the vibration patterns and the
motion sensor's G-force were only seen on the emulator. The self-signed certificate pinning is covered by unit tests against a local HTTPS test server, but an
upload to a real NAS over HTTPS, and the folder (Drive etc.) backup, use code carried over from IronLog / Gas Tracker and were not
re-run here.

## iOS App

The native Swift / SwiftUI iOS app lives in [`ios/`](ios/README.md) with unified Forgejo CI and release workflows.
