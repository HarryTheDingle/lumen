import LumosEngine
import SwiftUI

// The TV tab's pieces: the big picture at a page's top, and the cards in its rows

extension Color {
    /** One of the engine's colours (0xAARRGGBB) */
    init(argb: Int64) {
        self.init(.sRGB, red: Double((argb >> 16) & 0xff) / 255, green: Double((argb >> 8) & 0xff) / 255, blue: Double(argb & 0xff) / 255)
    }
    static func team(_ name: String) -> Color { Color(argb: LivePages.shared.teamColour(name: name)) }
    static func channel(_ name: String) -> Color { Color(argb: LivePages.shared.channelColour(name: name)) }
}

extension Fixture {
    /** "Man City v Tottenham", or the event's name */
    var title: String {
        guard let h = home, let a = away else { return name.isEmpty ? leagueName : name }
        return "\(h.short ?? h.name) v \(a.short ?? a.name)"
    }
    var sided: Bool { home != nil && away != nil }
    /** On now, on a channel here */
    var watchable: Bool { status == .live && !channels.isEmpty }
    /** "Today 15:00", "Sun 3 Jan 16:30" */
    var when: String { "\(dayName(start)) \(LiveTV.clock(start))" }

    func score(hidden: Bool) -> String? {
        guard !hidden, status != .upcoming, let h = home?.score, let a = away?.score else { return nil }
        return "\(h) – \(a)"
    }

    /** The line under its name: when it is, or how it stands, and where it's on */
    func line(hideScores: Bool) -> String {
        let parts: [String?] = switch status {
        case .live: ["Live", clock ?? detail, score(hidden: hideScores), whereText]
        case .final: [detail ?? "Full time", score(hidden: hideScores), dayName(start)]
        case .upcoming: [when, whereText]
        }
        return parts.compactMap { $0 }.joined(separator: " · ")
    }
}

func dayName(_ d: Date) -> String {
    let cal = Calendar.current
    return cal.isDateInToday(d) ? "Today" : cal.isDateInTomorrow(d) ? "Tomorrow" : cal.isDateInYesterday(d) ? "Yesterday" : d.formatted(.dateTime.weekday(.abbreviated).day().month(.abbreviated))
}

/** A team's badge: the one drawn for dark colours, then its usual one, then its initials */
struct Crest: View {
    var side: Fixture.Side
    var size: CGFloat

    var body: some View {
        let usual = side.logo
        let dark = usual.flatMap { URL(string: LivePages.shared.badge(url: $0.absoluteString)) }
        WebImage(url: dark) { $0.resizable().scaledToFit() } placeholder: { missing in
            if missing {
                WebImage(url: usual) { $0.resizable().scaledToFit() } placeholder: { none in
                    if none {
                        Circle().fill(.white.opacity(0.16)).overlay {
                            Text(side.name.split(separator: " ").prefix(2).compactMap(\.first).map(String.init).joined())
                                .font(.system(size: size * 0.34, weight: .heavy)).foregroundStyle(.white)
                        }
                    }
                }
            }
        }
        .frame(width: size, height: size)
        .accessibilityHidden(true)
    }
}

/** Two teams' colours, meeting on a slant */
struct TeamColours: View {
    var home: String
    var away: String
    private struct Slant: Shape {
        func path(in r: CGRect) -> Path {
            Path { p in
                let lean = r.height * 0.13
                p.move(to: CGPoint(x: r.midX + lean, y: r.minY)); p.addLine(to: CGPoint(x: r.maxX, y: r.minY))
                p.addLine(to: CGPoint(x: r.maxX, y: r.maxY)); p.addLine(to: CGPoint(x: r.midX - lean, y: r.maxY)); p.closeSubpath()
            }
        }
    }
    var body: some View { Color.team(home).overlay { Slant().fill(Color.team(away)) } }
}

// MARK: - The big picture

enum TVArt {
    /** A photo, another address for it, and the colour while there's neither */
    case photo(URL?, spare: URL?, tint: Color)
    case match(Fixture.Side, Fixture.Side)
    case channel(name: String, logo: URL?)
    case symbol(String)
}

/** The top of a TV page: one picture from edge to edge, what it is, and the button that plays it */
struct TVHero<Actions: View>: View {
    var art: TVArt
    var kicker: String
    var title: String
    var line: String
    var live = false
    var height: CGFloat
    @ViewBuilder var actions: Actions
    @Environment(\.horizontalSizeClass) private var width

