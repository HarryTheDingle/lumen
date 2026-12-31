import Foundation
import LumosEngine

/** A programme in the guide (the engine's EpgProgramme) */
struct Programme: Identifiable, Hashable {
    var id: String
    var channelId: String
    var title: String
    var subtitle: String?
    var description: String?
    var category: String?
    var start: Date
    var end: Date
    var icon: URL?
    var sport: Bool

    init?(_ o: JSON?) {
        guard let o, let id = o.text("id") else { return nil }
        self.id = id
        channelId = o.string("channelId")
        title = o.string("title")
        subtitle = o.text("subtitle")
        description = o.text("description")
        category = o.text("category")
        start = Date(timeIntervalSince1970: o.double("startMs") / 1000)
        end = Date(timeIntervalSince1970: o.double("endMs") / 1000)
        icon = o.text("iconUrl").flatMap(URL.init(string:))
        sport = o.bool("isLiveSport")
    }

    func isOn(at date: Date = Date()) -> Bool { date >= start && date < end }
    func progress(at date: Date = Date()) -> Double {
        let length = end.timeIntervalSince(start)
        return length > 0 ? min(max(date.timeIntervalSince(start) / length, 0), 1) : 0
    }
    /** "21:00 – 22:30" (24-hour, as everywhere in Live TV) */
    var times: String { "\(LiveTV.clock(start)) – \(LiveTV.clock(end))" }
    var minutesLeft: Int { max(Int(end.timeIntervalSinceNow / 60 + 0.99), 0) }
}

/** A channel from the profile's providers */
struct LiveChannel: Identifiable, Hashable {
    var id: String
    var name: String
    var number: Int?
    var group: String
    var logo: URL?
    var catchupDays: Int
    var favourite: Bool
    var now: Programme?
    var next: Programme?

    init?(_ o: JSON?) {
        guard let o, let id = o.text("id") else { return nil }
        self.id = id
        name = o.string("name")
        number = o.isNull("number") ? nil : o.int("number")
        group = o.string("category")
        logo = o.text("logo").flatMap(URL.init(string:))
        catchupDays = o.int("catchupDays")
        favourite = o.bool("favourite")
        now = Programme(o.object("now"))
        next = Programme(o.object("next"))
    }
}

/** A channel in the guide (the UK guide's own list), linked to a provider's channel when one has it */
struct GuideRow: Identifiable, Hashable {
    var id: String
    var name: String
    var number: Int?
    var logo: URL?
    var channelId: String?
    var favourite: Bool
    var quality: String?
    var catchup: Bool
    var catchupDays: Int
    var programmes: [Programme]

    init?(_ o: JSON) {
        guard let id = o.text("id") else { return nil }
        self.id = id
        name = o.string("name")
        number = o.isNull("number") ? nil : o.int("number")
        logo = o.text("logo").flatMap(URL.init(string:))
        channelId = o.bool("playable") ? o.text("channelId") : nil
        favourite = o.bool("favourite")
        quality = o.text("quality")
        catchup = o.bool("catchup")
        catchupDays = o.int("catchupDays")
        programmes = o.objects("programmes").compactMap(Programme.init)
    }

    func on(at date: Date) -> Programme? { programmes.first { $0.isOn(at: date) } }
    func after(_ p: Programme?) -> Programme? {
        guard let p else { return nil }
        // (the next that's something else: off-air filler repeats itself all night)
        return programmes.first { $0.start >= p.end && $0.title != p.title }
    }
}

/** A match or race (the engine's SportsFixture), with the channels here that show it */
struct Fixture: Identifiable, Hashable {
    struct Side: Hashable {
        var name: String
        var short: String?
        var logo: URL?
        var score: String?
        var winner: Bool
        init?(_ o: JSON?) {
            guard let o, let name = o.text("name") else { return nil }
            self.name = name
            short = o.text("shortName") ?? o.text("abbreviation")
            logo = o.text("logoUrl").flatMap(URL.init(string:))
            score = o.text("score")
            winner = o.bool("winner")
        }
    }
    struct Channel: Hashable { var id: String; var name: String; var logo: URL? }
    enum Status: String { case upcoming = "UPCOMING", live = "LIVE", final = "FINAL" }

