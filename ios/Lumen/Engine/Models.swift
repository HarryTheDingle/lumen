import Foundation

// What the screens show, read from the JSON dxbi-engine.js sends (see its views). The same shapes
// as the Android app's Models.kt.

/** Search's studios and people (the engine's TMDB search) */
struct SearchMore {
    struct Studio: Identifiable, Hashable { var id: Int; var name: String; var logo: String? }
    struct Person: Identifiable, Hashable { var id: Int; var name: String; var photo: String?; var known: String }
    var studios: [Studio] = []
    var people: [Person] = []
    var isEmpty: Bool { studios.isEmpty && people.isEmpty }
}

struct Title: Identifiable, Hashable {
    var id: String
    var type: String
    var name: String
    var poster: String?
    var background: String?
    var logo: String?
    var wide = false
    var year: String?
    var runtime: String?
    var imdb: String?
    var genres: [String] = []
    var description: String?
    var inLibrary = false
    var watched = false
    var trailer: String?

    /** Art for a card: the poster, or for titles without one the backdrop */
    var art: URL? { URL(string: poster ?? background ?? (id.hasPrefix("tt") ? "https://images.metahub.space/poster/medium/\(id)/img" : "")) }
    var backdrop: URL? { URL(string: background ?? (id.hasPrefix("tt") ? "https://images.metahub.space/background/large/\(id)/img" : poster ?? "")) }
    var logoURL: URL? { URL(string: logo ?? (id.hasPrefix("tt") ? "https://images.metahub.space/logo/medium/\(id)/img" : "")) }
    var ref: TitleRef { TitleRef(type: type, id: id, name: name) }
    /** Lumen is for films and shows: YouTube channels and live TV catalogs are left out everywhere */
    static let watchable: Set<String> = ["movie", "series", "anime"]

    init(id: String, type: String, name: String) {
        self.id = id
        self.type = type
        self.name = name
    }

    init(_ o: JSON) {
        id = o.string("id")
        type = o.string("type")
        name = o.string("name").unescaped
        poster = o.text("poster")
        background = o.text("background")
        logo = o.text("logo")
        wide = o.string("shape") == "landscape"
        year = o.text("year")
        runtime = o.text("runtime")
        imdb = o.text("imdb")
        genres = o.strings("genres")
        description = o.text("description")?.unescaped
        inLibrary = o.bool("inLibrary")
        watched = o.bool("watched")
        trailer = o.text("trailer")
    }
}

/** A title to open (what navigation carries) */
struct TitleRef: Hashable {
    var type: String
    var id: String
    var name: String = ""
    /** Start playing as soon as it's open (Play on Home) */
    var play = false
    /** ...from 0 rather than the saved place (Start from the Beginning) */
    var fromStart = false
    /** ...a series' random episode (Shuffle) */
    var shuffle = false
}

enum Load {
    case none, loading, ready, failed
    init(_ o: JSON, _ key: String = "state") {
        switch o.string(key) {
        case "Ready": self = .ready
        case "Loading": self = .loading
        case "Err": self = .failed
        default: self = .none
        }
    }
}

struct Row: Identifiable {
    var index: Int
    var key: String
    var name: String
    var type: String
    var addon: String
    var discover: String?
    var state: Load
    var items: [Title]
    /** Lumen's own lists say which is numbered (its Top 10) */
    var numbered = false
    var id: String { key }

    init(_ o: JSON) {
        numbered = o.bool("numbered")
        index = o.int("index")
        key = o.string("key")
        name = o.string("name")
        type = o.string("type")
        addon = o.string("addon")
        discover = o.text("discover")
        state = Load(o)
        items = o.objects("items").map(Title.init)
    }

    static func list(_ state: JSON?) -> [Row] {
        // (Lumen's own lists, "lumos:" keys, have no one type: films and shows together)
        state?.objects("catalogs").map(Row.init).filter { $0.key.hasPrefix("lumos:") || Title.watchable.contains($0.type) } ?? []
    }

    /** "Popular · Movies": Stremio names rows by catalog and type */
    var heading: String {
        let kind = type == "movie" ? "Movies" : type == "series" ? "Series" : type.capitalized
        return name.localizedCaseInsensitiveContains(kind) || kind.isEmpty ? name : "\(name) \(kind)"
    }
}

