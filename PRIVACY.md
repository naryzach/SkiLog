# SkiLog privacy policy

*Effective December 19, 2026. The published copy is at https://naryzach.github.io/privacy/skilog.html.*

SkiLog is a ski tracker that keeps your data on your phone. It has no accounts, no advertising, no analytics and no third-party SDKs.

## What the app reads

- **Precise location (GPS)** while you are recording a ski day, including with the screen off. It is used to find your runs, lifts, speeds,
  distance and the mountain you are at.
- **Barometer** (altitude), and during a *fast lap* the **motion sensor** (G-force) and the **GPS satellite count**.
- What you type: day titles, notes, ratings, conditions, mountain names, photo captions.
- **Pictures you take with the camera button.** SkiLog opens your phone's own camera app, and the camera app saves the picture in
  your Photos library (an album called *SkiLog*), where the Photos app and any other gallery find it. SkiLog keeps only a link to
  the picture, when and where it was taken (worked out from the track you recorded) and a caption if you type one. It does not use
  the camera itself, so it does not ask for the camera permission, and it cannot see the other pictures in your library.

SkiLog asks for location only while the app is in use; it does not ask for background location. Recording keeps going with the
screen off as a foreground service with a visible notification. While the app is open and you are not recording, it may read the
phone's last known position to show which ski area you are near and to center the map.

## Where it goes

- **Your days stay on the phone.** Days, tracks and laps are stored in the app's private storage and are never uploaded by the app
  itself. The only things that go over the network are the ones below.
- **Map pictures.** The map under your tracks (Trails, Topo or Satellite style) is downloaded as small square tiles from Esri
  (server.arcgisonline.com) and, for the ski-piste overlay, from OpenSnowMap (tiles.opensnowmap.org). A tile request names which
  tile is wanted (zoom level, column and row), so those servers can tell roughly which part of the world you are looking at, plus
  your IP address. Nothing else is sent, and your own tracks are never sent. Tiles are kept on the phone so they load again
  without the network, and *Save offline* on a mountain keeps all of its tiles. Maps open in the Trails style; the *Clean* style
  draws only your tracks and uses no tiles.
- **Mountain lookup (optional, on by default, can be turned off in Settings).** If you ski somewhere that is not in the built-in list
  of ski areas, the app can ask the OpenStreetMap Overpass service (overpass-api.de) which ski area covers that spot. It sends only
  the position rounded to about 100 meters, nothing that identifies you. Like any web request, the server sees your IP address.
- **Backups you set up.** If you choose a folder (Google Drive, OneDrive, Dropbox ...) or a WebDAV server (a NAS), the backup file is
  written there, to a place you control, and the NAS password is kept on the phone, encrypted with the Android Keystore. With an
  `http://` address instead of `https://`, the password and files travel unencrypted.
- **Pictures stay in your Photos library.** SkiLog never uploads or copies them. A backup made by SkiLog holds the links and
  positions but not the pictures; whether Photos backs the pictures up is controlled by the phone (Google Photos, say), not by SkiLog.
- **Files you export or share.** GPX, CSV and backup files go only where you send them.
- **Android's own backup.** If you have Google's device backup turned on in the phone's settings, Android may include the app's data
  (not the stored NAS password) in your Google account backup. That is controlled by the phone, not by SkiLog.

## Your control

Deleting a day removes its photo markers but leaves the pictures in your Photos library until you delete them there.
You can delete a day or a lap at any time, and *Settings > Import & export > Erase all data* removes everything the app holds.
Uninstalling the app deletes its data on the phone. Backups you made yourself stay where you put them until you delete them.

## Children

SkiLog is not directed at children and does not knowingly collect anything from them.

## Contact

Ryan (naryzach): ryan5071@gmail.com
