import SwiftUI
#if canImport(SkiLogKit)
import SkiLogKit
#endif

public struct LapRowView: View {
    @Environment(\.skiPalette) private var p
    let rank: Int?
    let title: String
    let subtitle: String
    let timeMs: Int64
    let deltaMs: Int64?
    let highlight: Bool
    let action: (() -> Void)?

    public init(
        rank: Int?,
        title: String,
        subtitle: String,
        timeMs: Int64,
        deltaMs: Int64?,
        highlight: Bool = false,
        action: (() -> Void)? = nil
    ) {
        self.rank = rank
        self.title = title
        self.subtitle = subtitle
        self.timeMs = timeMs
        self.deltaMs = deltaMs
        self.highlight = highlight
        self.action = action
    }

    public var body: some View {
        let best = rank == 1
        let tint = best ? p.good : p.onSurfaceVariant
        let inner = HStack(spacing: 12) {
            Text(rank.map { "\($0)" } ?? "·")
                .font(.system(size: 14, weight: .bold))
                .foregroundColor(tint)
                .frame(width: 34, height: 34)
                .background(tint.opacity(0.16))
                .clipShape(Circle())

            VStack(alignment: .leading, spacing: 2) {
                Text(title)
                    .font(.system(size: 14, weight: .semibold))
                    .foregroundColor(p.onSurface)
                    .lineLimit(1)
                Text(subtitle)
                    .font(.system(size: 12))
                    .foregroundColor(p.onSurfaceVariant)
                    .lineLimit(1)
            }
            Spacer(minLength: 4)

            VStack(alignment: .trailing, spacing: 2) {
                Text("\(Units.lapTime(ms: timeMs)) s")
                    .font(.system(size: 15, weight: .bold).monospacedDigit())
                    .foregroundColor(p.onSurface)
                if let deltaMs {
                    Text(deltaMs == 0 ? "best" : Units.lapDelta(ms: deltaMs))
                        .font(.system(size: 11).monospacedDigit())
                        .foregroundColor(deltaMs == 0 ? p.good : p.onSurfaceVariant)
                }
            }
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 10)
        .background(highlight ? p.primaryContainer : p.surfaceContainer)
        .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))

        if let action {
            Button(action: action) { inner }.buttonStyle(.plain)
        } else {
            inner
        }
    }
}

public struct LapPanelView: View {
    @Environment(\.skiPalette) private var p
    @ObservedObject var tracker: TrackingManager
    let settings: AppSettings
    let courses: [SkiCourse]
    let laps: [SkiLap]
    let onToggleAutoStart: (Bool) -> Void
    let onOpenLap: (Int64) -> Void

    @State private var dismissedLapId: Int64 = 0

    public var body: some View {
        let lap = tracker.lapState
        let u = settings.units

        switch lap.phase {
        case .armed:
            AppCard(radius: 22, color: p.tertiaryContainer) {
                VStack(alignment: .leading, spacing: 8) {
                    HStack(spacing: 8) {
                        Image(systemName: "timer")
                            .foregroundColor(p.onTertiaryContainer)
                        Text(armedHeader(lap))
                            .font(.system(size: 16, weight: .bold))
                            .foregroundColor(p.onTertiaryContainer)
                    }
                    if let msg = lap.message {
                        Text(msg)
                            .font(.system(size: 13, weight: .semibold))
                            .foregroundColor(p.onTertiaryContainer)
                    }
                    Text(LapDetector.triggerDescription(trigger: lap.trigger, waitingForLift: lap.waitingForLift, dropLeftM: lap.dropLeftM, units: u))
                        .font(.system(size: 14))
                        .foregroundColor(p.onTertiaryContainer)
                    if !lap.waitingForLift && lap.trigger == .speed {
                        Text("Now \(Units.speed(mps: lap.speedMps, system: u))")
                            .font(.system(size: 13).monospacedDigit())
                            .foregroundColor(p.onTertiaryContainer)
                    }
                    Toggle(isOn: Binding(
                        get: { settings.lapAutoStart },
                        set: { onToggleAutoStart($0) }
                    )) {
                        Text("Start automatically")
                            .font(.system(size: 14))
                            .foregroundColor(p.onTertiaryContainer)
                    }
                    .tint(p.tertiary)

                    rateLine(hz: lap.fixHz, sats: lap.satellites, color: p.onTertiaryContainer.opacity(0.85))

                    HStack(spacing: 10) {
                        Button {
                            tracker.startLapNow()
                        } label: {
                            Label("Start now", systemImage: "play.fill")
                                .font(.system(size: 14, weight: .semibold))
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 10)
                        }
                        .buttonStyle(.borderedProminent)
                        .tint(p.primary)

                        Button {
                            tracker.cancelLap()
                        } label: {
                            Text("Cancel")
                                .font(.system(size: 14, weight: .semibold))
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 10)
                        }
                        .buttonStyle(.bordered)
                        .tint(p.onTertiaryContainer)
                    }
                }
                .padding(18)
            }