struct Continue: Identifiable {
    var title: Title
    var progress: Double
    var videoId: String?
    var newEpisodes: Int
    var id: String { title.id }

    static func list(_ state: JSON?) -> [Continue] {
        state?.objects("items").map { o in
            Continue(title: Title(o), progress: min(max(o.double("progress") / 100, 0), 1), videoId: o.text("videoId"), newEpisodes: o.int("notifications"))
        }.filter { Title.watchable.contains($0.title.type) } ?? []
    }
}

struct Video: Identifiable, Hashable {
    var id: String
    var title: String
    var season: Int?
    var episode: Int?
    var thumbnail: String?
    var released: String?
    var overview: String?
    var watched: Bool
    var progress: Double?
    var upcoming: Bool

    init(_ o: JSON) {
        id = o.string("id")
        title = o.string("title")
        season = o.isNull("season") ? nil : o.int("season")
        episode = o.isNull("episode") ? nil : o.int("episode")
        thumbnail = o.text("thumbnail")
        released = o.text("released")
        overview = o.text("overview")
        watched = o.bool("watched")
        progress = o.isNull("progress") ? nil : o.double("progress") / 100
        upcoming = o.bool("upcoming")
    }

    var releaseDate: Date? {
        guard let released else { return nil }
        return ISO8601DateFormatter.withFraction.date(from: released) ?? ISO8601DateFormatter().date(from: released)
    }
}

extension ISO8601DateFormatter {
    static let withFraction: ISO8601DateFormatter = {
        let f = ISO8601DateFormatter()
        f.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        return f
    }()
}

/** A stream as Lumen's stream list reads it (api.phone.streams: describeStream in the plugin) */
struct StreamOption: Identifiable, Hashable {
    var index: Int
    var play: String
    var addon: String
    var filename: String
    var label: String
    var torrent: Bool
    var provider: String
    var site: String
    var codec: String
    var instant: Bool
    var pending: Bool
    var lesser: Bool
    var res: Int
    var hdr: Bool
    var dv: Bool
    /** Formats the file name claims: IMAX, Dolby Atmos, HDR10+, Open Matte, 3D */
    var imax: Bool
    var atmos: Bool
    var hdr10plus: Bool
    var openMatte: Bool
    var threeD: Bool
    var size: Double
    var seeds: Int
    var source: String
    var langs: [String]
    /** The bitrate it needs (Mbit/s): its size over the title's length, 0 when either isn't known */
    var mbps: Double
    /** The quality its name claimed, when it's played before at less (res is then the real one), else 0 */
    var claimed: Int
    var id: Int { index }

    init(_ i: Int, _ o: JSON) {
        index = i
        play = o.string("play")
        addon = o.string("addon")
        filename = o.string("filename")
        label = o.string("label")
        torrent = o.bool("torrent")
        provider = o.string("provider")
        site = o.string("site")
        codec = o.string("codec")
        instant = o.bool("instant")
        pending = o.bool("pending")
        lesser = o.bool("lesser")
        res = o.int("res")
        hdr = o.bool("hdr")
        dv = o.bool("dv")
        imax = o.bool("imax")
        atmos = o.bool("atmos")
        hdr10plus = o.bool("hdr10plus")
        openMatte = o.bool("openMatte")
        threeD = o.bool("threeD")
        size = o.double("size")
        mbps = o.double("mbps")
        claimed = o.int("claimed")
        seeds = o.int("seeds", -1)
        source = o.string("source")
        langs = o.strings("langs")
    }

    /** "38 Mbps", when it's known */
    var mbpsText: String? { mbps > 0 ? "\(mbps.formatted()) Mbps" : nil }

    var quality: String { Self.qualityName(res) }

    static func qualityName(_ res: Int) -> String {
        switch res {
        case 2160: "4K"
        case 1440: "1440p"
        case 1080: "1080p"
        case 720: "720p"
        case 0: "?"
        default: "SD"
        }
    }

    /** The formats it offers, for the Format filter */
    var formats: [String] {
        var f: [String] = []
        if imax { f.append("IMAX") }
        if dv { f.append("Dolby Vision") }
        if hdr { f.append("HDR") }
        if atmos { f.append("Atmos") }
        if source == "Remux" { f.append("Remux") }
        if openMatte { f.append("Open Matte") }
        if threeD { f.append("3D") }
        return f
    }
    static let formatOrder = ["IMAX", "Dolby Vision", "HDR", "Atmos", "Remux", "Open Matte", "3D"]

