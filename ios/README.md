# SkiLog (iOS)

Native iOS (Swift / SwiftUI) app for SkiLog, brought to parity with Android SkiLog v1.1.6 and consolidated under `ios/` in this repository.

## Highlights
- **Alpine Theme & Equal-Height Layout**: Cool-slate / alpine-blue Light & Dark palette (`#1565C0` / `#7DB8FF`), tabular numerals, flat tinted `AppCard` surfaces, and equal-height `StatGrid` tiles across every screen.
- **4-Tab Navigation**: `Ski` / `Board` (adapts to sport), `Days`, `Stats`, `Mountains`, with Trail Map and Settings in the top bar.
- **Live GPS & Barometer Tracking**: CoreLocation background tracking, `AltitudeFuser` barometer/GPS fusion, real-time `Segmenter` (`LOW`/`NORMAL`/`HIGH`), `AutoStopPolicy`, and crash/interrupted-day recovery.
- **Fast Laps**: `LapDetector` with lift-aware arming, downhill confirmation, splits (25/50/75/100%), course grouping, and comparison charts.
- **Interactive Maps & Photos**: 4 map styles (Clean, Trails w/ OpenSnowMap, Topo, Satellite), viewport preservation on live updates, speed-colored runs, EXIF/track-interpolated map photo pins, and `SegmentDetailSheet` with chart-scrubbing map cursor dot.
- **Days, Mountains & Stats**: Season-grouped days with safer multi-day merging (`MergeRules` + Undo), bundled 1,547-resort catalog + custom/OSM lookup, multi-day mountain heatmaps, GPX/`.skiz`/`.zip` import & export, and WebDAV/folder backup.

## Building & Testing

```bash
# Run unit tests
DEVELOPER_DIR=/Applications/Xcode.app/Contents/Developer swift test

# Build iOS Release app
DEVELOPER_DIR=/Applications/Xcode.app/Contents/Developer xcrun xcodebuild \
  -project SkiLog.xcodeproj -scheme SkiLog -configuration Release \
  -destination "generic/platform=iOS" CODE_SIGN_IDENTITY="" CODE_SIGNING_REQUIRED=NO CODE_SIGNING_ALLOWED=NO build
```
