# SkiLog privacy policy

*Draft: add your contact line and date before publishing, and host this page at a public address for the Play Console.*

SkiLog is a ski tracker that keeps your data on your phone. It has no accounts, no advertising, no analytics and no third-party SDKs.

## What the app reads

- **Precise location (GPS)** while you are recording a ski day, including with the screen off. It is used to find your runs, lifts, speeds,
  distance and the mountain you are at.
- **Barometer** (altitude), and during a *fast lap* the **motion sensor** (G-force) and the **GPS satellite count**.
- What you type: day titles, notes, ratings, conditions, mountain names.

SkiLog asks for location only while the app is in use; it does not ask for background location. Recording keeps going with the
screen off as a foreground service with a visible notification.

## Where it goes

- **Nowhere, by default.** Days, tracks and laps are stored in the app's private storage on the phone.
- **Mountain lookup (optional, on by default, can be turned off in Settings).** If you ski somewhere that is not in the built-in list
  of ski areas, the app can ask the OpenStreetMap Overpass service (overpass-api.de) which ski area covers that spot. It sends only
  the position rounded to about 100 metres, nothing that identifies you. Like any web request, the server sees your IP address.
- **Backups you set up.** If you choose a folder (Google Drive, OneDrive, Dropbox ...) or a WebDAV server (a NAS), the backup file is
  written there, to a place you control, and the NAS password is kept on the phone, encrypted with the Android Keystore.
- **Files you export or share.** GPX, CSV and backup files go only where you send them.
- **Android's own backup.** If you have Google's device backup turned on in the phone's settings, Android may include the app's data
  (not the stored NAS password) in your Google account backup. That is controlled by the phone, not by SkiLog.

## Your control

You can delete a day or a lap at any time, and *Settings > Import & export > Erase all data* removes everything the app holds.
Uninstalling the app deletes its data on the phone. Backups you made yourself stay where you put them until you delete them.

## Children

SkiLog is not directed at children and does not knowingly collect anything from them.

## Contact

[your name and contact email]