    var sizeText: String? {
        guard size > 0 else { return nil }
        return size >= 1e9 ? String(format: "%.1f GB", size / 1e9) : String(format: "%.0f MB", size / 1e6)
    }

    /** The picture's quality, as the desktop's Best quality sort scores it: resolution, then Dolby Vision or HDR, then the source */
    var score: Int {
        res * 10 + (dv ? 3 : hdr ? 2 : 0) + (["Remux": 4, "BluRay": 3, "WEB": 2, "HDTV": 1, "CAM": -10][source] ?? 0)
    }

    /** Best quality first; of the same quality, ready to play, then most seeds, then largest */
    static func best(_ a: StreamOption, _ b: StreamOption) -> Bool {
        if a.score != b.score { return a.score > b.score }
        if a.instant != b.instant { return a.instant }
        if a.seeds != b.seeds { return a.seeds > b.seeds }
        return a.size > b.size
    }
}

/** A network Lumen has learnt the speed of (Settings → Networks) */
struct NetworkInfo: Identifiable, Hashable {
    var id: String
    var name: String
    var cap: Int
    var current: Bool
    var trusted: Bool
    var mbps: Double
    var readings: Int
    var at: Date

    init(_ o: JSON) {
        id = o.string("id")
        name = o.string("name")
        cap = o.int("cap")
        current = o.bool("current")
        trusted = o.bool("trusted")
        mbps = o.double("mbps")
        readings = o.int("readings")
        at = Date(timeIntervalSince1970: o.double("at") / 1000)
    }

    /** Its own name, or where it's from */
    var title: String { name.isEmpty ? (current ? "This network" : "Network \(id.suffix(4))") : name }
}

extension StreamOption {
    /**
     * Download's three sizes from a title's streams, by what they cost an hour (the bitrate, when the length is
     * known): Small (the smallest that's 720p or better), Standard (the smallest decent 1080p) and High (the
     * smallest decent file at the best resolution there is). Never the biggest: a "best" 4K was a 68 GB remux.
     * Only ready, sized files; each once.
     */
    static func downloadSizes(_ items: [StreamOption]) -> [(name: String, option: StreamOption)] {
        let ready = items.filter { !$0.pending && $0.size > 0 && !$0.lesser && !$0.threeD }
        guard !ready.isEmpty else { return [] }
        // (decent: not so starved it's a smear: 1 Mbit/s at 1080p, 0.5 at 720p, 4 at 4K, when the bitrate is known)
        func decent(_ o: StreamOption) -> Bool {
            guard o.mbps > 0 else { return true }
            let floor: Double = o.res >= 2160 ? 4 : o.res >= 1080 ? 1 : 0.5
            return o.mbps >= floor
        }
        func smallest(_ list: [StreamOption]) -> StreamOption? {
            let good = list.filter(decent)
            return (good.isEmpty ? list : good).min { $0.size < $1.size }
        }
        let top = ready.map(\.res).max() ?? 0
        let high = smallest(ready.filter { $0.res == top })
        let hd = ready.filter { $0.res == 1080 }
        let standard = smallest(hd.isEmpty ? ready.filter { $0.res >= 720 && $0.res < top } : hd)
        let small = smallest(ready.filter { $0.res >= 720 }) ?? smallest(ready)
        var out: [(name: String, option: StreamOption)] = []
        for (name, option) in [("Small", small), ("Standard", standard), ("High", high)] {
            if let option, !out.contains(where: { $0.option.index == option.index }) { out.append((name, option)) }
        }
        return out
    }
}

extension StreamOption {
    /** Download's [name] size, or the nearest there is (High: the biggest offered; else the smallest) */
    static func downloadSize(_ name: String, in sizes: [(name: String, option: StreamOption)]) -> StreamOption? {
        sizes.first { $0.name == name }?.option ?? (name == "High" ? sizes.last?.option : sizes.first?.option)
    }
}

/** Streams offered in the player, under what they change (lower resolution, lighter, HDR…) */
struct StreamGroup: Identifiable {
    var title: String
    var options: [StreamOption]
    var id: String { title }
}

