import SwiftUI

/** A past race: its picture, how far through it is, the day and which one it was */
struct RaceCard: View {
    var race: RaceReplay
    var width: CGFloat
    var busy: Bool
    /** Among other series: which one it is, and the race's whole name */
    var showsSeries = false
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
                Text(showsSeries ? race.seriesName : race.dayText).font(.caption.weight(.semibold)).foregroundStyle(Dx.muted)
                Text(showsSeries ? race.name : race.title).font(.subheadline.weight(.semibold)).lineLimit(2).multilineTextAlignment(.leading)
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