    var body: some View {
        let wide = width == .regular
        ZStack(alignment: .bottomLeading) {
            Color.black
                .overlay(alignment: .top) { TVPicture(art: art, height: height) }
                .overlay { LinearGradient(stops: [.init(color: .clear, location: 0.36), .init(color: .black.opacity(0.7), location: 0.72), .init(color: .black, location: 1)], startPoint: .top, endPoint: .bottom) }
                .overlay { if wide, case .photo = art { LinearGradient(colors: [.black.opacity(0.7), .clear], startPoint: .leading, endPoint: .center) } }
                .clipped()
            VStack(alignment: .leading, spacing: 5) {
                if !kicker.isEmpty { Text(kicker).font(.subheadline.weight(.semibold)).foregroundStyle(.white.opacity(0.8)).lineLimit(1) }
                Text(title).font(wide ? .system(size: 44, weight: .bold) : .largeTitle.bold()).tracking(-0.5).lineLimit(3).minimumScaleFactor(0.7)
                if !line.isEmpty {
                    HStack(spacing: 7) {
                        if live { Circle().fill(.red).frame(width: 8, height: 8).accessibilityHidden(true) }
                        Text(line).font(.subheadline.weight(.medium)).foregroundStyle(.white.opacity(0.85)).lineLimit(2)
                    }
                }
                HStack(spacing: 10) { actions }.frame(maxWidth: wide ? 340 : .infinity).padding(.top, 10)
            }
            .frame(maxWidth: 620, alignment: .leading)
            .padding(.horizontal, Dx.gutter)
            .padding(.bottom, 6)
        }
        .frame(height: height)
    }
}

private struct TVPicture: View {
    var art: TVArt
    var height: CGFloat

    var body: some View {
        switch art {
        case .photo(let url, let spare, let tint):
            Color.clear.overlay {
                WebImage(url: url) { $0.resizable().aspectRatio(contentMode: .fill) } placeholder: { missing in
                    if missing, let spare, spare != url {
                        WebImage(url: spare) { $0.resizable().aspectRatio(contentMode: .fill) } placeholder: { _ in wash(tint) }
                    } else { wash(tint) }
                }
            }
            .id(url)
        case .match(let home, let away):
            TeamColours(home: home.name, away: away.name).overlay(alignment: .top) {
                HStack {
                    Crest(side: home, size: height * 0.25).frame(maxWidth: .infinity)
                    Crest(side: away, size: height * 0.25).frame(maxWidth: .infinity)
                }
                .padding(.top, height * 0.28)
            }
        case .channel(let name, let logo):
            wash(.channel(name)).overlay(alignment: .top) {
                ChannelMark(name: name, logo: logo).frame(width: 190, height: 110).padding(.top, height * 0.27)
            }
        case .symbol(let name):
            wash(Color(white: 0.16)).overlay(alignment: .top) {
                Image(systemName: name).font(.system(size: height * 0.2)).foregroundStyle(.white.opacity(0.16)).padding(.top, height * 0.3)
            }
        }
    }

    private func wash(_ c: Color) -> some View { LinearGradient(colors: [c, c.opacity(0.35)], startPoint: .topLeading, endPoint: .bottomTrailing) }
}

// MARK: - Channels

extension LiveTV {
    /** Sky's logos come at 150 px from the guide; a phone's screen wants more */
    nonisolated static func sharper(_ url: URL?) -> URL? {
        url.flatMap { URL(string: $0.absoluteString.replacingOccurrences(of: "/newchanlogos/150/150/", with: "/newchanlogos/300/300/")) }
    }
}

extension GuideRow {
    /** Whether the provider still has a programme that has started, to play from its beginning */
    func keeps(_ p: Programme) -> Bool {
        channelId != nil && catchup && p.start < Date() && p.start > Date().addingTimeInterval(-Double(max(catchupDays, 1)) * 86400)
    }
}

/** A channel's logo, or its name */
struct ChannelMark: View {
    var name: String
    var logo: URL?
    var body: some View {
        WebImage(url: logo) { $0.resizable().scaledToFit() } placeholder: { missing in
            if missing { Text(name).font(.headline.weight(.heavy)).multilineTextAlignment(.center).lineLimit(3).minimumScaleFactor(0.5) }
        }
    }
}

/** A channel as a tile in its own colour, its logo in white on it (a provider's own logo, already in colour, sits on grey) */
struct ChannelTile: View {
    var id: String?
    var name: String
    var logo: URL?
    var progress: Double?
    var corner: CGFloat = 14

    var body: some View {
        let url = (id.flatMap { LiveTV.shared.guideLogos[$0] } ?? logo).flatMap { LiveTV.sharper($0) }
        let white = url == nil || url!.absoluteString.contains("newchanlogos") || { if case .missing = Pictures.cached(url) { true } else { false } }()
        RoundedRectangle(cornerRadius: corner)
            .fill(white ? Color.channel(name) : Color(white: 0.14))
            .overlay { GeometryReader { g in ChannelMark(name: name, logo: url).padding(.horizontal, g.size.width * 0.1).padding(.vertical, g.size.height * 0.16).frame(width: g.size.width, height: g.size.height) } }
            .overlay(alignment: .bottom) { if let progress { ProgressLine(value: progress).padding(10) } }
    }
}

