import SwiftUI
#if canImport(SkiLogKit)
import SkiLogKit
#endif

public struct MountainsView: View {
    @EnvironmentObject var state: AppState
    @State private var searchText: String = ""

    public init() {}

    private var filteredMountains: [Mountain] {
        let q = searchText.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        guard !q.isEmpty else { return SkiLogRepository.bundledMountains }
        return SkiLogRepository.bundledMountains.filter {
            $0.name.lowercased().contains(q) ||
            $0.region.lowercased().contains(q) ||
            $0.country.lowercased().contains(q)
        }
    }

    private func sessionsAtMountain(_ mountain: Mountain) -> Int {
        state.sessions.filter { $0.mountain?.key == mountain.key || $0.title.contains(mountain.name) }.count
    }

    public var body: some View {
        NavigationStack {
            List {
                ForEach(filteredMountains) { mountain in
                    HStack(spacing: 14) {
                        Image(systemName: "mountain.2.circle.fill")
                            .font(.system(size: 38))
                            .foregroundColor(.blue)

                        VStack(alignment: .leading, spacing: 3) {
                            Text(mountain.name)
                                .font(.headline)
                            Text(mountain.subtitle)
                                .font(.caption)
                                .foregroundColor(.secondary)
                            Text(String(format: "%.4f° N, %.4f° W", mountain.lat, abs(mountain.lon)))
                                .font(.caption2)
                                .foregroundColor(.secondary.opacity(0.8))
                        }

                        Spacer()

                        let visits = sessionsAtMountain(mountain)
                        if visits > 0 {
                            VStack(alignment: .trailing, spacing: 2) {
                                Text("\(visits)")
                                    .font(.subheadline)
                                    .fontWeight(.bold)
                                    .foregroundColor(.blue)
                                Text("days")
                                    .font(.caption2)
                                    .foregroundColor(.secondary)
                            }
                            .padding(.horizontal, 8)
                            .padding(.vertical, 4)
                            .background(Color.blue.opacity(0.12))
                            .cornerRadius(8)
                        }
                    }
                    .padding(.vertical, 4)
                }
            }
            .searchable(text: $searchText, prompt: "Search ski resorts & regions...")
            .navigationTitle("Ski Resorts")
        }
    }
}
