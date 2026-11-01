# SkiLog-Swift

Native iOS (Swift / SwiftUI) version of the Android SkiLog ski and snowboard tracker.

## Overview
SkiLog-Swift provides an ad-free, privacy-first ski and snowboard tracking application with automatic run and lift detection, vertical drop calculation, and season statistics.

### Key Capabilities
- **Day & Outing Log**: Timeline of all ski days with resort badges, snow conditions, total vertical descent, run counts, top speeds, and duration.
- **Live Digital Tracker HUD**: Real-time speedometer gauge, current altitude, live activity state (Skiing, Lift, Resting), run counter, and elapsed stopwatch.
- **Resort Catalog**: Directory of top ski destinations across North America, Europe, and Asia with GPS coordinates and visit history.
- **Season Analytics**: Swift Charts displaying vertical drop progression and resort breakdown alongside season milestone trophies (10,000 Vertical Drop Club, 50+ mph Speed Demon).
- **Flexible Units**: Instant switching between Imperial (mph, ft, mi) and Metric (km/h, m, km).
- **Offline & Atomic Persistence**: Robust local JSON storage without accounts or trackers required.

## Architecture
- `SkiLogKit`: Domain calculations, unit conversions, resort models, and JSON persistence (`SkiLogRepository`).
- `SkiLogApp`: Modern SwiftUI application for iOS 16+.

## Building & Testing
### Command Line SPM
```bash
swift test
```

### Xcode Build
```bash
DEVELOPER_DIR=/Applications/Xcode.app/Contents/Developer xcrun xcodebuild -project SkiLog.xcodeproj -scheme SkiLog -destination "generic/platform=iOS" -configuration Release build
```