/** An uncached torrent queued on TorBox to download into the cache */
struct TorBoxDownload: Hashable {
    var torrentId: Int
    var title: String
    var type: String
    var id: String
    var videoId: String
    var progress: Double
    var state: String
    var ready: Bool

    init(_ o: JSON) {
        torrentId = o.int("torrentId")
        title = o.string("title")
        type = o.string("type")
        id = o.string("id")
        videoId = o.string("videoId")
        progress = o.double("progress")
        state = o.string("state")
        ready = o.bool("ready")
    }
}

/** A version of a title its streams come in (Extended, Encore…; nil edition: as released) */
struct StreamVersion: Identifiable {
    var edition: String?
    var label: String
    var chosen: Bool
    /** The info sheet: the edition or "As released", what it is, how long it runs, what its streams come in */
    var name: String = ""
    var about: String = ""
    var runtime: String = ""
    var comesIn: String = ""
    var id: String { edition ?? "" }
}

struct StreamChoices {
    var justPlay: Bool
    var settled: Bool
    var videoId: String?
    var pick: Int
    var sameAsLastTime: Bool
    /** The connection's speed in Mbps, when Match my internet speed measured it (else 0) */
    var speed: Double
    var items: [StreamOption]
    /** Why a lighter stream than the best was picked, in words (the quality cap or the connection's speed), else nil */
    var loweredNote: String?
    /** The version chosen in Versions ("Extended", "As released"…), when the list keeps to its streams */
    var version: String?
    var picked: StreamOption? { items.indices.contains(pick) ? items[pick] : nil }

    init(_ o: JSON) {
        speed = o.double("speed")
        justPlay = o.bool("justPlay")
        settled = o.bool("settled")
        videoId = o.text("videoId")
        pick = o.int("pick", -1)
        sameAsLastTime = o.string("how") == "same"
        version = o.text("version")
        items = o.objects("items").enumerated().map { StreamOption($0.offset, $0.element) }
        if let l = o.object("lowered") {
            func name(_ r: Int) -> String { r == 2160 ? "4K" : r == 1440 ? "1440p" : r == 1080 ? "1080p" : r == 720 ? "720p" : "SD" }
            loweredNote = "\(name(l.int("to"))) rather than \(name(l.int("from"))): " + (l.string("why") == "cap" ? "this network's quality is capped" : "the connection's speed")
        }
    }
}

struct Details {
    var state: Load
    var metaId: String?
    var videoId: String?
    var title: Title?
    var cast: [String]
    var directors: [String]
    var videos: [Video]
    var resumeVideoId: String?
    /** The episode Play starts (the engine works it out: dxbi-engine.js nextEpisode) */
    var nextVideoId: String?
    var resumeMs: Double
    var durationMs: Double
    /** Changes as addons answer with streams (the stream list is asked for again) */
    var streamsKey: String
    /** How many addons were asked for streams, and how many have answered */
    var addonsAsked = 0
    var addonsAnswered = 0
    /** The addon first in Stremio's order (the one relied on: Harry's StremThru Torz), and whether it's answered */
    var firstAddon = ""
    var firstAddonAnswered = false

    init(_ o: JSON) {
        let meta = o.object("meta")
        let selected = o.object("selected")
        let resume = o.object("resume")
        state = Load(o)
        metaId = selected?.object("metaPath")?.text("id")
        videoId = selected?.object("streamPath")?.text("id")
        title = meta.map(Title.init)
        cast = (meta?.strings("cast") ?? []).map(\.unescaped)
        directors = (meta?.strings("directors") ?? []).map(\.unescaped)
        videos = meta?.objects("videos").map(Video.init) ?? []
        resumeVideoId = resume?.text("videoId")
        nextVideoId = o.text("next")
        resumeMs = resume?.double("timeOffset") ?? 0
        durationMs = resume?.double("duration") ?? 0
        let groups = o.objects("streams")
        addonsAsked = groups.count
        addonsAnswered = groups.filter { $0.string("state") != "Loading" }.count
        firstAddon = groups.first?.string("addon") ?? ""
        firstAddonAnswered = groups.first.map { $0.string("state") != "Loading" } ?? false
        streamsKey = (selected?.object("streamPath")?.string("id") ?? "") + o.objects("streams").map { "\($0.string("state")):\($0.objects("items").count)" }.joined(separator: ",")
    }