    var id: String
    var sport: String
    var league: String
    var leagueName: String
    var name: String
    var start: Date
    var status: Status
    var detail: String?
    var clock: String?
    var venue: String?
    var home: Side?
    var away: Side?
    var broadcasts: [String]
    var ukChannel: String?
    var channels: [Channel]
    /** The sport's page it belongs on (the engine's LivePages.sportOf) */
    var page: String

    init?(_ o: JSON) {
        guard let id = o.text("id") else { return nil }
        self.id = id
        page = o.string("page")
        sport = o.string("sport")
        league = o.string("league")
        leagueName = o.string("leagueName")
        name = o.string("name")
        start = Date(timeIntervalSince1970: o.double("startMs") / 1000)
        status = Status(rawValue: o.string("status")) ?? .upcoming
        detail = o.text("statusDetail")
        clock = o.text("clock")
        venue = o.text("venue")
        home = Side(o.object("home"))
        away = Side(o.object("away"))
        broadcasts = o.strings("broadcasts")
        ukChannel = o.text("ukChannelName")
        channels = o.objects("channels").compactMap { c in c.text("id").map { Channel(id: $0, name: c.string("name"), logo: c.text("logo").flatMap(URL.init(string:))) } }
    }

    /** Where it's on, in words: "On Sky Sports Main Event" */
    var whereText: String? {
        if status == .final { return nil }  // a finished match isn't on anywhere
        if let c = channels.first { return "On \(c.name)" }
        if let uk = ukChannel { return "On \(uk)" }
        return broadcasts.first.map { "On \($0)" }
    }
}

/** A team the profile follows, with its matches */
struct TeamSchedule: Identifiable {
    var team: JSON
    var name: String { team.string("name") }
    var logo: URL? { team.text("logoUrl").flatMap(URL.init(string:)) }
    var league: String { team.string("leagueName") }
    var id: String { team.string("league") + ":" + team.string("teamId") }
    var live: [Fixture]
    var past: [Fixture]
    var upcoming: [Fixture]
}

/**
 * Live TV on the phone: the account's IPTV providers (added here or on the TV, synced), the UK guide, and Sports, through the
 * engine's PhoneLive (the TV's LiveTvStore, in the shared engine). Playing a channel takes its best stream, falls over to
 * the next when one won't play, and tells the other devices this one is watching (a one-connection line can't be shared).
 */
@MainActor @Observable
final class LiveTV {
    static let shared = LiveTV()

    @ObservationIgnored private weak var stremio: Stremio?
    private var core: Lumos? { stremio?.page.core }

    var state = Load.none
    var error: String?
    var hasSources = false
    var channelCount = 0
    var favourites: [LiveChannel] = []
    var recents: [LiveChannel] = []
    var sportNow: [(channel: LiveChannel, programme: Programme)] = []
    var groups: [(name: String, count: Int)] = []
    var guide: [GuideRow] = []
    /** The guide's own logos by channel (Sky's white marks, made for a coloured tile) */
    private(set) var guideLogos: [String: URL] = [:]
    /** The guide's time window (it's asked again when the chosen time leaves it) */
    @ObservationIgnored private var guideWindow: ClosedRange<Date>?
    /** What's playing: the channel, its name and the stream tried (failing over counts up) */
    @ObservationIgnored private var playing: (channel: String, name: String, attempt: Int, sourceId: String, catchup: (Date, Date)?)?
    @ObservationIgnored private var heartbeat: Task<Void, Never>?

    var playingChannel: String? { playing?.channel }

