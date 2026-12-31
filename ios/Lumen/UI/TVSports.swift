import LumosEngine
import SwiftUI

/** A sport's page: "you" is the one it opens on */
enum SportPage: String, CaseIterable {
    case you, football, motorsport, nfl, nba, nhl, mlb, ufc, golf, tennis

    var label: String {
        switch self {
        case .you: "For You"
        case .football: "Football"
        case .motorsport: "Motorsport"
        case .golf: "Golf"
        case .tennis: "Tennis"
        default: rawValue.uppercased()
        }
    }
    var icon: String {
        switch self {
        case .you: "star.fill"
        case .football: "soccerball"
        case .motorsport: "flag.checkered"
        case .nfl: "football.fill"
        case .nba: "basketball.fill"
        case .nhl: "hockey.puck.fill"
        case .mlb: "baseball.fill"
        case .ufc: "figure.martial.arts"
        case .golf: "figure.golf"
        case .tennis: "tennisball.fill"
        }
    }
}

/**
 * Sports, as the TV's: one big picture (what's live, your team's next match, the latest race), the sports as icons, and rows
 * to swipe. For You has something of everything; Motorsport is laid out as a show, its series and weekends as seasons.
 */
struct TVSports: View {
    var heroHeight: CGFloat
    @State private var live = LiveTV.shared
    @State private var replays = RaceReplays.shared
    @AppStorage("tv.sport") private var page = SportPage.you
    @AppStorage("lumen.racePage") private var series = "f1"
    /** The weekend (or month) chosen in Motorsport; the latest until one is */
    @State private var round: String?
    @State private var shown: Fixture?
    @State private var follow = false
    @State private var allDrivers = false
    @Environment(\.horizontalSizeClass) private var sizeClass

    private var wide: Bool { sizeClass == .regular }
    private var matchWidth: CGFloat { wide ? 260 : 226 }
    private var raceWidth: CGFloat { wide ? 310 : 262 }

    var body: some View {
        VStack(alignment: .leading, spacing: 30) {
            VStack(alignment: .leading, spacing: 14) {
                hero
                SportPicker(page: $page)
            }
            switch page {
            case .you: forYou
            case .motorsport: motorsport
            default: sport
            }
        }
        .task { while !Task.isCancelled { await live.loadSports(); try? await Task.sleep(for: .seconds(60)) } }
        .task(id: page == .motorsport ? series : "") { if page == .motorsport { await live.loadRacing(series) } }
        .task(id: page == .motorsport ? series : page == .you ? "you" : "") {
            if page == .motorsport || page == .you { await replays.keepLooking(series) }
        }
        .task(id: "\(page.rawValue):\(live.fixtures.count)") {
            await live.loadPhotos(pool.filter { !$0.sided }.map(\.league) + (page == .motorsport ? ["f1"] : []))
        }
        .sheet(item: $shown) { MatchSheet(fixture: $0) }
        .sheet(isPresented: $follow) { FollowTeamSheet() }
    }

    // MARK: What there is

    /** Everything on this page: today's matches and your teams' */
    private var pool: [Fixture] {
        var seen = Set<String>()
        let mine = live.teams.flatMap { $0.live + $0.upcoming + $0.past }
        return (live.fixtures + mine).filter { seen.insert($0.id).inserted && (page == .you || $0.page == page.rawValue) }
    }
    private func isMine(_ f: Fixture) -> Bool { live.teams.contains { t in f.home?.name == t.name || f.away?.name == t.name } }
    private var liveNow: [Fixture] { pool.filter { $0.status == .live }.sorted { (isMine($0) ? 0 : $0.channels.isEmpty ? 2 : 1, $0.start) < (isMine($1) ? 0 : $1.channels.isEmpty ? 2 : 1, $1.start) } }
    private var coming: [Fixture] { pool.filter { $0.status == .upcoming && $0.start > Date().addingTimeInterval(-3600) }.sorted { $0.start < $1.start } }
    private var results: [Fixture] { pool.filter { $0.status == .final }.sorted { $0.start > $1.start } }
    private var teams: [TeamSchedule] {
        page == .you ? live.teams : live.teams.filter { t in (t.live + t.upcoming + t.past).contains { $0.page == page.rawValue } }
    }
    private var teamSport: Bool { [.football, .nfl, .nba, .nhl, .mlb].contains(page) }

    // MARK: The big picture