    /** A random released episode for Shuffle (specials and unreleased skipped; not the one last played, unless it's the only one) */
    func shuffled() -> Video? {
        let now = Date()
        let out = videos.filter { ($0.season ?? 0) > 0 && !$0.upcoming && ($0.releaseDate.map { $0 <= now } ?? true) }
        return out.filter { $0.id != resumeVideoId }.randomElement() ?? out.randomElement()
    }

    /** Seasons in order, specials (season 0) last */
    var seasons: [Int] {
        Array(Set(videos.compactMap(\.season))).sorted { a, b in a == 0 ? false : b == 0 ? true : a < b }
    }
}

/** Something Discover can switch to: a type or a catalog, with the link that loads it */
struct Pickable: Identifiable, Hashable {
    var name: String
    var selected: Bool
    var link: String?
    var id: String { (link ?? "") + name }
}

struct Discover {
    var request: JSON?
    var types: [Pickable]
    var catalogs: [Pickable]
    var genres: [String]
    var state: Load
    var items: [Title]
    var nextPage: Bool

    init(_ o: JSON) {
        request = o.object("request")
        types = o.objects("types").map { Pickable(name: $0.string("type"), selected: $0.bool("selected"), link: $0.text("link")) }
            .filter { Title.watchable.contains($0.name) }
        catalogs = o.objects("catalogs").map { c in
            let addon = c.string("addon")
            let name = !addon.isEmpty && addon != "Cinemeta" ? "\(c.string("name")) · \(addon)" : c.string("name")
            return Pickable(name: name, selected: c.bool("selected"), link: c.text("link"))
        }
        genres = o.strings("genres")
        state = Load(o)
        items = o.objects("items").map(Title.init)
        nextPage = o.bool("nextPage")
    }

    var genre: String? {
        guard let extra = request?.object("path")?["extra"] as? [Any] else { return nil }
        for case let pair as [Any] in extra where pair.first as? String == "genre" { return pair.last as? String }
        return nil
    }
}

struct Account {
    var signedIn: Bool
    var email: String?
    var avatar: String?

    init?(_ o: JSON?) {
        guard let o else { return nil }
        signedIn = o.bool("signedIn")
        email = o.object("user")?.text("email")
        avatar = o.object("user")?.text("avatar")
    }
}

/** Lumen's own Home rows (window.__dxbi.phone) */
/** One season of an anime, as the Kitsu addon lists it (a show of its own) */
struct AnimeSeason: Identifiable {
    var title: Title
    var label: String
    var episodes: Int
    var current: Bool
    var id: String { title.id }

    init(_ o: JSON) {
        title = Title(o)
        label = o.string("label")
        episodes = o.int("episodes")
        current = o.bool("current")
    }
}

struct ListRow: Equatable {
    var name: String
    var items: [Title]
    init(name: String, items: [Title]) {
        self.name = name
        self.items = items
    }
    init(_ o: JSON) {
        name = o.string("name")
        items = o.objects("items").map(Title.init)
    }
}

struct Airing: Identifiable {
    var id: String
    var name: String
    var background: String?
    var still: String?
    var season: Int
    var episode: Int
    var title: String
    var more: Int
    var whenText: String
    var countdown: String
    var out: Bool

    init(_ o: JSON) {
        id = o.string("id")
        name = o.string("name")
        background = o.text("background")
        still = o.text("still")
        season = o.int("season")
        episode = o.int("episode")
        title = o.string("title")
        more = o.int("more")
        whenText = o.string("when")
        countdown = o.string("countdown")
        out = o.bool("out")
    }
}

struct Addon: Identifiable {
    var transportUrl: String
    var addonId: String
    var name: String
    var version: String
    var description: String
    var logo: String?
    var types: [String]
    var official: Bool
    var isProtected: Bool
    var configurable: Bool
    var installed: Bool
    var id: String { transportUrl }

    init(_ o: JSON) {
        transportUrl = o.string("transportUrl")
        addonId = o.string("id")
        name = o.string("name")
        version = o.string("version")
        description = o.string("description")
        logo = o.text("logo")
        types = o.strings("types")
        official = o.bool("official")
        isProtected = o.bool("protected")
        configurable = o.bool("configurable")
        installed = o.bool("installed")
    }

    /** Where the addon lets you set it up (its own web page) */
    var configureURL: URL? { URL(string: transportUrl.replacingOccurrences(of: "manifest.json", with: "configure")) }
}