    nonisolated static func now() -> Int64 { Int64(Date().timeIntervalSince1970 * 1000) }
    nonisolated static func ms(_ d: Date) -> Int64 { Int64(d.timeIntervalSince1970 * 1000) }
    /** "21:05": 24-hour, as everywhere in Live TV */
    nonisolated static func clock(_ d: Date) -> String {
        let c = Calendar.current.dateComponents([.hour, .minute], from: d)
        return String(format: "%02d:%02d", c.hour ?? 0, c.minute ?? 0)
    }

    func attach(_ stremio: Stremio) { self.stremio = stremio; RaceReplays.shared.attach(stremio) }

    /** Whether this profile has Live TV (a provider switched on): the TV tab says how to add one when not */
    func checkSources() { hasSources = core?.phoneLive.hasSources() ?? false }

    // MARK: Providers (the account's, synced: added, switched off and removed here or on the TV)

    struct Provider: Identifiable, Hashable {
        let id: String, name: String, type: String, enabled: Bool, detail: String
    }
    var providers: [Provider] = []

    func loadProviders() {
        guard let core else { return }
        providers = ((Json.decode(core.phoneLive.sources()) as? [Any]) ?? []).compactMap { $0 as? JSON }.map {
            Provider(id: $0.string("id"), name: $0.string("name"), type: $0.string("type"), enabled: $0.bool("enabled"), detail: $0.string("detail"))
        }
    }

    /** The form's fields from a pasted login message (only those it has) */
    func readPaste(_ text: String) -> [String: String] {
        guard let core else { return [:] }
        return (Json.decode(core.phoneLive.readPaste(text: text)) as? [String: Any] ?? [:]).compactMapValues { $0 as? String }
    }

    func formReady(_ fields: [String: String]) -> Bool { core?.phoneLive.formReady(fieldsJson: Json.encode(fields)) ?? false }

    /** Nil when it's added, else what's wrong */
    func addProvider(_ fields: [String: String]) async -> String? {
        guard let core else { return "Lumen isn't ready yet." }
        do {
            if let problem = try await core.phoneLive.addSource(fieldsJson: Json.encode(fields), nowMs: Self.now()) { return problem }
        } catch { return "Couldn't add it. Check you're online." }
        await afterProvidersChanged()
        return nil
    }

    func setProvider(_ id: String, on: Bool) async {
        guard let core else { return }
        try? await core.phoneLive.setSourceEnabled(id: id, on: on, nowMs: Self.now())
        await afterProvidersChanged()
    }

    func removeProvider(_ id: String) async {
        guard let core else { return }
        try? await core.phoneLive.removeSource(id: id, nowMs: Self.now())
        await afterProvidersChanged()
    }

    private func afterProvidersChanged() async {
        stremio?.page.save()
        loadProviders()
        // (the channels again in the background: a provider's whole playlist can take a while, and the sheet needn't wait)
        Task { await load(force: true) }
    }

    /** The channels and the guide (again only when stale, unless [force]) */
    func load(force: Bool = false) async {
        guard let core else { return }
        checkSources()
        // (none here yet: maybe added on another device since the last sync)
        if !hasSources { _ = try? await core.syncNow(); checkSources(); loadProviders() }
        guard hasSources else { channelCount = 0; favourites = []; recents = []; sportNow = []; groups = []; guide = []; state = .ready; return }
        if state != .ready { state = .loading }
        error = nil
        let answer = try? await core.phoneLive.load(nowMs: Self.now(), force: force)
        let o = answer.flatMap { Json.decode($0) as? JSON } ?? [:]
        channelCount = o.int("channels")
        error = o.text("error") ?? (answer == nil ? "Couldn't reach your Live TV providers. Check your connection." : nil)
        refreshLists()
        guideWindow = nil
        await loadGuide(around: Date())
        state = channelCount > 0 ? .ready : (error == nil ? .ready : .failed)
    }