    @ViewBuilder private var hero: some View {
        let mine = coming.first(where: isMine)
        if page == .motorsport {
            if let f = live.races[series]?.first(where: \.watchable) { matchHero(f) }
            else if let r = chosenRaces.first(where: \.isRace) ?? chosenRaces.first { raceHero(r) }
            else if let f = live.races[series]?.first(where: { $0.status == .upcoming }) { matchHero(f) }
            else { emptyHero }
        } else if let f = liveNow.first(where: { $0.watchable && isMine($0) }) { matchHero(f) }
        else if page == .you, let on = live.sportNow.first(where: { $0.programme.icon != nil }) ?? live.sportNow.first { channelHero(on.channel, on.programme) }
        else if let f = liveNow.first(where: \.watchable) ?? mine ?? coming.first(where: { !$0.channels.isEmpty }) ?? (page == .you ? nil : coming.first) { matchHero(f) }
        else if page == .you, let r = latest.first { raceHero(r) }
        else if let f = results.first(where: isMine) ?? results.first { matchHero(f) }
        else { emptyHero }
    }

    private func matchHero(_ f: Fixture) -> some View {
        let art: TVArt = if let h = f.home, let a = f.away { .match(h, a) } else { .photo(live.photo(f), spare: nil, tint: .team(f.leagueName)) }
        return TVHero(art: art, kicker: f.leagueName, title: f.title, line: f.line(hideScores: live.hideScores), live: f.status == .live, height: heroHeight) {
            switch f.status {
            case .live where !f.channels.isEmpty: PrimaryPill(label: "Watch Live") { live.play(f.channels[0].id, name: f.channels[0].name) }
            case .upcoming: RemindButton(fixture: f)
            default: PrimaryPill(label: "Match Details", icon: "info.circle.fill") { shown = f }
            }
        }
    }

    private func raceHero(_ r: RaceReplay) -> some View {
        TVHero(art: .photo(r.picture, spare: r.spare, tint: .team(r.seriesName)), kicker: r.seriesName, title: r.name,
               line: [r.session, r.dayText].filter { !$0.isEmpty }.joined(separator: " · "), height: heroHeight) {
            PrimaryPill(label: r.progress > 0 ? "Resume" : "Watch Replay", loading: replays.opening == r.key) { replays.play(r) }
        }
        .contextMenu { if r.progress > 0 { Button { replays.play(r, fromStart: true) } label: { Label("Start from the Beginning", systemImage: "arrow.counterclockwise") } } }
    }

    private func channelHero(_ c: LiveChannel, _ p: Programme) -> some View {
        TVHero(art: p.icon.map { .photo($0, spare: nil, tint: .channel(c.name)) } ?? .channel(name: c.name, logo: live.guideLogos[c.id] ?? c.logo),
               kicker: c.name, title: p.title, line: "On now until \(LiveTV.clock(p.end))", live: true, height: heroHeight) {
            PrimaryPill(label: "Watch Live") { live.play(c.id, name: c.name) }
        }
    }

    private var emptyHero: some View {
        let waiting = live.sportsState == .loading || (page == .motorsport && replays.looking)
        let photo = page == .motorsport ? live.leaguePhotos["f1"]?.first : nil
        return TVHero(art: photo.map { .photo($0, spare: nil, tint: .black) } ?? .symbol(page.icon), kicker: page.label, title: waiting ? "Looking…" : "Nothing on right now",
                      line: waiting ? "" : "What's next shows here as soon as there's something to watch.", height: heroHeight) { EmptyView() }
    }

    // MARK: For You

    /** Those started, then the newest race of each series, then the ones before them: eight in all */
    private var latest: [RaceReplay] {
        let first = RaceReplays.pages.compactMap { p in replays.races.first { $0.page == p.0 && $0.isRace } }
        let started = replays.races.filter { $0.progress > 0 }
        var out = started
        for r in first + replays.races.filter(\.isRace) where !out.contains(r) { out.append(r) }
        return Array(out.prefix(8))
    }

    @ViewBuilder private var forYou: some View {
        yourTeams
        if !liveNow.isEmpty { matches("Live Now", liveNow) }
        if !latest.isEmpty { races("Latest Replays", latest, series: true) }
        today("On Today", live.fixtures)
    }

    // MARK: A sport

    @ViewBuilder private var sport: some View {
        if teamSport { yourTeams }
        let on = liveNow.filter { !isMine($0) }
        if !on.isEmpty { matches("Live Now", on) }
        if page == .football {
            today("Today's Matches", live.fixtures.filter { $0.page == page.rawValue })
        } else {
            let next = coming.filter { !teamSport || !isMine($0) }
            if !next.isEmpty { matches("Coming Up", Array(next.prefix(16))) }
        }
        if !results.isEmpty && page != .football || results.contains(where: isMine) {
            matches("Results", Array((page == .football ? results.filter(isMine) : results).prefix(16)))
        }
    }

    // MARK: Motorsport