struct Score: Identifiable {
    var source: String
    var name: String
    var note: String
    var value: String
    var votes: Int
    var url: String?
    var id: String { source + name }
}

struct Review: Identifiable {
    var author: String
    var rating: Double?
    var date: String
    var text: String
    var url: String?
    var id: String { author + date + String(text.prefix(20)) }
}

struct Reviews {
    var scores: [Score]
    var critics: [String]
    var audience: [Review]
    var audienceTotal: Int
    var audienceUrl: String?
    var audienceProblem: String?
    var problem: String?

    init(_ o: JSON) {
        scores = o.objects("scores").map { Score(source: $0.string("source"), name: $0.string("name"), note: $0.string("note"), value: $0.string("value"), votes: $0.int("votes"), url: $0.text("url")) }
        critics = o.object("critics")?.strings("text") ?? []
        let audience = o.object("audience")
        self.audience = audience?.objects("reviews").map {
            Review(author: $0.string("author"), rating: $0.isNull("rating") ? nil : $0.double("rating"), date: $0.string("when"), text: $0.string("text"), url: $0.text("url"))
        } ?? []
        audienceTotal = audience?.int("total") ?? 0
        audienceUrl = audience?.text("url")
        audienceProblem = audience?.text("error")
        problem = o.text("mdbError")
    }
}

/** One of Lumen's settings, as the TV lists them */
struct Setting: Identifiable {
    struct Option: Hashable {
        var value: String
        var label: String
    }
    var key: String
    var type: String
    var label: String
    var description: String
    var group: String
    /** The Profile page it's on: Playback, Audio & Subtitles or Player & Episodes */
    var page: String
    var options: [Option]
    /** The value as JSON text (so any kind can be compared and saved back) */
    var value: String
    var id: String { key }

    init(_ o: JSON) {
        key = o.string("key")
        page = o.string("page")
        type = o.string("type")
        label = o.string("label")
        description = o.string("description")
        group = o.string("group")
        options = o.objects("options").map { Option(value: Json.encode($0["value"] ?? NSNull()), label: $0.string("label")) }
        value = Json.encode(o["value"] ?? NSNull())
    }

    var isOn: Bool { value == "true" }
    var textValue: String { (Json.decode(value) as? String) ?? (value == "null" ? "" : value) }
}

struct Viewer: Identifiable, Hashable {
    var id: String
    var name: String
    /** Lumen's viewer colour (hex) */
    var colour: String?
    var kids = false

    init(id: String, name: String, colour: String? = nil, kids: Bool = false) {
        self.id = id
        self.name = name
        self.colour = colour
        self.kids = kids
    }

    init(_ o: JSON) {
        self.init(id: o.string("id"), name: o.string("name"), colour: o.text("colour"), kids: o.bool("kids"))
    }

    var initial: String { String(name.trimmingCharacters(in: .whitespaces).prefix(1)).uppercased() }
}

struct HomeLayout {
    var order: [String] = []
    var hidden: Set<String> = []
    var names: [String: String] = [:]

    init() {}
    init(_ o: JSON?) {
        guard let o else { return }
        order = o.strings("order")
        hidden = Set(o.strings("hidden"))
        names = (o["names"] as? [String: Any])?.compactMapValues { $0 as? String } ?? [:]
    }

    /** Home's rows as the viewer arranged them: their order first, anything new after, hidden ones left out */
    func arrange(_ rows: [Row]) -> [Row] {
        let visible = rows.filter { !hidden.contains($0.key) }.map { r -> Row in
            var r = r
            if let n = names[r.key] { r.name = n }
            return r
        }
        guard !order.isEmpty else { return visible }
        let place = Dictionary(order.enumerated().map { ($1, $0) }, uniquingKeysWith: { a, _ in a })
        return visible.sorted { (place[$0.key] ?? order.count + $0.index) < (place[$1.key] ?? order.count + $1.index) }
    }
}

extension String {
    /** HTML's escapes some addons leave in names and descriptions (Jim O&apos;Heir) */
    var unescaped: String {
        guard contains("&") else { return self }
        return replacingOccurrences(of: "&apos;", with: "'").replacingOccurrences(of: "&#39;", with: "'")
            .replacingOccurrences(of: "&quot;", with: "\"").replacingOccurrences(of: "&amp;", with: "&")
    }
}