    /** Favourites, recently watched, sport on now, the channel groups */
    func refreshLists() {
        guard let core, let o = Json.decode(core.phoneLive.overview(nowMs: Self.now())) as? JSON else { return }
        favourites = o.objects("favourites").compactMap(LiveChannel.init)
        recents = o.objects("recents").compactMap(LiveChannel.init)
        sportNow = o.objects("sportNow").compactMap { p in
            guard let c = LiveChannel(p.object("channel")), let prog = Programme(p.object("programme")) else { return nil }
            return (c, prog)
        }
        groups = o.objects("groups").map { ($0.string("name"), $0.int("count")) }
    }

    /** The guide from an hour before [date] to six hours after (asked again only when [date] leaves what's loaded) */
    func loadGuide(around date: Date) async {
        if let w = guideWindow, w.contains(date), w.contains(date.addingTimeInterval(3 * 3600)) { return }
        guard let core else { return }
        let from = date.addingTimeInterval(-3600), to = date.addingTimeInterval(8 * 3600)
        let text = core.phoneLive.guide(nowMs: Self.now(), fromMs: Self.ms(from), toMs: Self.ms(to), sports: false)
        guide = (Json.decode(text) as? [Any])?.compactMap { ($0 as? JSON).flatMap(GuideRow.init) } ?? []
        guideLogos = guide.reduce(into: [:]) { if let id = $1.channelId, let logo = $1.logo, $0[id] == nil { $0[id] = logo } }
        guideWindow = from...to
    }

    /** The guide's rows from [from] to [to], for the grid: the channels here to watch, or all of them when none is */
    func rows(from: Date, to: Date) -> [GuideRow] {
        guard let core else { return [] }
        let all = (Json.decode(core.phoneLive.guide(nowMs: Self.now(), fromMs: Self.ms(from), toMs: Self.ms(to), sports: false)) as? [Any])?
            .compactMap { ($0 as? JSON).flatMap(GuideRow.init) } ?? []
        let mine = all.filter { $0.channelId != nil }
        return mine.isEmpty ? all : mine
    }

    /** The day's guide when it isn't here yet (days gone by, for catch-up, and later in the week) */
    func loadDay(from: Date, to: Date) async {
        guard let core, (try? await core.phoneLive.fetchDay(fromMs: Self.ms(from), toMs: Self.ms(to)))?.boolValue == true else { return }
        core.phoneLive.addDay()
    }

    /** Pictures found for programmes whose guide has none, by programme */
    private(set) var backdrops: [String: URL] = [:]

    func findBackdrop(_ p: Programme) async {
        guard let core, p.icon == nil, !p.sport, backdrops[p.id] == nil else { return }
        let found = try? await core.enrichEpgProgramme(title: p.title, channelId: p.channelId, category: p.category, description: p.description, imdb: false)
        if let url = found?.backdrop.flatMap(URL.init(string:)) { backdrops[p.id] = url }
    }

    func channels(in group: String) -> [LiveChannel] {
        guard let core else { return [] }
        return (Json.decode(core.phoneLive.channels(group: group, nowMs: Self.now())) as? [Any])?.compactMap { LiveChannel($0 as? JSON) } ?? []
    }

    func channel(_ id: String) -> LiveChannel? {
        guard let text = core?.phoneLive.channelInfo(channelId: id, nowMs: Self.now()) else { return nil }
        return LiveChannel(Json.decode(text) as? JSON)
    }

    /** A channel's programmes from [from] to [to] (its schedule page) */
    func programmes(_ channel: String, from: Date, to: Date) -> [Programme] {
        guard let core else { return [] }
        return (Json.decode(core.phoneLive.programmes(channelId: channel, fromMs: Self.ms(from), toMs: Self.ms(to))) as? [Any])?.compactMap { Programme($0 as? JSON) } ?? []
    }

    struct SearchResults {
        var channels: [LiveChannel] = []
        var onNow: [(LiveChannel, Programme)] = []
        var upcoming: [(LiveChannel, Programme)] = []
        var isEmpty: Bool { channels.isEmpty && onNow.isEmpty && upcoming.isEmpty }
    }