/** What's on a channel: its tile, how far through, and the programme under it */
struct ChannelCard: View {
    var channel: LiveChannel

    var body: some View {
        Button { LiveTV.shared.play(channel.id, name: channel.name) } label: {
            VStack(alignment: .leading, spacing: 8) {
                ChannelTile(id: channel.id, name: channel.name, logo: channel.logo, progress: channel.now?.progress())
                    .aspectRatio(16 / 9, contentMode: .fit)
                VStack(alignment: .leading, spacing: 1) {
                    // (a channel with no guide: just its name)
                    if let now = channel.now { Text(channel.name).font(.caption.weight(.semibold)).foregroundStyle(Dx.muted).lineLimit(1); Text(now.title).font(.subheadline.weight(.semibold)).lineLimit(1) }
                    else { Text(channel.name).font(.subheadline.weight(.semibold)).lineLimit(1) }
                }
            }
            .contentShape(.rect)
        }
        .buttonStyle(.plain)
        .channelMenu(channel.id, name: channel.name, favourite: channel.favourite)
    }
}

// MARK: - Matches

/** A match as a card in its teams' colours: their badges, who's playing, when and where */
struct MatchCard: View {
    var fixture: Fixture
    var width: CGFloat
    var hideScores: Bool
    var open: () -> Void

    var body: some View {
        Button(action: open) {
            VStack(alignment: .leading, spacing: 0) {
                if let h = fixture.home, let a = fixture.away {
                    HStack {
                        Crest(side: h, size: 58).frame(maxWidth: .infinity)
                        if let s = fixture.score(hidden: hideScores) { Text(s).font(.title3.bold().monospacedDigit()).fixedSize() }
                        Crest(side: a, size: 58).frame(maxWidth: .infinity)
                    }
                }
                Spacer(minLength: 0)
                Text(fixture.title).font(.subheadline.weight(.bold)).lineLimit(fixture.sided ? 1 : 2)
                HStack(spacing: 5) {
                    if fixture.status == .live { Circle().fill(.red).frame(width: 7, height: 7) }
                    Text(line).font(.caption.weight(.medium)).foregroundStyle(.white.opacity(0.85)).lineLimit(1)
                }
            }
            .padding(14)
            .frame(width: width, height: width * 0.65, alignment: .topLeading)
            .background {
                ZStack {
                    if let h = fixture.home, let a = fixture.away { TeamColours(home: h.name, away: a.name) }
                    else { Art(url: LiveTV.shared.photo(fixture)) }
                    LinearGradient(colors: [.clear, .black.opacity(0.5)], startPoint: .center, endPoint: .bottom)
                }
            }
            .clipShape(.rect(cornerRadius: 18))
            .contentShape(.rect(cornerRadius: 18))
        }
        .buttonStyle(.plain)
        .accessibilityLabel("\(fixture.title), \(fixture.line(hideScores: hideScores))")
    }

    /** (the score is up between the badges) */
    private var line: String { fixture.line(hideScores: true).replacingOccurrences(of: " · On ", with: " · ") }
}

/** A competition's matches as one card: up to four of them, and the rest a tap away */
struct LeagueCard: View {
    var name: String
    var matches: [Fixture]
    var width: CGFloat
    var hideScores: Bool
    var open: (Fixture) -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            NavigationLink { FixturesPage(name: name, matches: matches) } label: {
                HStack {
                    Text(name).font(.headline).lineLimit(1)
                    Spacer(minLength: 8)
                    if matches.count > 4 {
                        Text("All \(matches.count)").font(.subheadline.weight(.semibold)).foregroundStyle(Dx.muted)
                        Image(systemName: "chevron.right").font(.caption.weight(.bold)).foregroundStyle(Dx.muted)
                    }
                }
                .frame(height: 40)
                .contentShape(.rect)
            }
            .buttonStyle(.plain)
            .allowsHitTesting(matches.count > 4)
            ForEach(matches.prefix(4)) { f in FixtureRow(fixture: f, hideScores: hideScores) { open(f) } }
            Spacer(minLength: 0)
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 8)
        .frame(width: width, height: 56 + 46 * 4)
        .background(Color(white: 0.09), in: .rect(cornerRadius: 18))
    }
}

/** A match on one line: the time (or the score) between the two sides */
struct FixtureRow: View {
    var fixture: Fixture
    var hideScores: Bool
    var open: () -> Void

