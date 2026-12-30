import SwiftUI

/** Which episodes Download opens with: the one held, or the one Play would start (the billboard's Download) */
struct EpisodePick: Identifiable {
    var id = UUID()
    var selected: Set<String>
    var season: Int
}

/**
 * A series' Download: tick episodes (any in a season, or all of it), choose Small, Standard or High as the film's
 * Download offers, and they download one after another. With one episode ticked its streams are read, so each size
 * shows its real file (quality, size, bitrate) and Choose a File… lists them all.
 */
struct EpisodeDownloadSheet: View {
    var details: Details
    /** The streams of the episode open on the page (nil while they're found) */
    var current: StreamChoices?
    var start: EpisodePick
    /** Opens one episode, to read its streams */
    var onPreview: (String) -> Void
    /** Every stream of the one ticked, to choose a file */
    var onChooseFile: () -> Void
    var onDownload: (_ ids: [String], _ size: String) -> Void
    /** The episodes already saved, saving or waiting to: not ticked again */
    var taken: Set<String> = []

    @Environment(\.dismiss) private var dismiss
    @State private var selected: Set<String> = []
    @State private var season = 1
    @AppStorage("download.size") private var size = "Standard"

    private static let names = ["Small", "Standard", "High"]

    private var episodes: [Video] { details.videos.filter { $0.season == season && $0.isOut } }
    /** Ticked, in the series' order */
    private var ordered: [String] { details.videos.map(\.id).filter(selected.contains) }
    private var single: String? { selected.count == 1 ? selected.first : nil }
    /** The ticked episode's sizes, once its streams are in */
    private var sizes: [(name: String, option: StreamOption)] {
        guard let id = single, let c = current, c.videoId == id else { return [] }
        return StreamOption.downloadSizes(c.items)
    }
    private var loading: Bool { single != nil && (current?.videoId != single || current?.settled == false) && sizes.isEmpty }

    var body: some View {
        NavigationStack {
            List {
                Section {
                    ForEach(Self.names, id: \.self) { name in
                        Button { size = name } label: { sizeRow(name) }
                            .buttonStyle(.plain)
                    }
                    if single != nil {
                        Button { onChooseFile() } label: { Label("Choose a File…", systemImage: "list.bullet") }
                            .foregroundStyle(.white)
                    }
                } header: {
                    Text("Size")
                } footer: {
                    if selected.count > 1 { Text("Each episode gets the file nearest this size.") }
                }
                if details.seasons.count > 1 {
                    Picker("Season", selection: $season) {
                        ForEach(details.seasons, id: \.self) { s in Text(s == 0 ? "Specials" : "Season \(s)").tag(s) }
                    }
                }
                Section {
                    ForEach(episodes) { v in
                        Button { toggle(v.id) } label: { row(v) }
                            .buttonStyle(.plain)
                            .disabled(taken.contains(v.id))
                    }
                } header: {
                    HStack {
                        Text("Episodes")
                        Spacer()
                        let free = episodes.filter { !taken.contains($0.id) }
                        let all = !free.isEmpty && free.allSatisfy { selected.contains($0.id) }
                        Button(all ? "Select None" : "Select All") {
                            if all { free.forEach { selected.remove($0.id) } } else { free.forEach { selected.insert($0.id) } }
                        }
                        .font(.subheadline.weight(.semibold))
                        .textCase(nil)
                        .foregroundStyle(.white)
                    }
                }
            }
            .navigationTitle("Download")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(role: .cancel) { dismiss() }
                }
            }
            .safeAreaInset(edge: .bottom) {
                Button {
                    onDownload(ordered, size)
                    dismiss()
                } label: {
                    Text(selected.count == 1 ? "Download Episode" : selected.isEmpty ? "Choose Episodes" : "Download \(selected.count) Episodes")
                        .font(.headline)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 6)
                }
                .buttonStyle(.glassProminent)
                .tint(.white)
                .foregroundStyle(.black)
                .disabled(selected.isEmpty)
                .padding(.horizontal, 20)
                .padding(.bottom, 8)
            }
        }
        .onAppear {
            selected = start.selected.subtracting(taken)
            season = start.season
        }
        // (one ticked: its streams are read, for its real sizes)
        .task(id: single) {
            if let id = single, current?.videoId != id { onPreview(id) }
        }
    }

    private func toggle(_ id: String) {
        if selected.contains(id) { selected.remove(id) } else { selected.insert(id) }
    }

    private func row(_ v: Video) -> some View {
        HStack(spacing: 12) {
            Image(systemName: selected.contains(v.id) || taken.contains(v.id) ? "checkmark.circle.fill" : "circle")
                .font(.title3)
                .foregroundStyle(selected.contains(v.id) ? .white : Dx.muted)
            VStack(alignment: .leading, spacing: 2) {
                Text("E\(v.episode ?? 0) · \(v.title.isEmpty ? "Episode \(v.episode ?? 0)" : v.title)")
                    .lineLimit(1)
                if taken.contains(v.id) {
                    Text("In Downloads").font(.caption).foregroundStyle(Dx.muted)
                } else if v.watched {
                    Text("Watched").font(.caption).foregroundStyle(Dx.muted)
                }
            }
            Spacer(minLength: 0)
        }
        .contentShape(Rectangle())
    }

    private func sizeRow(_ name: String) -> some View {
        HStack(spacing: 12) {
            Image(systemName: size == name ? "checkmark.circle.fill" : "circle")
                .font(.title3)
                .foregroundStyle(size == name ? .white : Dx.muted)
            VStack(alignment: .leading, spacing: 2) {
                Text(name)
                Group {
                    if let o = StreamOption.downloadSize(name, in: sizes), !sizes.isEmpty {
                        Text([o.quality, ByteCountFormatter.string(fromByteCount: Int64(o.size), countStyle: .file), o.mbpsText, o.provider.isEmpty ? nil : o.provider].compactMap { $0 }.joined(separator: " · "))
                    } else if loading {
                        Text("Finding files…")
                    } else {
                        Text(name == "Small" ? "720p or better, the lightest" : name == "Standard" ? "1080p, a sensible size" : "The best quality there is")
                    }
                }
                .font(.caption)
                .foregroundStyle(Dx.muted)
            }
            Spacer(minLength: 0)
        }
        .contentShape(Rectangle())
    }
}

extension Video {
    /** Whether it can be downloaded: not one still to come (by its date too: the list doesn't always say) */
    var isOut: Bool { !upcoming && (releaseDate.map { $0 <= .now } ?? true) }
}