    func search(_ q: String) -> SearchResults {
        guard let core, let o = Json.decode(core.phoneLive.search(query: q, nowMs: Self.now())) as? JSON else { return SearchResults() }
        func pairs(_ key: String) -> [(LiveChannel, Programme)] {
            o.objects(key).compactMap { p in
                guard let c = LiveChannel(p.object("channel")), let prog = Programme(p.object("programme")) else { return nil }
                return (c, prog)
            }
        }
        return SearchResults(channels: o.objects("channels").compactMap(LiveChannel.init), onNow: pairs("onNow"), upcoming: pairs("upcoming"))
    }

    @discardableResult
    func toggleFavourite(_ channel: String) -> Bool {
        guard let core else { return false }
        let on = core.phoneLive.toggleFavourite(channelId: channel, nowMs: Self.now())
        refreshLists()
        if let i = guide.firstIndex(where: { $0.channelId == channel }) { guide[i].favourite = on }
        Task { _ = try? await core.syncNow() }
        return on
    }

    // MARK: - Playing

    /** Someone else is on the provider: asked before playing over them */
    var conflict: (channel: String, name: String, text: String, catchup: (Date, Date)?)?

    /**
     * Plays a channel live, or [programme] from catch-up when it's over. [anyway]: after the viewer said Watch Anyway to
     * someone else being on the provider. [fromStart]: what's on now, from its beginning
     */
    func play(_ channel: String, name: String, programme: Programme? = nil, fromStart: Bool = false, anyway: Bool = false) {
        let catchup = programme.flatMap { $0.end < Date() || fromStart ? ($0.start, $0.end) : nil }
        catchupTitle = catchup == nil ? nil : programme?.title
        playing = (channel, name, 0, "", catchup)
        Task { await tune(anyway: anyway) }
    }
    /** The programme being caught up on */
    @ObservationIgnored private var catchupTitle: String?

    /** Watch Anyway: the same channel, or the same programme from catch-up */
    func playOver(_ c: (channel: String, name: String, text: String, catchup: (Date, Date)?)) {
        playing = (c.channel, c.name, 0, "", c.catchup)
        Task { await tune(anyway: true) }
    }

    private func tune(anyway: Bool = false) async {
        guard let core, let stremio, let p = playing else { return }
        let from = p.catchup.map { Self.ms($0.0) } ?? 0, to = p.catchup.map { Self.ms($0.1) } ?? 0
        if p.attempt == 0 { stremio.show(p.catchup == nil ? "Loading \(p.name)" : "Loading from catch-up") }
        guard let text = try? await core.phoneLive.play(channelId: p.channel, attempt: Int32(p.attempt), nowMs: Self.now(), startMs: from, endMs: to, anyway: anyway),
              let o = Json.decode(text) as? JSON else {
            playing = nil
            PlayerHost.hide()
            stremio.show(p.attempt == 0 ? "None of your providers has \(p.name) right now." : "\(p.name) wouldn't play on any of your providers.")
            return
        }
        if let busy = o.text("conflict") {
            conflict = (p.channel, p.name, busy, p.catchup)
            playing = nil
            return
        }
        playing?.sourceId = o.string("sourceId")
        let now = channel(p.channel)?.now
        var payload: JSON = [
            "live": p.channel,
            "url": o.string("url"),
            "headers": o.object("headers") ?? [:],
            "title": p.catchup == nil ? p.name : (catchupTitle ?? p.name),
            "subtitle": p.catchup == nil ? (now.map { "\($0.title) · \($0.times)" } ?? "Live") : p.name,
            "streamId": o.string("streamId"),
        ]
        if let logo = o.text("logo") { payload["poster"] = logo }
        // (for the player's rewind: what's on, and whether the channel keeps catch-up)
        let ch = channel(p.channel)
        if let times = p.catchup ?? ch?.now.map({ ($0.start, $0.end) }) {
            payload["programmeStart"] = Double(Self.ms(times.0))
            payload["programmeEnd"] = Double(Self.ms(times.1))
        }
        payload["catchupChannel"] = (ch?.catchupDays ?? 0) > 0
        if let c = p.catchup { payload["catchupFrom"] = Double(Self.ms(c.0)) }
        if p.attempt > 0 { stremio.show("Trying another stream (\(p.attempt + 1) of \(o.int("total")))") }
        Log.note("live: \(p.name) stream \(p.attempt + 1)/\(o.int("total")) \(o.string("quality")) · \(o.string("source"))")
        stremio.play(live: payload)
        core.phoneLive.recordRecent(channelId: p.channel, nowMs: Self.now())
        let source = o.string("sourceId")
        Task { try? await core.phoneLive.presence(action: "start", sourceId: source, channelName: p.name) }
        heartbeat?.cancel()
        heartbeat = Task { [weak self] in
            while !Task.isCancelled {
                try? await Task.sleep(for: .seconds(60))
                guard !Task.isCancelled, let self, let p = self.playing else { return }
                try? await self.core?.phoneLive.presence(action: "heartbeat", sourceId: p.sourceId, channelName: p.name)
            }
        }
    }