    var body: some View {
        Button(action: open) {
            Group {
                if let h = fixture.home, let a = fixture.away {
                    HStack(spacing: 8) {
                        Text(h.short ?? h.name).lineLimit(1).minimumScaleFactor(0.8).frame(maxWidth: .infinity, alignment: .trailing)
                        Crest(side: h, size: 26)
                        middle.frame(width: 66)
                        Crest(side: a, size: 26)
                        Text(a.short ?? a.name).lineLimit(1).minimumScaleFactor(0.8).frame(maxWidth: .infinity, alignment: .leading)
                    }
                } else {
                    HStack { Text(fixture.title).lineLimit(1); Spacer(minLength: 8); middle }
                }
            }
            .font(.subheadline.weight(.semibold))
            .frame(height: 46)
            .contentShape(.rect)
        }
        .buttonStyle(.plain)
        .accessibilityLabel("\(fixture.title), \(fixture.line(hideScores: hideScores))")
    }

    @ViewBuilder private var middle: some View {
        let score = fixture.score(hidden: hideScores)?.replacingOccurrences(of: " ", with: "")
        switch fixture.status {
        case .live: Text(score ?? "Live").font(.subheadline.bold().monospacedDigit()).foregroundStyle(Color(red: 1, green: 0.32, blue: 0.29)).lineLimit(1).fixedSize()
        case .final: Text(score ?? "FT").font(.subheadline.bold().monospacedDigit()).lineLimit(1).fixedSize()
        case .upcoming: Text(LiveTV.clock(fixture.start)).font(.footnote.weight(.semibold).monospacedDigit()).foregroundStyle(Dx.muted)
        }
    }
}

/** All of a competition's matches */
private struct FixturesPage: View {
    var name: String
    var matches: [Fixture]
    @State private var shown: Fixture?

    var body: some View {
        ScrollView {
            LazyVGrid(columns: [GridItem(.adaptive(minimum: 320), spacing: 28)], spacing: 0) {
                ForEach(matches) { f in FixtureRow(fixture: f, hideScores: LiveTV.shared.hideScores) { shown = f } }
            }
            .padding(.horizontal, Dx.gutter)
        }
        .screenBackground()
        .navigationTitle(name)
        .navigationBarTitleDisplayMode(.inline)
        .sheet(item: $shown) { MatchSheet(fixture: $0) }
    }
}

/** A match: who's playing, when, where it's on, and Watch or Remind Me */
struct MatchSheet: View {
    var fixture: Fixture
    @Environment(\.dismiss) private var dismiss
    @State private var live = LiveTV.shared

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                Group {
                    if let h = fixture.home, let a = fixture.away {
                        TeamColours(home: h.name, away: a.name).overlay {
                            HStack {
                                Crest(side: h, size: 84).frame(maxWidth: .infinity)
                                if let s = fixture.score(hidden: live.hideScores) { Text(s).font(.largeTitle.bold().monospacedDigit()).fixedSize() }
                                Crest(side: a, size: 84).frame(maxWidth: .infinity)
                            }
                        }
                    } else {
                        Color.clear.overlay { Art(url: live.photo(fixture)) }
                    }
                }
                .frame(height: 170)
                .clipShape(.rect(cornerRadius: 20))
                VStack(alignment: .leading, spacing: 4) {
                    Text(fixture.title).font(.title2.bold())
                    Text([fixture.leagueName, fixture.venue].compactMap { $0 }.filter { !$0.isEmpty }.joined(separator: " · ")).font(.subheadline).foregroundStyle(Dx.muted)
                    Text(fixture.line(hideScores: true)).font(.subheadline.weight(.medium))
                }
                if fixture.status == .live {
                    ForEach(fixture.channels, id: \.id) { c in
                        PrimaryPill(label: fixture.channels.count == 1 ? "Watch Live" : c.name) { dismiss(); live.play(c.id, name: c.name) }
                    }
                    if fixture.channels.isEmpty { Text("It isn't on any of your channels.").font(.subheadline).foregroundStyle(Dx.muted) }
                } else if fixture.status == .upcoming {
                    RemindButton(fixture: fixture)
                }
            }
            .padding(Dx.gutter)
            .padding(.top, 8)
        }
        .presentationDetents([.medium, .large])
        .presentationDragIndicator(.visible)
    }
}

/** Remind Me, or Reminder Set */
struct RemindButton: View {
    var fixture: Fixture
    @State private var reminders = MatchReminders.shared
    @State private var refused = false

    var body: some View {
        let on = reminders.isSet(fixture)
        PrimaryPill(label: on ? "Reminder Set" : "Remind Me", icon: on ? "bell.badge.fill" : "bell.fill") {
            Task { refused = !(await reminders.toggle(fixture)) }
        }
        .alert("Notifications are off for Lumen", isPresented: $refused) {
            Button("OK", role: .cancel) {}
        } message: { Text("Turn them on in Settings, Notifications, Lumen, and Lumen can remind you before a match starts.") }
    }
}