        case .active:
            TimelineView(.periodic(from: .now, by: 0.05)) { context in
                let nowMs = Int64(context.date.timeIntervalSince1970 * 1000)
                let elapsed = max(0, nowMs - lap.startTimeMs)
                AppCard(radius: 22, color: p.primaryContainer) {
                    VStack(spacing: 6) {
                        Text("FAST LAP")
                            .font(.system(size: 12, weight: .bold))
                            .foregroundColor(p.onPrimaryContainer)
                        Text(Units.lapTime(ms: elapsed))
                            .font(.system(size: 64, weight: .black).monospacedDigit())
                            .foregroundColor(p.onPrimaryContainer)
                            .lineLimit(1)
                            .minimumScaleFactor(0.6)
                        let gPart = lap.maxG.isNaN ? "" : " · \(Units.num(lap.maxG, decimals: 1)) g"
                        Text("\(Units.speed(mps: lap.speedMps, system: u)) · top \(Units.speed(mps: lap.topSpeedMps, system: u)) · \(Units.distance(m: lap.distanceM, system: u))\(gPart)")
                            .font(.system(size: 13, weight: .medium).monospacedDigit())
                            .foregroundColor(p.onPrimaryContainer)
                            .lineLimit(1)
                            .minimumScaleFactor(0.8)
                        rateLine(hz: lap.fixHz, sats: lap.satellites, color: p.onPrimaryContainer.opacity(0.8))

                        Button {
                            tracker.endLapNow()
                        } label: {
                            Label("End lap", systemImage: "stop.fill")
                                .font(.system(size: 15, weight: .semibold))
                                .foregroundColor(p.onError)
                                .frame(maxWidth: .infinity)
                                .frame(height: 48)
                                .background(p.error)
                                .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
                        }
                        .buttonStyle(.plain)
                        .padding(.top, 6)
                    }
                    .frame(maxWidth: .infinity)
                    .padding(18)
                }
            }

        case .none:
            VStack(spacing: 8) {
                let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
                if lap.lastLapId != 0 && lap.lastLapId != dismissedLapId && (nowMs - lap.lastLapAtMs) < 5 * 60_000 {
                    lapResultCard(lapId: lap.lastLapId, units: u)
                }
                if let msg = lap.message {
                    AppCard(radius: 14, color: p.errorContainer) {
                        Text(msg)
                            .font(.system(size: 13))
                            .foregroundColor(p.onErrorContainer)
                            .padding(12)
                    }
                }
                if tracker.status == .recording {
                    HStack(spacing: 8) {
                        Button {
                            tracker.armLap()
                        } label: {
                            HStack(spacing: 6) {
                                Image(systemName: "timer")
                                Text("Fast lap")
                                    .font(.system(size: 14, weight: .semibold))
                                Text(settings.lapAutoStart ? "· next run" : "· start now")
                                    .font(.system(size: 12))
                                    .foregroundColor(p.onSecondaryContainer.opacity(0.8))
                            }
                            .foregroundColor(p.onSecondaryContainer)
                            .frame(maxWidth: .infinity)
                            .frame(height: 42)
                            .background(p.secondaryContainer)
                            .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
                        }
                        .buttonStyle(.plain)

                        FilterChipButton("Auto", selected: settings.lapAutoStart) {
                            onToggleAutoStart(!settings.lapAutoStart)
                        }
                    }
                }
            }
        }
    }

    private func armedHeader(_ lap: LiveLapState) -> String {
        if lap.waitingForLift { return "Fast lap · on the lift" }
        switch lap.trigger {
        case .confirming: return "Fast lap · starting"
        case .manual: return "Fast lap · manual start"
        default: return "Fast lap · ready"
        }
    }

    private func rateLine(hz: Double, sats: Int, color: Color) -> some View {
        let rate = hz >= 0.5 ? "GPS \(Units.num(hz, decimals: 1)) fixes/sec" : "waiting for GPS"
        return Text(rate + (sats > 0 ? " · \(sats) sats" : ""))
            .font(.system(size: 12))
            .foregroundColor(color)
    }

    @ViewBuilder
    private func lapResultCard(lapId: Int64, units u: UnitSystem) -> some View {
        let lap = laps.first { $0.id == lapId }
        AppCard(radius: 18, color: p.secondaryContainer) {
            VStack(alignment: .leading, spacing: 4) {
                HStack {
                    Text("Lap saved")
                        .font(.system(size: 12, weight: .bold))
                        .foregroundColor(p.onSecondaryContainer)
                    Spacer()
                    Button { dismissedLapId = lapId } label: {
                        Image(systemName: "xmark")
                            .font(.system(size: 13, weight: .bold))
                            .foregroundColor(p.onSecondaryContainer)
                            .frame(width: 44, height: 30)
                            .contentShape(Rectangle())
                    }
                    .accessibilityLabel("Close")
                }
                if let lap {
                    let course = courses.first { c in c.laps.contains { $0.id == lap.id } }
                    let rank = (course?.laps.firstIndex(where: { $0.id == lap.id }) ?? 0) + 1
                    let size = course?.laps.count ?? 1
                    Text("\(Units.lapTime(ms: lap.durationMs)) s")
                        .font(.system(size: 32, weight: .black).monospacedDigit())
                        .foregroundColor(p.onSecondaryContainer)
                    let rankText: String = {
                        if size <= 1 { return "First lap on this course" }
                        if rank == 1, let second = course?.laps.dropFirst().first {
                            return "New best! \(Units.lapDelta(ms: lap.durationMs - second.durationMs).replacingOccurrences(of: "-", with: "")) quicker"
                        }
                        let diff = lap.durationMs - (course?.best.durationMs ?? lap.durationMs)
                        return "#\(rank) of \(size) on this course · \(Units.lapDelta(ms: diff)) to best"
                    }()
                    Text(rankText)
                        .font(.system(size: 13, weight: .semibold))
                        .foregroundColor(p.onSecondaryContainer)
                    Button("See splits and compare") { onOpenLap(lap.id) }
                        .font(.system(size: 13, weight: .bold))
                        .foregroundColor(p.secondary)
                        .padding(.top, 2)
                } else {
                    Text("Working out your lap…")
                        .font(.system(size: 13))
                        .foregroundColor(p.onSecondaryContainer)
                }
            }
            .padding(14)
        }
    }
}