    /**
     * The channel playing, from another point in the same player: what's on now from [at] (catch-up; its start when
     * nil), as the TV's left button and the phone's live bar do.
     */
    func rewind(to at: Date? = nil) {
        guard let p = playing, let ch = channel(p.channel), ch.catchupDays > 0, let prog = ch.now else { return }
        let from = min(max(at ?? prog.start, prog.start), Date())
        Task { await retune(p.channel, catchup: (from, prog.end), programme: (prog.start, prog.end)) }
    }

    /** Back to live, in the same player */
    func goLive() {
        guard let p = playing else { return }
        Task { await retune(p.channel, catchup: nil, programme: channel(p.channel)?.now.map { ($0.start, $0.end) }) }
    }

    private func retune(_ channelId: String, catchup: (Date, Date)?, programme: (start: Date, end: Date)?) async {
        guard let core, let stremio, playing?.channel == channelId else { return }
        let from = catchup.map { Self.ms($0.0) } ?? 0, to = catchup.map { Self.ms($0.1) } ?? 0
        guard let text = try? await core.phoneLive.play(channelId: channelId, attempt: 0, nowMs: Self.now(), startMs: from, endMs: to, anyway: true),
              let o = Json.decode(text) as? JSON, o.text("conflict") == nil, let url = o.text("url") else {
            stremio.show(catchup == nil ? "Live wouldn't play" : "Catch-up isn't there for this")
            return
        }
        playing?.catchup = catchup
        let headers = (o.object("headers") ?? [:]).compactMapValues { $0 as? String }
        stremio.playback?.retune(url: url, headers: headers, from: catchup?.0, programme: programme)
    }

    /** The player closed: on to the next stream if this one failed, else the provider is let go */
    func closed(channel: String, failed: Bool, stremio: Stremio) {
        guard let p = playing, p.channel == channel else { PlayerHost.hide(); return }
        heartbeat?.cancel()
        let source = p.sourceId
        Task { try? await core?.phoneLive.presence(action: "stop", sourceId: source, channelName: nil) }
        if failed, p.attempt < 4 {
            playing?.attempt += 1
            Task { await tune(anyway: true) }
            return
        }
        playing = nil
        if failed {
            PlayerHost.hide()
            stremio.show("\(p.name) stopped playing.")
        }
        refreshLists()
    }

    // MARK: - Sports

    var fixtures: [Fixture] = []
    var teams: [TeamSchedule] = []
    var sportsState = Load.none
    var hideScores = false

