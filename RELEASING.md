# Releasing SkiLog

Application id: `com.naryzach.skilog` (debug builds: `com.naryzach.skilog.debug`). Version: `versionName` / `versionCode` at the top of
`app/build.gradle.kts`. **The application id can never change after the first upload to Google Play.**

## 1. Make the signing key (once)

Use a folder outside the repository, and keep a second copy of the key file and both passwords somewhere safe (a password manager).
If you sideload releases yourself, losing this key means you can never update the installed app. With Play App Signing (the
default) the key you make here is only the *upload* key and Google can reset it, but do not count on that.

```
keytool -genkeypair -v -keystore C:\Users\ryang\keys\skilog-upload.jks -alias skilog-upload -keyalg RSA -keysize 4096 -validity 10000
```

`keytool` is in the JDK (`C:\Users\ryang\.jdks\jbr-21.0.11\bin`). Then copy `keystore.properties.example` to `keystore.properties`
(git ignores it) and fill in the path and passwords. Setting `SKILOG_STORE_FILE`, `SKILOG_STORE_PASSWORD`, `SKILOG_KEY_ALIAS` and
`SKILOG_KEY_PASSWORD` as environment variables works too, for a CI machine. Without either, the release build is simply left unsigned.

## 2. Build

```
set JAVA_HOME=C:\Users\ryang\.jdks\jbr-21.0.11
gradlew.bat :app:testDebugUnitTest :app:lintRelease :app:bundleRelease :app:assembleRelease
```

| Output | Use |
| --- | --- |
| `app/build/outputs/bundle/release/app-release.aab` | upload to Google Play (the R8 mapping file is inside it) |
| `app/build/outputs/apk/release/app-release.apk` | sideload (`adb install`, GitHub release, a link) |
| `app/build/outputs/mapping/release/mapping.txt` | keep one per release: it turns a crash trace back into real names |

Before a version goes out, bump `versionCode` (it must be higher than every earlier upload) and `versionName`.
Check a signed APK with `apksigner verify --print-certs app-release.apk` (in `Android\Sdk\build-tools\<version>`).

## 3. Try the signed build on a real phone

The release build is shrunk by R8, so it is not the same code path as a debug build. It was run through import, a recorded day,
fast laps, a backup and a restore on an emulator, but the first signed build should be driven on the phone before it goes to anyone:

- start tracking, lock the phone, check the notification (Fast lap / Pause / Stop) and that a lap arms, times and saves
- import a `.skiz` and a GPX, export a backup and restore it
- a NAS or Drive backup (the self-signed HTTPS pinning, WebDAV and the folder picker are the least-exercised parts)
- ski a real lift: how well lifts, rests and runs are told apart on your own GPS is still the biggest unknown

## 4. Google Play Console (things only you can do)

- **Target API level**: the app targets Android 16 (API 36), which Play has required for new apps and updates since 31 August 2026.
  Check [Google's page](https://support.google.com/googleplay/android-developer/answer/11926878) for the current number before each release.
- **Privacy policy**: Play wants a public URL because the app uses location. `PRIVACY.md` is a draft; fill in the contact line, then
  host it (GitHub Pages, or the raw file link of a public repository).
- **Foreground service declaration** (`foregroundServiceType="location"`): the core feature is recording a ski day with the screen
  off; Play asks for a short video showing it. The app asks for foreground location only (no `ACCESS_BACKGROUND_LOCATION`).
- **Data safety form**: location is read and kept on the device; what leaves it is what you set up yourself (a backup to your own
  folder or NAS), a position rounded to about 100 m sent to the OpenStreetMap Overpass server to name a ski area that isn't in
  the built-in list (can be turned off), and the map-tile requests to Esri and OpenSnowMap when a map is shown in Trails, Topo or
  Satellite style (the default; a tile request names the area being viewed, not the person). There are no accounts, ads, analytics or third-party SDKs.
  Check Google's definitions of "collected" and "shared" when you fill it in.
- **Map tile providers**: the maps download tiles from Esri's public ArcGIS tile servers and OpenSnowMap. Read their terms of use
  before publishing: Esri's for those services, and OpenSnowMap's and OpenStreetMap's tile-usage policies, which ask for modest use
  and credit (the map already shows a credit line). *Save offline* downloads a thousand or so tiles per mountain in one go, which is
  the part most likely to need their permission, or a different tile source of your own.
- **Content rating, target audience (not for children), ads (none), app category** (Sports or Health & Fitness).
- **Store listing**: 512 px icon, 1024 x 500 feature graphic, phone screenshots, short and full description. None of these exist yet.
- **Testing track**: a personal developer account created recently has to run a closed test with a minimum number of testers for
  a minimum number of days before production access (12 testers for 14 days when this was written; check the Console).
- **Release notes** for 1.1.0, if you want a starting point: "Fast laps: time a run to the hundredth of a second with a faster GPS rate,
  G-force and splits, compare laps on the same course, and keep them in your backups."

## 5. After uploading

Tag the commit (`git tag v1.1.0 && git push origin v1.1.0`), keep the `mapping.txt` of that build, and keep `keystore.properties` and the
key out of the repository (both are in `.gitignore`).

## Moving from the old install

Before the application id changed, the app was `com.ryang.skilog`. Android treats the new id as a different app: it installs next to
the old one and starts empty, and nothing carries over by itself. To move your days: in the **old** app open Settings > Import &
export > Full backup and save the zip somewhere you can reach (Drive, the Downloads folder), then in the new app use *Choose files to
import*, pick the zip and choose *Replace everything (restore)*. Backup destinations (folder, NAS address and password) are
not part of the zip; set them up again in the new app. Backups already sitting on a NAS or in Drive restore into the new app as they are.