    private var seriesRaces: [RaceReplay] { replays.races.filter { $0.page == series } }
    private var rounds: [String] { seriesRaces.reduce(into: []) { if !$0.contains($1.tab) { $0.append($1.tab) } } }
    private var chosenRound: String { round.flatMap { rounds.contains($0) ? $0 : nil } ?? rounds.first ?? "" }
    private var chosenRaces: [RaceReplay] { seriesRaces.filter { $0.tab == chosenRound } }

    @ViewBuilder private var motorsport: some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack {
                choice(RaceReplays.pages.first { $0.0 == series }?.1 ?? "", large: true, options: RaceReplays.pages.map(\.1), chosen: RaceReplays.pages.first { $0.0 == series }?.1) { name in
                    if let p = RaceReplays.pages.first(where: { $0.1 == name }) { withAnimation(.smooth) { series = p.0; round = nil } }
                }
                Spacer(minLength: 12)
                if rounds.count > 1 { choice(chosenRound, large: false, options: rounds, chosen: chosenRound) { r in withAnimation(.smooth) { round = r } } }
            }
            .padding(.horizontal, Dx.gutter)
            if chosenRaces.isEmpty {
                Text(replays.looking ? "Looking for replays…" : "No replays to watch just now.").font(.subheadline).foregroundStyle(Dx.muted).padding(.horizontal, Dx.gutter)
            } else {
                raceRow(chosenRaces, series: false).id(series + chosenRound)
            }
        }
        let next = (live.races[series] ?? []).filter { $0.status != .final }
        if !next.isEmpty { matches("Coming Up", next) }
        let drivers = live.drivers[series] ?? [], teams = live.constructors[series] ?? []
        if !drivers.isEmpty {
            if wide && !teams.isEmpty {
                HStack(alignment: .top, spacing: 24) { table("Drivers", drivers); table("Constructors", teams) }.padding(.horizontal, Dx.gutter)
            } else {
                table("Drivers", drivers).padding(.horizontal, Dx.gutter)
                if allDrivers && !teams.isEmpty { table("Constructors", teams).padding(.horizontal, Dx.gutter) }
            }
        }
    }

    /** "Formula 1 ⌄": the choice as a heading, the others in its menu */
    private func choice(_ title: String, large: Bool, options: [String], chosen: String?, pick: @escaping (String) -> Void) -> some View {
        Menu {
            ForEach(options, id: \.self) { o in
                Button { pick(o) } label: { if o == chosen { Label(o, systemImage: "checkmark") } else { Text(o) } }
            }
        } label: {
            HStack(spacing: 5) {
                Text(title).font(large ? .title2.bold() : .headline).lineLimit(1)
                Image(systemName: "chevron.down").font((large ? Font.subheadline : .caption).weight(.bold))
            }
            .foregroundStyle(large ? .white : .white.opacity(0.72))
            .frame(minHeight: 44)
            .contentShape(.rect)
        }
        .buttonStyle(.plain)
    }

    private func table(_ title: String, _ rows: [LiveTV.Standing]) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack {
                Text(title).font(.title2.bold())
                Spacer()
                if rows.count > 5 {
                    Button(allDrivers ? "Show Less" : "Show All") { withAnimation(.smooth) { allDrivers.toggle() } }
                        .font(.subheadline.weight(.semibold)).foregroundStyle(Dx.muted).buttonStyle(.plain).frame(minHeight: 32)
                }
            }
            VStack(spacing: 0) {
                let list = allDrivers ? rows : Array(rows.prefix(5))
                ForEach(list) { r in
                    HStack(spacing: 12) {
                        Text(r.rank).foregroundStyle(Dx.muted).monospacedDigit().frame(width: 24, alignment: .leading)
                        if series == "f1" { Capsule().fill(Color(argb: LivePages.shared.racingColour(team: r.team))).frame(width: 4, height: 24) }
                        Text(r.name).lineLimit(1)
                        Spacer(minLength: 8)
                        Text(r.points).monospacedDigit()
                    }
                    .font(.body.weight(.semibold))
                    .frame(height: 46)
                    if r.id != list.last?.id { Divider().opacity(0.4) }
                }
            }
            .padding(.horizontal, 16).padding(.vertical, 4)
            .background(Color(white: 0.09), in: .rect(cornerRadius: 18))
        }
        .frame(maxWidth: 720)
    }

    // MARK: Rows

    @ViewBuilder private var yourTeams: some View {
        TVShelf(title: "Your Teams", trailing: {
            Button { follow = true } label: { Label(teams.isEmpty ? "Add Teams" : "Add", systemImage: "plus").font(.subheadline.weight(.semibold)).foregroundStyle(Dx.muted).frame(minHeight: 32) }.buttonStyle(.plain)
        }) {
            if teams.isEmpty {
                Text(live.sportsState == .loading ? "Finding your teams…" : "Add your teams, and their next matches show here.").font(.subheadline).foregroundStyle(Dx.muted)
            }
            ForEach(teams) { t in
                Group {
                    if let f = t.live.first ?? t.upcoming.first ?? t.past.last {
                        MatchCard(fixture: f, width: matchWidth, hideScores: live.hideScores) { open(f) }
                    } else {
                        VStack(alignment: .leading) {
                            Art(url: t.logo, contentMode: .fit).frame(width: 58, height: 58)
                            Spacer()
                            Text(t.name).font(.subheadline.weight(.bold)); Text("No matches coming up").font(.caption).foregroundStyle(.white.opacity(0.8))
                        }
                        .padding(14).frame(width: matchWidth, height: matchWidth * 0.65, alignment: .topLeading)
                        .background(Color.team(t.name), in: .rect(cornerRadius: 18))
                    }
                }
                .contextMenu { Button(role: .destructive) { Task { await live.toggleTeam(t.team) } } label: { Label("Stop Following \(t.name)", systemImage: "minus.circle") } }
            }
        }
    }

    private func matches(_ title: String, _ list: [Fixture]) -> some View {
        TVShelf(title: title) { ForEach(list) { f in MatchCard(fixture: f, width: matchWidth, hideScores: live.hideScores) { open(f) } } }
    }

    private func races(_ title: String, _ list: [RaceReplay], series: Bool) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(title).font(.title2.bold()).padding(.horizontal, Dx.gutter)
            raceRow(list, series: series)
        }
    }

    private func raceRow(_ list: [RaceReplay], series: Bool) -> some View {
        ScrollView(.horizontal) {
            LazyHStack(alignment: .top, spacing: 14) {
                ForEach(list) { r in
                    Button { replays.play(r) } label: { RaceCard(race: r, width: raceWidth, busy: replays.opening == r.key, showsSeries: series) }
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
        .scrollTargetBehavior(.viewAligned(limitBehavior: .never))
        .scrollIndicators(.hidden)
    }

    /** Today's matches, a card for each competition: yours first, then those that are on your channels */
    @ViewBuilder private func today(_ title: String, _ list: [Fixture]) -> some View {
        let day = list.filter { Calendar.current.isDateInToday($0.start) || $0.status == .live }
        let names = day.reduce(into: [String]()) { let n = $1.leagueName; if !n.isEmpty, !$0.contains(n) { $0.append(n) } }
        let groups = names.map { n in (n, day.filter { $0.leagueName == n }) }
            .sorted { a, b in rank(a.1) < rank(b.1) }
        if !groups.isEmpty {
            TVShelf(title: title) {
                ForEach(groups, id: \.0) { name, list in LeagueCard(name: name, matches: list, width: wide ? 360 : 318, hideScores: live.hideScores, open: open) }
            }
        }
    }
    private func rank(_ list: [Fixture]) -> Int { list.contains(where: isMine) ? 0 : list.contains { !$0.channels.isEmpty } ? 1 : 2 }

    /** Plays it when it's on here, else says more about it */
    private func open(_ f: Fixture) {
        if f.watchable, f.channels.count == 1 { live.play(f.channels[0].id, name: f.channels[0].name) } else { shown = f }
    }
}

/** The sports as icons, the chosen one opened out to its name */
private struct SportPicker: View {
    @Binding var page: SportPage

    var body: some View {
        ScrollViewReader { reader in
            ScrollView(.horizontal) {
                HStack(spacing: 8) {
                    ForEach(SportPage.allCases, id: \.self) { p in
                        let on = p == page
                        Button { withAnimation(.snappy) { page = p } } label: {
                            HStack(spacing: 7) {
                                Image(systemName: p.icon).font(.system(size: 17, weight: .semibold))
                                if on { Text(p.label).font(.subheadline.weight(.semibold)).fixedSize() }
                            }
                            .padding(.horizontal, on ? 16 : 0)
                            .frame(minWidth: 44, minHeight: 44)
                            .foregroundStyle(on ? .black : .white)
                            .background(on ? .white : .white.opacity(0.12), in: .capsule)
                            .contentShape(.capsule)
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel(p.label)
                        .accessibilityAddTraits(on ? .isSelected : [])
                        .id(p)
                    }
                }
                .padding(.horizontal, Dx.gutter)
            }
            .scrollIndicators(.hidden)
            .onChange(of: page) { _, now in withAnimation(.smooth) { reader.scrollTo(now, anchor: .center) } }
            .onAppear { reader.scrollTo(page, anchor: .center) }
        }
        .sensoryFeedback(.selection, trigger: page)
    }
}