    func loadSports() async {
        guard let core else { return }
        if sportsState != .ready { sportsState = .loading }
        hideScores = core.phoneLive.hideScores()
        async let f = try? core.phoneLive.fixtures(sport: nil, date: nil, nowMs: Self.now())
        async let t = try? core.phoneLive.myTeams(nowMs: Self.now())
        let (fText, tText) = await (f, t)
        fixtures = (fText.flatMap { Json.decode($0) as? [Any] } ?? []).compactMap { ($0 as? JSON).flatMap(Fixture.init) }
            .sorted { ($0.status == .live ? 0 : 1, $0.start) < ($1.status == .live ? 0 : 1, $1.start) }
        teams = (tText.flatMap { Json.decode($0) as? [Any] } ?? []).compactMap { $0 as? JSON }.map { g in
            TeamSchedule(team: g.object("team") ?? [:],
                         live: g.objects("live").compactMap(Fixture.init),
                         past: g.objects("past").compactMap(Fixture.init),
                         upcoming: g.objects("upcoming").compactMap(Fixture.init))
        }
        sportsState = .ready
    }

    /** Competitions' own photos, by league (its fan art: a race, a fight), for matches with no two sides to show */
    private(set) var leaguePhotos: [String: [URL]] = [:]

    func photo(_ f: Fixture) -> URL? {
        guard let list = leaguePhotos[f.league], !list.isEmpty else { return nil }
        return list[abs(f.name.unicodeScalars.reduce(0) { $0 &+ Int($1.value) }) % list.count]
    }

    func loadPhotos(_ leagues: [String]) async {
        let want = Set(leagues).filter { leaguePhotos[$0] == nil }.compactMap { l in LivePages.shared.leagueArt(league: l).map { (l, $0) } }
        guard let core, !want.isEmpty, let text = try? await core.sportsArt(teams: want.map(\.1)), let all = (Json.decode(text) as? JSON)?.object("teams") else { return }
        for (league, key) in want {
            if let found = all.object(key)?.strings("fanart").compactMap(URL.init(string:)), !found.isEmpty { leaguePhotos[league] = found }
        }
    }

    // MARK: Racing (a series' calendar and its championship)

    struct Standing: Identifiable { var rank: String, name: String, points: String, team: String; var id: String { name } }
    /** A racing series, by its replays page: ESPN's names for it */
    static let racingCodes = ["f1": ("f1", "f1"), "indycar": ("indycar", "irl"), "nascar": ("nascar", "nascar-premier")]
    private(set) var races: [String: [Fixture]] = [:]
    private(set) var drivers: [String: [Standing]] = [:]
    private(set) var constructors: [String: [Standing]] = [:]

    func loadRacing(_ page: String) async {
        guard let core, let (sport, code) = Self.racingCodes[page] else { return }
        async let f = try? core.phoneLive.fixtures(sport: sport, date: nil, nowMs: Self.now())
        async let s = try? core.f1Standings(series: code)
        let (fText, sText) = await (f, s)
        if let list = fText.flatMap({ Json.decode($0) as? [Any] }) {
            races[page] = list.compactMap { ($0 as? JSON).flatMap(Fixture.init) }.filter { $0.league.lowercased() == code }.sorted { $0.start < $1.start }
        }
        if let o = sText.flatMap({ Json.decode($0) as? JSON }) {
            func rows(_ key: String) -> [Standing] {
                o.objects(key).map { r in
                    let name = r.string("name")
                    return Standing(rank: r.string("rank"), name: name, points: r.string("points"), team: key == "drivers" ? (page == "f1" ? LivePages.shared.driverTeam(driver: name) : "") : name)
                }
            }
            drivers[page] = rows("drivers"); constructors[page] = rows("constructors")
        }
    }

    func searchTeams(_ q: String) async -> [JSON] {
        guard let core, let text = try? await core.phoneLive.searchTeams(query: q) else { return [] }
        return (Json.decode(text) as? [Any])?.compactMap { $0 as? JSON } ?? []
    }

    func isFollowing(_ team: JSON) -> Bool {
        teams.contains { $0.team.string("teamId") == team.string("teamId") && $0.team.string("league") == team.string("league") }
    }

    func toggleTeam(_ team: JSON) async {
        guard let core else { return }
        _ = core.phoneLive.toggleTeam(teamJson: Json.encode(team), nowMs: Self.now())
        Task { _ = try? await core.syncNow() }
        await loadSports()
    }
}
