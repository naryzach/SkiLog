import SwiftUI
#if canImport(SkiLogKit)
import SkiLogKit
#endif

/// Search 1,549 bundled resorts + custom mountains, pick nearby resorts, or add a custom mountain at coordinates.
public struct MountainPickerSheet: View {
    @Environment(\.skiPalette) private var p
    @Environment(\.dismiss) private var dismiss

    let catalog: MountainCatalog
    let nearLat: Double?
    let nearLon: Double?
    let allowNone: Bool
    let onAddCustom: ((String, Double, Double) -> Mountain)?
    let onPick: (Mountain?) -> Void

    @State private var query = ""
    @State private var addingCustom = false
    @State private var customName = ""

    public init(
        catalog: MountainCatalog,
        nearLat: Double? = nil,
        nearLon: Double? = nil,
        allowNone: Bool = true,
        onAddCustom: ((String, Double, Double) -> Mountain)? = nil,
        onPick: @escaping (Mountain?) -> Void
    ) {
        self.catalog = catalog
        self.nearLat = nearLat
        self.nearLon = nearLon
        self.allowNone = allowNone
        self.onAddCustom = onAddCustom
        self.onPick = onPick
    }

    private var results: [Mountain] {
        if !query.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            return catalog.search(query: query, limit: 50)
        }
        if let lat = nearLat, let lon = nearLon {
            let nearby = catalog.closest(lat: lat, lon: lon, count: 10, maxM: 120_000.0).map(\.0)
            if !nearby.isEmpty { return nearby }
        }
        return Array(catalog.all.prefix(30))
    }

    public var body: some View {
        NavigationStack {
            List {
                if query.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && nearLat != nil && nearLon != nil {
                    Section("Closest to your location") {
                        rows
                    }
                } else {
                    Section(query.isEmpty ? "Ski areas (\(catalog.all.count))" : "Matches") {
                        if results.isEmpty {
                            Text("Nothing called that.")
                                .foregroundColor(p.onSurfaceVariant)
                        } else {
                            rows
                        }
                    }
                }

                if let lat = nearLat, let lon = nearLon, onAddCustom != nil {
                    Section {
                        Button {
                            addingCustom = true
                        } label: {
                            Label("Not listed? Add a mountain here", systemImage: "plus.circle.fill")
                                .foregroundColor(p.primary)
                        }
                    }
                    .onAppear { _ = (lat, lon) }
                }

                if allowNone {
                    Section {
                        Button("No mountain") {
                            onPick(nil)
                            dismiss()
                        }
                        .foregroundColor(p.error)
                    }
                }
            }
            .searchable(text: $query, prompt: "Search \(catalog.all.count) ski areas")
            .navigationTitle("Choose mountain")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { dismiss() }
                }
            }
            .alert("Add a mountain here", isPresented: $addingCustom) {
                TextField("Mountain name", text: $customName)
                Button("Add") {
                    if let lat = nearLat, let lon = nearLon, !customName.trimmingCharacters(in: .whitespaces).isEmpty, let add = onAddCustom {
                        let m = add(customName, lat, lon)
                        onPick(m)
                        dismiss()
                    }
                }
                Button("Cancel", role: .cancel) {}
            } message: {
                Text("Saved at this spot; any day you ski within 5 km will match it automatically.")
            }
        }
    }

    @ViewBuilder
    private var rows: some View {
        ForEach(results) { m in
            Button {
                onPick(m)
                dismiss()
            } label: {
                VStack(alignment: .leading, spacing: 2) {
                    Text(m.name)
                        .font(.system(size: 15, weight: .medium))
                        .foregroundColor(p.onSurface)
                    if !m.subtitle.isEmpty {
                        Text(m.subtitle)
                            .font(.system(size: 12))
                            .foregroundColor(p.onSurfaceVariant)
                    }
                }
            }
        }
    }
}
