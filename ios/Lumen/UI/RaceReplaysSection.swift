import SwiftUI

/**
 * Past races in Sports, set out as a show's episodes are: the series, then the months (Formula 1: the weekends) as its seasons,
 * and every race in one row under them. Only races with a video are here; a tap plays it, a hold offers it from the start.
 */
struct RaceReplaysSection: View {
    @State private var replays = RaceReplays.shared
    @AppStorage("lumen.racePage") private var page = "f1"
    /** The race at the front of the row */
    @State private var front: String?
    @Environment(\.horizontalSizeClass) private var sizeClass

    private var pages: [(String, String)] {
        // (all of them while it's still looking: choosing one has it looked for first)
        RaceReplays.pages.filter { p in replays.looking || p.0 == page || replays.races.contains { $0.page == p.0 } }
    }
    private var races: [RaceReplay] { replays.races.filter { $0.page == page } }

    var body: some View {
        // (a view that's always there, if empty: its task is what looks for them)
        VStack(alignment: .leading, spacing: 12) {
            if !replays.races.isEmpty || replays.looking {
                Text("Replays").font(.title3.bold()).padding(.horizontal, Dx.gutter)
                chips(pages.map(\.0), chosen: page, label: { id in pages.first { $0.0 == id }?.1 ?? id }) { page = $0; front = nil }
                if races.isEmpty {
                    if replays.looking {
                        Text("Looking for replays…").font(.subheadline).foregroundStyle(Dx.muted).padding(.horizontal, Dx.gutter)
                    }
                } else {
                    row
                }
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .task(id: page) { await replays.keepLooking(page) }
    }

    @ViewBuilder private var row: some View {
        let list = races
        let tabs = list.reduce(into: [String]()) { if $0.last != $1.tab && !$0.contains($1.tab) { $0.append($1.tab) } }
        let tab = list.first { $0.key == front }?.tab ?? tabs.first ?? ""
        let width: CGFloat = sizeClass == .regular ? 300 : 250
        chips(tabs, chosen: tab, quiet: true, label: { $0 }) { t in
            withAnimation(.smooth) { front = list.first { $0.tab == t }?.key }
        }
        ScrollView(.horizontal) {
            LazyHStack(alignment: .top, spacing: 14) {
                ForEach(list) { r in
                    Button { replays.play(r) } label: { RaceCard(race: r, width: width, busy: replays.opening == r.key) }
                        .buttonStyle(.plain)
                        .contextMenu {
                            Button { replays.play(r) } label: { Label(r.progress > 0 ? "Resume" : "Play", systemImage: "play.fill") }
                            if r.progress > 0 { Button { replays.play(r, fromStart: true) } label: { Label("Start from the Beginning", systemImage: "arrow.counterclockwise") } }
                        }
                }
            }
            .scrollTargetLayout()
        }
        .contentMargins(.horizontal, Dx.gutter, for: .scrollContent)
        .scrollPosition(id: $front, anchor: .leading)
        .scrollIndicators(.hidden)
    }

    private func chips(_ items: [String], chosen: String, quiet: Bool = false, label: @escaping (String) -> String, pick: @escaping (String) -> Void) -> some View {
        ScrollViewReader { reader in
            ScrollView(.horizontal) {
                HStack(spacing: quiet ? 20 : 8) {
                    ForEach(items, id: \.self) { i in
                        Button { pick(i) } label: {
                            if quiet {
                                Text(label(i)).font(.subheadline.weight(i == chosen ? .bold : .medium)).foregroundStyle(i == chosen ? .white : Dx.muted).padding(.vertical, 6)
                            } else {
                                Text(label(i)).font(.subheadline.weight(.semibold)).padding(.horizontal, 14).padding(.vertical, 8)
                                    .foregroundStyle(i == chosen ? .black : .white)
                                    .background(i == chosen ? AnyShapeStyle(.white) : AnyShapeStyle(.white.opacity(0.12)), in: .capsule)
                            }
                        }
                        .buttonStyle(.plain)
                        .accessibilityAddTraits(i == chosen ? .isSelected : [])
                        .id(i)
                    }
                }
                .padding(.horizontal, Dx.gutter)
            }
            .scrollIndicators(.hidden)
            .onChange(of: chosen) { _, now in withAnimation(.smooth) { reader.scrollTo(now, anchor: .center) } }
        }
    }
}

private struct RaceCard: View {
    var race: RaceReplay
    var width: CGFloat
    var busy: Bool
    /** The photo couldn't be had: the addon's own copy of it */
    @State private var spare = false

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            RacePicture(url: spare ? race.spare : race.picture) { if race.spare != nil { spare = true } }
                .frame(width: width, height: width * 9 / 16)
                .overlay(alignment: .bottom) { if race.progress > 0 { ProgressLine(value: race.progress, colour: Dx.accent).padding(10) } }
                .overlay(alignment: .topTrailing) { if race.watched { Image(systemName: "checkmark.circle.fill").font(.title3).padding(8).accessibilityLabel("Watched") } }
                .overlay { if busy { ZStack { Color.black.opacity(0.55); ProgressView().tint(.white).controlSize(.large) } } }
                .clipShape(.rect(cornerRadius: 14))
            VStack(alignment: .leading, spacing: 2) {
                Text(race.dayText).font(.caption.weight(.semibold)).foregroundStyle(Dx.muted)
                Text(race.title).font(.subheadline.weight(.semibold)).lineLimit(2).multilineTextAlignment(.leading)
            }
        }
        .frame(width: width, alignment: .leading)
        .contentShape(.rect)
    }
}

private struct RacePicture: View {
    var url: URL?
    var onMissing: () -> Void

    var body: some View {
        Color.clear.overlay {
            WebImage(url: url) { $0.resizable().aspectRatio(contentMode: .fill) } placeholder: { missing in
                Rectangle().fill(Dx.raised).onChange(of: missing, initial: true) { if missing { onMissing() } }
            }
        }
        .clipped()
    }
}
