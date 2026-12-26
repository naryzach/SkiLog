import SwiftUI
#if canImport(SkiLogKit)
import SkiLogKit
#endif

/// Search 1,547 bundled resorts + custom mountains, pick nearby resorts, or add a custom mountain at coordinates.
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

    private var isSearching: Bool { !query.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }

    /// What to show, and what to call it.
    private var results: (title: String, mountains: [Mountain]) {
        if isSearching { return ("Matches", catalog.search(query: query, limit: 50)) }
        if let lat = nearLat, let lon = nearLon {
            let nearby = catalog.closest(lat: lat, lon: lon, count: 10, maxM: 120_000.0).map(\.0)
            if !nearby.isEmpty { return ("Closest to this place", nearby) }
        }
        return ("Ski areas. Search to find yours.", Array(catalog.all.prefix(30)))
    }

    public var body: some View {
        let results = results
        NavigationStack {
            List {
                Section(results.title) {
                    if results.mountains.isEmpty {
                        Text("Nothing called that.")
                            .foregroundColor(p.onSurfaceVariant)
                    }
                    rows(results.mountains)
                }

                if nearLat != nil, nearLon != nil, onAddCustom != nil {
                    Section {
                        Button {
                            customName = isSearching ? query.trimmingCharacters(in: .whitespacesAndNewlines) : ""
                            addingCustom = true
                        } label: {
                            Label("Not listed? Add a mountain here", systemImage: "plus.circle.fill")
                                .foregroundColor(p.primary)
                        }
                    }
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
                    if let lat = nearLat, let lon = nearLon, let add = onAddCustom {
                        let m = add(customName.trimmingCharacters(in: .whitespacesAndNewlines), lat, lon)
                        onPick(m)
                        dismiss()
                    }
                }
                .disabled(customName.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                Button("Cancel", role: .cancel) {}
            } message: {
                Text("Saved at this spot; any day you ski within 5 km will match it automatically.")
            }
        }
    }

    private func rows(_ mountains: [Mountain]) -> some View {
        ForEach(mountains) { m in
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
