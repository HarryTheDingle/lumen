import Foundation
import LumosEngine
import Observation

/** A past race that can be watched */
struct RaceReplay: Identifiable, Hashable {
    let key: String, page: String, seriesName: String, tab: String, title: String, name: String, session: String, dayText: String
    let picture: URL?, spare: URL?
    let position: Double, duration: Double, watched: Bool

    var id: String { key }
    /** The race itself, not qualifying or a show */
    var isRace: Bool { session.isEmpty || session == "Race" }
    /** How far through, for the bar on its card; 0 when it's not started or done */
    var progress: Double { watched || duration <= 0 ? 0 : position / duration }

    init(_ o: JSON) {
        key = o.string("key"); page = o.string("page"); seriesName = o.string("seriesName"); tab = o.string("tab")
        title = o.string("title"); name = o.string("name"); session = o.string("session"); dayText = o.string("dayText")
        picture = URL(string: o.string("picture")); spare = URL(string: o.string("spare"))
        position = o.double("position"); duration = o.double("duration"); watched = o.bool("watched")
    }
}

/**
 * Past races for Sports: the engine finds them and says which have a video (Replays, shared with the TV); this keeps its
 * answers on the device, plays the one chosen, and keeps the place in it, apart from Continue Watching.
 */
@MainActor @Observable
final class RaceReplays {
    static let shared = RaceReplays()

    /** The pages, in order: the engine's names for them, and what they say here */
    static let pages = [("f1", "Formula 1"), ("indycar", "IndyCar"), ("nascar", "NASCAR"), ("motogp", "MotoGP"), ("more", "More")]

    @ObservationIgnored private weak var stremio: Stremio?
    private var replays: Replays? { stremio?.page.core.replays }

    /** Every race known to have a video, in the order to show them */
    var races: [RaceReplay] = []
    /** Some haven't been asked about yet: more may come */
    var looking = false
    /** The race being got ready to play */
    var opening: String?

    @ObservationIgnored private var loaded = false
    @ObservationIgnored private var links: [JSON] = []
    @ObservationIgnored private var playing: RaceReplay?
    @ObservationIgnored private var savedAt = Date.distantPast

    func attach(_ stremio: Stremio) { self.stremio = stremio }

    private static var file: URL {
        URL.applicationSupportDirectory.appendingPathComponent("race-replays.json")
    }

    private func show() {
        guard let replays else { return }
        let now = ((Json.decode(replays.list()) as? [Any]) ?? []).compactMap { $0 as? JSON }.map(RaceReplay.init)
        if now != races { races = now }
    }

    private func save() {
        guard let replays, loaded else { return }
        savedAt = Date()
        try? FileManager.default.createDirectory(at: Self.file.deletingLastPathComponent(), withIntermediateDirectories: true)
        try? replays.saved().write(to: Self.file, atomically: true, encoding: .utf8)
    }

    /**
     * While Sports is up: what was known at once, then the lists afresh, then whether each race has a video, the ones on
     * [page] first. Runs until its screen goes
     */
    func keepLooking(_ page: String) async {
        guard let replays else { return }
        if !loaded {
            if let text = try? String(contentsOf: Self.file, encoding: .utf8) { replays.restore(text: text) }
            loaded = true
        }
        show()
        defer { looking = false; save() }
        do { _ = try await replays.motor() } catch { Log.note("replays: \(error.localizedDescription)") }
        guard !Task.isCancelled else { return }
        show(); save()
        Log.note("replays: \(races.count) known\(replays.nothingYet() ? ", no lists yet" : "")")
        while !Task.isCancelled {
            guard let key = replays.next(page: page) else {
                // (nothing left to ask: the lists are looked at again now and then while the page stays up)
                looking = false
                save()
                try? await Task.sleep(for: .seconds(replays.nothingYet() ? 20 : 900))
                guard !Task.isCancelled else { return }
                _ = try? await replays.motor()
                show()
                continue
            }
            looking = true
            // (not while something is playing: the line's its own)
            if stremio?.playback != nil { try? await Task.sleep(for: .seconds(5)); continue }
            let ok = (try? await replays.check(key: key))?.boolValue ?? false
            guard !Task.isCancelled else { return }
            if ok { show() }
            if Date().timeIntervalSince(savedAt) > 20 { save() }
            try? await Task.sleep(for: .milliseconds(400))
        }
    }

    // MARK: Playing

    func play(_ race: RaceReplay, fromStart: Bool = false) {
        guard let replays, let stremio, opening == nil else { return }
        opening = race.key
        Task {
            defer { opening = nil }
            let text = (try? await replays.sources(key: race.key)) ?? "[]"
            links = ((Json.decode(text) as? [Any]) ?? []).compactMap { $0 as? JSON }
            Log.note("replay \(race.key): \(links.count) links")
            guard !links.isEmpty else { stremio.show("There's no video for this one just now"); return }
            playing = race
            await start(from: fromStart ? 0 : replays.startOf(key: race.key))
            // (its spinner stays until the player has covered it)
            try? await Task.sleep(for: .milliseconds(700))
        }
    }

    private func start(from seconds: Double) async {
        guard let race = playing, let stremio, !links.isEmpty else { return }
        let link = links.removeFirst()
        // (straight to the file it leads to: see LinkFollower)
        await LinkFollower.follow(link.string("url"), headers: (link.object("headers") ?? [:]).compactMapValues { $0 as? String })
        guard playing?.key == race.key else { return }
        stremio.play(race: [
            "race": race.key, "url": link.string("url"), "headers": link.object("headers") ?? [:],
            "title": race.name, "subtitle": [race.seriesName, race.session, race.dayText].filter { !$0.isEmpty }.joined(separator: "  ·  "),
            "videoId": "replay:\(race.key)", "startMs": seconds * 1000, "background": race.picture?.absoluteString ?? "",
        ])
    }

    func progress(_ key: String, position: Double, duration: Double, paused: Bool) {
        replays?.place(key: key, position: position, duration: duration)
        if paused || Date().timeIntervalSince(savedAt) > 30 { save() }
    }

    func closed(_ key: String, position: Double, duration: Double, error: String?, stremio: Stremio) {
        replays?.place(key: key, position: position, duration: duration)
        show(); save()
        PlayerHost.hide()
        guard let error else { playing = nil; links = []; return }
        Log.note("replay \(key) didn't play: \(error)")
        if links.isEmpty {
            playing = nil
            replays?.failed(key: key)
            stremio.show("That replay didn't play. Try it again in a moment")
        } else {
            opening = key
            Task {
                // (the player that failed goes first)
                try? await Task.sleep(for: .milliseconds(700))
                await start(from: max(position, replays?.startOf(key: key) ?? 0))
                opening = nil
            }
        }
    }
}
