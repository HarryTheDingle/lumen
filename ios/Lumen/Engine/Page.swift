import Foundation
import LumosEngine
import UIKit
import WebKit

/**
 * Lumos's stand-in for Lumen's hidden Stremio page. Lumen's Stremio.swift (kept as it is) asks the page to do
 * things (`call`) and is told what changed (`onState`); here the same requests are answered by the Lumos engine,
 * with the same JSON the page and Lumen's plugin sent, so every Lumen screen works unchanged. No web page loads.
 */
@MainActor
final class Page: NSObject {
    static let origin = "https://web.stremio.com"
    static let home = URL(string: "https://web.stremio.com/")!

    struct Failure: LocalizedError {
        let message: String
        var errorDescription: String? { message }
    }

    /** (Lumen hosted its page in the view tree; Lumos has none, so this stays empty and unloaded) */
    let webView = WKWebView(frame: .zero)

    var onReady: (() -> Void)?
    var onGone: (() -> Void)?
    var onState: ((String, JSON?) -> Void)?
    var onEvent: ((String, JSON?) -> Void)?
    var onPlay: ((String) -> Void)?
    var onControl: ((JSON) -> Void)?
    var onToast: ((String) -> Void)?
    var onServersFound: (() -> Void)?

    /** The Lumos engine: addons, TorBox, sync */
    let core = Lumos(syncServer: Page.syncServer)
    private var watching = Set<String>()
    private var details: JSON?
    private var streamsPoll: Task<Void, Never>?
    private var waitingTask: Task<Void, Never>?
    private var lastBoard: JSON?
    /** What's playing (from the play link), for saving its place */
    private var playing: JSON?

    static let syncServer: String = {
        #if DEBUG
        if let local = ProcessInfo.processInfo.environment["LUMOS_SYNC"], !local.isEmpty { return local }
        #endif
        return "https://lumos-sync.hedigital.workers.dev"
    }()
    static let cinemeta = "https://v3-cinemeta.strem.io/manifest.json"

    static var utcOffset: Int { TimeZone.current.secondsFromGMT() / 60 }
    static var model: String {
        var info = utsname()
        uname(&info)
        return withUnsafePointer(to: &info.machine) { $0.withMemoryRebound(to: CChar.self, capacity: 1) { String(cString: $0) } }
    }
    static var version: String { Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "0" }
    static let tmdbKey: String = (Bundle.main.object(forInfoDictionaryKey: "LumenTmdbKey") as? String ?? "").trimmingCharacters(in: .whitespaces)

    private let stateFile = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0].appendingPathComponent("lumos-state.json")

    override init() {
        super.init()
        // (the player here shows Dolby Vision Profile 5 green and purple)
        core.avoidDolbyVisionOnly = true
        // (the engine has no clock of its own: without this, what it keeps for a while it keeps for ever)
        core.clock = { KotlinLong(value: Page.now) }
        if let saved = try? String(contentsOf: stateFile, encoding: .utf8) { core.restore(saved: saved) }
        #if DEBUG
        // (a test launch against a local server, sync/serve.mjs: an unsigned simulator build's Keychain keeps nothing)
        let env = ProcessInfo.processInfo.environment
        if env["LUMOS_SYNC"]?.isEmpty == false, let token = env["LUMOS_TOKEN"] { Keychain.set("token", token); Keychain.set("account", "lumos:test"); core.useSession(token: token, account: "lumos:test") }
        #endif
        if let token = Keychain.get("token"), let account = Keychain.get("account") { core.useSession(token: token, account: account) }
        core.useStremio(authKey: Keychain.get("stremio"))
        configure()
        applySettings()
        Task { @MainActor in
            self.onReady?()
            if !self.core.signedIn { self.watchWaiting() }
            await self.syncNow()
            await self.readMe()
        }
        // (every ten minutes while Lumen's open, as the TV: what other devices have watched, and anything left unsent)
        Task { @MainActor [weak self] in
            while true {
                try? await Task.sleep(for: .seconds(600))
                guard let self else { return }
                await self.syncNow()
            }
        }
        // (and each time Lumen comes back on screen: the loop stands still while the phone's locked or Lumen's away)
        NotificationCenter.default.addObserver(forName: UIApplication.didBecomeActiveNotification, object: nil, queue: .main) { [weak self] _ in
            Task { @MainActor in await self?.syncNow() }
        }
        // (and when it goes: what changed here leaves before iOS stops the app)
        NotificationCenter.default.addObserver(forName: UIApplication.didEnterBackgroundNotification, object: nil, queue: .main) { [weak self] _ in
            Task { @MainActor in
                guard let self else { return }
                let task = UIApplication.shared.beginBackgroundTask(withName: "lumen-sync")
                self.save()
                _ = try? await self.core.syncNow()
                self.save()
                UIApplication.shared.endBackgroundTask(task)
            }
        }
    }

    // MARK: - Lumos's own: sign-in, addons, sync

    var signedIn: Bool { core.signedIn }

    var addons: [String] {
        get { UserDefaults.standard.stringArray(forKey: "addons") ?? [] }
        set {
            UserDefaults.standard.set(newValue, forKey: "addons")
            core.setSyncedAddons(urls: newValue, now: Self.now)
            save()
            configure()
            Task { await self.syncNow() }
        }
    }
    var torBoxKey: String {
        get { Keychain.get("torbox") ?? "" }
        set { Keychain.set("torbox", newValue); configure() }
    }

    private func applySyncedAddons(_ urls: [String]) {
        UserDefaults.standard.set(urls, forKey: "addons")
        configure()
    }

    func configure() {
        let list = [Self.cinemeta] + addons.filter { !$0.isEmpty && !$0.contains("v3-cinemeta") }
        core.configure(addonUrls: list, torBoxKey: torBoxKey.isEmpty ? nil : torBoxKey)
    }

    func signedIn(_ session: Session) {
        if session.waiting {
            // (asked for an account that isn't approved yet: kept apart, so it carries on after Lumen's been closed)
            Keychain.set("waitingToken", session.token)
            Keychain.set("waitingAccount", session.account)
            watchWaiting()
            return
        }
        signIn(token: session.token, account: session.account)
    }

    private func signIn(token: String, account: String) {
        Keychain.set("waitingToken", nil)
        Keychain.set("waitingAccount", nil)
        Keychain.set("token", token)
        Keychain.set("account", account)
        core.useSession(token: token, account: account)
        me.waiting = false
        me.problem = nil
        Task {
            await readMe()
            await syncNow()
            // (after the sync: an account with its addons already isn't asked for a TorBox key on the way in)
            me.needsStreams = addons.isEmpty && !UserDefaults.standard.bool(forKey: "streamsSkipped")
            await refreshAll()
        }
    }

    // MARK: - Lumen's own accounts (the TV's Engine.kt has the same)

    /** Whose login this is, as the screens see it */
    let me = Me()

    func watchWaiting() {
        guard let token = Keychain.get("waitingToken") else { return }
        let account = Keychain.get("waitingAccount") ?? ""
        me.waiting = true
        waitingTask?.cancel()
        waitingTask = Task { @MainActor [weak self] in
            while !Task.isCancelled {
                guard let self else { return }
                let status = (try? await self.core.sync.statusOf(waiting: Session(token: token, account: account, waiting: true))) ?? "waiting"
                if Task.isCancelled { return }
                if status == "ok" { self.signIn(token: token, account: account); return }
                if status != "waiting" { self.stopWaiting(); self.me.problem = "Your request wasn't approved."; return }
                try? await Task.sleep(for: .seconds(10))
            }
        }
    }

    /** Back to the sign-in screen (the request itself stays: signing in later finds it) */
    func stopWaiting() {
        Keychain.set("waitingToken", nil)
        Keychain.set("waitingAccount", nil)
        me.waiting = false
        waitingTask?.cancel()
    }

    /** Kept on this device too, so the right settings show while offline. The server checks the owner again itself */
    func readMe() async {
        guard core.signedIn, let got = try? await core.sync.me() else { return }
        me.owner = got.owner
        me.email = got.email ?? ""
    }

    /** Streams from a TorBox key alone; they're in the account's addons when this returns */
    func setUpStreams(_ key: String) async throws {
        let key = key.trimmingCharacters(in: .whitespacesAndNewlines)
        try await core.sync.setUpStreams(torBoxKey: key)
        torBoxKey = key
        await syncNow()
        me.needsStreams = false
        await refreshAll()
    }

    func skipStreams() {
        UserDefaults.standard.set(true, forKey: "streamsSkipped")
        me.needsStreams = false
    }

    func keepStremio(_ key: String?) {
        Keychain.set("stremio", key)
        core.useStremio(authKey: key)
    }

    /** What a sync can change that the app shows beyond Continue Watching: this profile's watched marks and My List */
    private func marksNow() -> [String] {
        Array(core.watchedIds()).sorted() + ["|"] + myListTitles().map { $0.string("id") }
    }

    private var newEpisodes: Task<Void, Never>?

    /** Shows they'd finished that have a new season out go back in Continue Watching (once the app's up and quiet) */
    private func lookForNewEpisodes() {
        guard newEpisodes == nil else { return }
        newEpisodes = Task {
            defer { newEpisodes = nil }
            try? await Task.sleep(nanoseconds: 25_000_000_000)
            guard let any = try? await core.phone.backWithNewEpisodes(now: Self.now), any.boolValue else { return }
            save()
            tell("continue_watching_preview", parse(core.phone.continueWatching()))
            _ = try? await core.syncNow()
            save()
        }
    }

    func syncNow() async {
        let before = marksNow()
        lookForNewEpisodes()
        if core.keepsStremio, let key = Keychain.get("stremio") {
            _ = try? await core.pullFromStremio(now: Self.now, key: key)
        }
        _ = try? await core.syncNow()
        let remote = core.syncedAddons()
        if !remote.isEmpty && remote != addons {
            applySyncedAddons(remote)
            tellInstalledAddons()
        } else if remote.isEmpty && !addons.isEmpty {
            core.setSyncedAddons(urls: addons, now: Self.now)
            _ = try? await core.syncNow()
        }
        save()
        tell("continue_watching_preview", parse(core.phone.continueWatching()))
        // (the open title's page too: an episode watched elsewhere shows ticked here)
        if let open = details?.object("meta")?.text("id"), let now = parse(core.phone.details()), now.object("meta")?.text("id") == open {
            details = now
            tell("meta_details", details)
        }
        // (as the TV: the profiles, then the ticks, My List and the Library read again, since another device's marks
        // needn't change Continue Watching at all)
        tell("viewers", parse(core.phone.viewers()))
        // (only when the marks or My List changed: a quiet sync asks the sync server for nothing more)
        if marksNow() != before { tell("synced", ["at": Self.now] as JSON) }
    }

    /** A title's watched mark or My List change to Stremio too, while it's kept in step (in the background), as the TV */
    private func tellStremioMark(_ meta: JSON, watched: Bool?, inList: Bool?) {
        guard core.keepsStremio else { return }
        let id = meta.string("id"), type = meta.string("type"), name = meta.string("name"), poster = meta.text("poster")
        Task {
            _ = try? await core.tellStremioMark(id: id, type: type, name: name, poster: poster,
                                               watched: watched.map { KotlinBoolean(bool: $0) }, inList: inList.map { KotlinBoolean(bool: $0) }, now: Self.now)
        }
    }

    // MARK: - TorBox uncached downloads

    func queueDownload(index: Int, title: String) async -> JSON {
        guard let raw = try? await core.phone.queueDownload(index: Int32(index), title: title),
              let parsed = parse(raw) else {
            return ["status": "error", "message": "Couldn't start TorBox download."]
        }
        return parsed
    }

    func pollDownloads() async -> [JSON] {
        guard let raw = try? await core.phone.pollDownloads(),
              let parsed = parse(raw) else { return [] }
        return parsed.objects("items")
    }

    func dismissDownload(torrentId: Int) {
        core.phone.dismissDownload(torrentId: Int32(torrentId))
    }

    var hasActiveDownloads: Bool {
        core.phone.hasActiveDownloads()
    }

    func save() {
        try? FileManager.default.createDirectory(at: stateFile.deletingLastPathComponent(), withIntermediateDirectories: true)
        try? core.state().write(to: stateFile, atomically: true, encoding: .utf8)
    }

    /** Home and Continue Watching again (after signing in, a profile change, new addons) */
    func refreshAll() async {
        tell("ctx", ctx)
        tell("continue_watching_preview", parse(core.phone.continueWatching()))
        if let board = try? await core.phone.board() { lastBoard = parse(board); tell("board", lastBoard) }
    }

    private var ctx: JSON { ["signedIn": core.signedIn, "user": ["email": "Lumen"] as JSON, "settings": UserDefaults.standard.dictionary(forKey: "profileSettings") ?? [:]] }

    /** Lumen settings → Playback, handed to the engine's stream pick (the TV's applySettings) */
    func applySettings() {
        core.justPressPlay = LumenSettings.on("quickPlay")
        core.qualityCap = Int32(LumenSettings.text("quickPlayQuality")) ?? 0
        core.matchSpeed = LumenSettings.on("quickPlaySpeed")
        core.preferImax = LumenSettings.on("preferImax")
        core.preferredAddon = LumenSettings.text("quickPlayAddon")
        core.fallbackAsk = LumenSettings.text("quickPlayFallback") == "ask"
    }

    /** Signed out: this account's own things go too (its Stremio key and addon links), and the welcome comes back */
    private func signOut() {
        for key in ["token", "account", "stremio", "torbox"] { Keychain.set(key, nil) }
        UserDefaults.standard.removeObject(forKey: "addons")
        UserDefaults.standard.removeObject(forKey: "streamsSkipped")
        me.owner = false
        me.email = nil
        me.needsStreams = false
        try? FileManager.default.removeItem(at: stateFile)
        picksMemo.removeAll()
        lastBoard = nil
        core.signOut()
        core.useStremio(authKey: nil)
        configure()
        tell("ctx", ctx)
    }

    /** A problem report: the newest part of Lumen's log, gzipped, to the sync server. Its reference, or nil */
    private func sendReport(_ note: String) async -> String? {
        let file = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appendingPathComponent("lumen-log.txt")
        var text = (try? String(contentsOf: file, encoding: .utf8)) ?? ""
        // (secrets out: stream links and keys)
        text = text.replacingOccurrences(of: #"https?://\S+"#, with: "<link>", options: .regularExpression)
        guard core.signedIn, let gz = Gzip.base64(String(text.suffix(300_000))) else { return nil }
        return try? await core.sendLogs(gz: gz, device: "Apple \(Self.model)", version: Self.version, note: note.isEmpty ? nil : note, crash: false)
    }

    /** Discover's catalog browser: the last page shown, for the next */
    private var lastDiscover: JSON?

    private func loadDiscover(_ request: JSON, skip: Int, previous: [JSON]) async {
        if previous.isEmpty { tell("discover", ["request": request, "state": "Loading", "items": [Any]()]) }
        let urls = [Self.cinemeta] + addons.filter { !$0.isEmpty && !$0.contains("v3-cinemeta") }
        let answer = await Extras.discover(request: request, addons: urls, skip: skip, items: previous)
        lastDiscover = answer
        tell("discover", answer)
    }

    // MARK: - The page's interface

    func js(_ script: String) {}
    func send(_ op: String, _ args: JSON = [:], id: Int = 0) {}
    func watch(_ field: String) { watching.insert(field) }

    func call(_ op: String, _ args: JSON = [:], timeout: Double = 20) async throws -> Any? {
        switch op {
        case "load": return await load(args)
        case "get":
            switch args.string("field") {
            case "continue_watching_preview": return parse(core.phone.continueWatching())
            case "board": return lastBoard
            default: return nil
            }
        case "library":
            guard let meta = details?.object("meta") else { return nil }
            core.setInMyList(id: meta.string("id"), type: meta.string("type"), name: meta.string("name"), poster: meta.text("poster"), on: args.bool("add"), now: Self.now)
            await changed()
            tellStremioMark(meta, watched: nil, inList: args.bool("add"))
        case "watched":
            // (the open title's, or one named: Home's and the Library's menus mark titles that aren't open)
            guard let id = args.text("id") ?? details?.object("meta")?.text("id") else { return nil }
            let on = args.bool("value")
            // (unwatched also puts the place back to 0: Stremio rewinds it too, so Lumen elsewhere starts it again)
            let had = on ? nil : core.continueWatching().first { $0.id == id }
            core.setWatched(id: id, on: on, now: Self.now)
            await changed()
            let open = details?.object("meta")
            if let meta = open?.text("id") == id ? open : args.text("type").map({ ["id": id, "type": $0, "name": args.string("name"), "poster": args.text("poster") ?? NSNull()] as JSON }) {
                tellStremioMark(meta, watched: on, inList: nil)
            }
            if let had, core.keepsStremio {
                Task { _ = try? await core.tellStremioRemoved(id: had.id, type: had.type, name: had.name, poster: had.poster, now: Self.now) }
            }
        case "videoWatched":
            // (up to here: the episode and every one before it, earlier seasons too; the one marked alone otherwise)
            let id = args.string("id"), on = args.bool("value")
            if args.bool("upTo") && on {
                _ = try? await core.phone.markWatchedUpTo(videoId: id, now: Self.now)
                // (the show's page is the one to tick: the pages stack, and the title open in the engine can be another
                // one by now, which left the episodes before it unticked until the show was opened again)
                let parts = id.split(separator: ":").map(String.init)
                if parts.count >= 3, parts.suffix(2).allSatisfy({ Int($0) != nil }) {
                    let show = parts.dropLast(2).joined(separator: ":")
                    if details?.object("meta")?.text("id") != show {
                        details = parse((try? await core.phone.open(type: "series", id: show)) ?? "{}")
                    }
                }
            } else if on {
                core.setWatched(id: id, on: true, now: Self.now)
                core.phone.moveOn(videos: [id], now: Self.now)
            } else {
                core.phone.markUnwatched(videoId: id, now: Self.now)
            }
            await changed()
        case "dismiss":
            // (Stremio's own Remove rewinds the title: done there too, so Lumen elsewhere drops it as well)
            if core.keepsStremio, let gone = core.continueWatching().first(where: { $0.id == args.string("id") }) {
                Task { _ = try? await core.tellStremioRemoved(id: gone.id, type: gone.type, name: gone.name, poster: gone.poster, now: Self.now) }
            }
            core.forget(id: args.string("id"), now: Self.now)
            await changed()
        case "fromStart":
            fromStart = args.bool("on") ? args.text("videoId") : nil
        case "play":
            play(link: args.string("link"))
        case "dx":
            let method = args.string("method")
            if method == "report.send" {
                guard let code = await sendReport(((args["args"] as? [Any])?.first as? String) ?? "") else { throw Failure(message: "The report couldn't be sent. Check you're online and signed in.") }
                return code
            }
            return await dx(method, (args["args"] as? [Any]) ?? [])
        case "settings": return LumenSettings.list(addons: (try? await core.phone.addonNames()) ?? [], owner: me.owner)
        case "saveSetting":
            LumenSettings.save(args.string("key"), args["value"])
            applySettings()
        case "updateSettings":
            // (Stremio's profile settings the screens still show: audio and subtitle languages)
            var kept = UserDefaults.standard.dictionary(forKey: "profileSettings") ?? [:]
            for (k, v) in args.object("changes") ?? [:] { kept[k] = v }
            UserDefaults.standard.set(kept, forKey: "profileSettings")
            tell("ctx", ctx)
        case "addonFromUrl":
            try installAddon(url: args.string("url"))
        case "addonInstall":
            try installAddon(url: args.string("transportUrl"))
        case "addonUninstall":
            uninstallAddon(url: args.string("transportUrl"))
        case "signOut": signOut()
        case "dispatch":
            // (a catalog's next page; the Library has no pages here)
            if args.string("field") == "discover", let last = lastDiscover, last.bool("nextPage"), let request = last.object("request") {
                await loadDiscover(request, skip: last.int("skip"), previous: last.objects("items"))
            }
        // (Stremio's page's own: nothing to do without it)
        case "go", "loadRange", "signIn": break
        default: break
        }
        return nil
    }

    private var fromStart: String?

    private func load(_ args: JSON) async -> Any? {
        let a = args.object("args") ?? [:]
        switch args.string("field") {
        case "board":
            tell("ctx", ctx)
            tell("continue_watching_preview", parse(core.phone.continueWatching()))
            if let board = try? await core.phone.board() { lastBoard = parse(board); tell("board", lastBoard) }
        case "meta_details":
            let meta = a.object("metaPath")
            guard let type = meta?.text("type"), let id = meta?.text("id") else { return nil }
            details = parse((try? await core.phone.open(type: type, id: id)) ?? "{}")
            tell("meta_details", details)
            if let stream = a.object("streamPath"), let video = stream.text("id") {
                core.phone.loadStreams(type: type, videoId: video, again: false)
                followStreams()
            }
        case "search":
            let extra = (a["extra"] as? [Any]) ?? []
            let query = extra.compactMap { $0 as? [Any] }.first { ($0.first as? String) == "search" }?.last as? String ?? ""
            if let found = try? await core.phone.search(query: query) { tell("search", parse(found)) }
        case "library":
            tell("library", ["items": myListTitles()])
        case "installed_addons":
            tellInstalledAddons()
        case "discover":
            if let request = a.object("request") { await loadDiscover(request, skip: 0, previous: []) }
        default: break
        }
        return nil
    }

    /** The title's details again as each addon answers (Lumen's title page waits on them to pick a stream) */
    private func followStreams() {
        streamsPoll?.cancel()
        streamsPoll = Task { @MainActor in
            // (only when something changed: every read redrew the whole title page, three times a second, which froze
            // an older iPad while the addons answered)
            var last = ""
            for _ in 0..<80 {
                try? await Task.sleep(for: .milliseconds(350))
                if Task.isCancelled { return }
                let text = core.phone.details()
                if text != last {
                    last = text
                    details = parse(text)
                    tell("meta_details", details)
                }
                let groups = details?.objects("streams") ?? []
                if !groups.isEmpty, groups.allSatisfy({ $0.string("state") != "Loading" }) { return }
            }
        }
    }

    private func dx(_ method: String, _ args: [Any]) async -> Any? {
        switch method {
        case "phone.viewers": return parse(core.phone.viewers())
        case "viewers.select":
            core.chooseProfile(id: args.first as? String ?? "")
            save()
            tell("viewers", parse(core.phone.viewers()))
            tell("continue_watching_preview", parse(core.phone.continueWatching()))
            _ = picksAnswer()
            // (Home's cards carry My List and watched marks: made again for this profile)
            Task { if let board = try? await core.phone.board() { lastBoard = parse(board); tell("board", lastBoard) } }
        case "phone.marks":
            return ["library": myListTitles().map { $0.string("id") }, "watched": Array(core.watchedIds())] as JSON
        case "phone.myList":
            let items = myListTitles()
            return items.isEmpty ? [Any]() : [["name": "My List", "items": items] as JSON]
        // Profiles, synced (the TV's viewers.*)
        case "viewers.add":
            _ = core.addProfile(name: text(args, 0), colour: text(args, 1), now: Self.now)
            tell("viewers", parse(core.phone.viewers())); await changed()
        case "viewers.rename":
            core.renameProfile(id: text(args, 0), name: text(args, 1), now: Self.now)
            tell("viewers", parse(core.phone.viewers())); await changed()
        case "viewers.recolour":
            core.recolourProfile(id: text(args, 0), colour: text(args, 1), now: Self.now)
            tell("viewers", parse(core.phone.viewers())); await changed()
        case "viewers.remove":
            core.removeProfile(id: text(args, 0), now: Self.now)
            tell("viewers", parse(core.phone.viewers())); await changed()
        // Taste, Home's layout and ratings: synced values, per profile, as on the TV
        case "phone.taste": return core.value(key: "taste:" + text(args, 0)).flatMap(parse)
        case "phone.setTaste":
            if args.count > 1, let t = args[1] as? JSON { core.setValue(key: "taste:" + text(args, 0), jsonText: Json.encode(t), now: Self.now); await changed() }
        case "phone.layout": return core.value(key: "homeLayout:" + core.viewer).flatMap(parse)
        case "homeLayout.save":
            if let l = args.first as? JSON { core.setValue(key: "homeLayout:" + core.viewer, jsonText: Json.encode(l), now: Self.now); await changed() }
        case "phone.ratings": return core.value(key: "ratings:" + core.viewer).flatMap(parse) ?? JSON()
        case "phone.rating":
            let r = core.value(key: "ratings:" + core.viewer).flatMap(parse)?[text(args, 0)]
            return ((r as? NSNumber)?.intValue).flatMap { (1...10).contains($0) ? $0 : nil }
        case "phone.setRating":
            let id = text(args, 0)
            let score = number(args, 1).map(Int.init) ?? 0
            guard !id.isEmpty else { return nil }
            var map = core.value(key: "ratings:" + core.viewer).flatMap(parse) ?? JSON()
            if (1...10).contains(score) { map[id] = score } else { map[id] = nil }
            core.setValue(key: "ratings:" + core.viewer, jsonText: Json.encode(map), now: Self.now)
            picksMemo[core.viewer] = nil
            _ = picksAnswer()
            await changed()
        // Top Picks from the sync server, as the TV's picksAnswer
        case "phone.picks": return picksAnswer()
        case "phone.aiSearch":
            let q = text(args, 0).trimmingCharacters(in: .whitespaces)
            if q.count < 3 { return [Any]() }
            guard core.signedIn, let answer = try? await core.ask(viewer: core.viewer, prompt: q) else { return nil }
            return parse(answer)?["titles"] as? [Any]
        case "phone.billboard":
            // (Lumen's billboard came from its picks: until they're ported, the first row's titles with art,
            // with My List and watched marks for whoever's watching now)
            let first = lastBoard?.objects("catalogs").first { !$0.objects("items").isEmpty }
            let watched = core.watchedIds()
            return (first?.objects("items") ?? []).prefix(8).map { t -> JSON in
                var t = t
                t["inLibrary"] = core.inMyList(id: t.string("id"))
                t["watched"] = watched.contains(t.string("id"))
                return t
            }
        // Match my internet speed: the networks the engine has learnt
        case "phone.networks": return Json.decode((try? await core.phone.networks()) ?? "[]") ?? [Any]()
        case "phone.networkSample":
            if let mbps = number(args, 0) { core.phone.networkSample(mbps: mbps) }
            return true
        case "phone.setNetwork":
            let c = (args.count > 1 ? args[1] as? JSON : nil) ?? JSON()
            core.phone.setNetwork(id: text(args, 0), name: c["name"] as? String, cap: Int32((c["cap"] as? NSNumber)?.intValue ?? -1), relearn: c.bool("relearn"))
            save(); return true
        case "phone.forgetNetwork":
            core.phone.forgetNetwork(id: text(args, 0)); save(); return true
        // A film's editions (Theatrical, Director's Cut…)
        case "phone.versions": return Json.decode(core.phone.versions()) ?? [Any]()
        case "phone.chooseVersion":
            let v = text(args, 0)
            core.phone.chooseVersion(edition: v.isEmpty ? nil : v)
            return true
        // Lumen 2's plugin extras, ported (Extras.swift): TMDB, Cinemeta, Kitsu and Wikipedia
        case "phone.cast":
            return await Extras.cast(text(args, 0), text(args, 1), names: (args.count > 2 ? args[2] as? [Any] : nil) ?? [])
        case "phone.person": return await Extras.person(id: text(args, 0), name: text(args, 1))
        case "phone.filmmaker": return await Extras.filmmaker(id: text(args, 0), name: text(args, 1))
        case "phone.franchise":
            return await Extras.franchise(id: text(args, 0), seeds: (args.count > 1 ? args[1] as? [Any] : nil)?.compactMap { $0 as? String } ?? [])
        case "phone.connections": return await Extras.connections((args.first as? [Any])?.compactMap { $0 as? String } ?? [])
        case "phone.faces": return await Extras.faces(args.first as? [Any] ?? [])
        case "phone.related":
            return await Extras.related(text(args, 0), text(args, 1), genres: (args.count > 2 ? args[2] as? [Any] : nil)?.compactMap { $0 as? String } ?? [])
        case "phone.describe": return await Extras.describe(args.first as? [Any] ?? [])
        case "phone.reviews":
            let type = text(args, 0), id = text(args, 1)
            let scores = core.signedIn && id.hasPrefix("tt") ? (try? await core.scores(id: id, type: type)).flatMap(parse) : nil
            return await Extras.reviews(type, id, scores: scores)
        case "phone.movieRelease": return parse((try? await core.movieRelease(id: text(args, 0), now: Int64(Date().timeIntervalSince1970 * 1000))) ?? "{}")
        case "phone.animeSeasons": return await Extras.animeSeasons(text(args, 0))
        case "phone.airing":
            let cw = parse(core.phone.continueWatching())?.objects("items") ?? []
            return await Extras.airing(myListTitles() + cw)
        case "phone.calendar": return [Any]()
        // (Top Picks and Because you watched come from the sync server now: phone.picks)
        case "phone.forYou": return ["items": [Any]()] as JSON
        // (Watch stats aren't kept by Lumen 3: the screen says they're off)
        case "phone.stats": return nil
        case "phone.shuffle": return true
        case "phone.realPicture": return false
        // (an account's own things are on the sync server, not this phone: nothing to carry between accounts)
        case "phone.accountData": return JSON()
        case "phone.useAccountData": return true
        case "report.send": return await sendReport(text(args, 0))
        case "phone.streams": return parse(core.phone.streams())
        case "phone.play":
            guard let index = args.first as? Int ?? (args.first as? NSNumber)?.intValue else { return nil }
            return await link(index, own: args.count > 2 && (args[2] as? Bool) == true)
        case "phone.source":
            guard let index = number(args, 0).map(Int.init),
                  let s = try? await core.phone.source(index: Int32(index), own: args.count > 1 && (args[1] as? Bool) == true) else { return nil }
            return parse(s)
        case "phone.alternatives":
            return parse(core.phone.alternatives(nowMbps: number(args, 0) ?? 0))
        case "phone.lighter":
            return Json.decode(core.phone.lighter(mbps: number(args, 0) ?? 0, nowMbps: number(args, 1) ?? 0))
        case "phone.previewSource":
            return (args.first as? String).flatMap { core.phone.previewSource(videoId: $0) }.flatMap(parse)
        case "phone.probe":
            return number(args, 0).flatMap { core.phone.probe(index: Int32($0)) }.flatMap(parse)
        case "phone.reject":
            return number(args, 0).map { core.phone.reject(index: Int32($0)) }
        case "phone.noAnswer":
            return number(args, 0).map { core.phone.noAnswer(index: Int32($0)) }
        // Search's studios and people, and a studio's page: the engine's TMDB search, the same as the TV and the phones
        case "phone.searchMore":
            return Json.decode((try? await core.phone.searchMore(query: text(args, 0), tmdbKey: Self.tmdbKey)) ?? "{}") ?? JSON()
        case "phone.studio":
            return Json.decode((try? await core.phone.studio(id: Int32(number(args, 0) ?? 0), tmdbKey: Self.tmdbKey)) ?? "{}") ?? JSON()
        case "subtitlesAhead":
            core.phone.subtitlesAhead(type: text(args, 0), videoId: text(args, 1))
            return true
        case "skipSegments":
            guard args.count >= 3, let type = args[0] as? String, let meta = args[1] as? String, let video = args[2] as? String else { return [Any]() }
            return Json.decode((try? await core.phone.skipSegments(type: type, metaId: meta, videoId: video)) ?? "[]")
        default: return nil
        }
        return nil
    }

    private func text(_ args: [Any], _ i: Int) -> String { args.count > i ? (args[i] as? String ?? "") : "" }

    // MARK: - Top Picks (the TV's picksAnswer)

    /** Each profile's last picks from the sync server, and when they came */
    private var picksMemo: [String: (at: Int64, answer: JSON)] = [:]
    private var picksAsking: Set<String> = []
    private var picksFailed: Int64 = 0

    /**
     * The picks for whoever's watching: the last ones at once (stale when older than half an hour, or partial), and
     * fresh ones asked for meanwhile, told as "picks" when they come. A profile with no history gets none, said as
     * not stale, so Home offers the taste screens; one with history waits for the server (stale), as the TV does.
     */
    private func picksAnswer() -> JSON {
        let v = core.viewer
        let memo = picksMemo[v]
        let hasRatings = !(core.value(key: "ratings:" + v).flatMap(parse) ?? [:]).isEmpty
        let history = !core.watchedIds().isEmpty || !core.continueWatching().isEmpty || core.value(key: "taste:" + v) != nil || hasRatings
        if !history && memo == nil {
            let empty: JSON = ["rows": [Any](), "stale": false]
            tell("picks", empty)
            return empty
        }
        let fresh = memo.map { Self.now - $0.at < 30 * 60_000 && !$0.answer.bool("partial") } ?? false
        let resting = Self.now - picksFailed < 5 * 60_000
        if !fresh && !resting && core.signedIn && !picksAsking.contains(v) {
            picksAsking.insert(v)
            Task {
                defer { picksAsking.remove(v) }
                do {
                    guard let answer = parse(try await core.picks(viewer: v)) else { throw URLError(.cannotParseResponse) }
                    // (a partial answer with fewer rows doesn't replace a whole one)
                    let had = memo?.answer.objects("rows").count ?? 0
                    var stored = answer
                    if answer.bool("partial") && answer.objects("rows").count < had, var kept = memo?.answer { kept["partial"] = true; stored = kept }
                    picksMemo[v] = (Self.now, stored)
                    if v == core.viewer { tell("picks", ["rows": withoutTurnedDown(stored.objects("rows")), "stale": stored.bool("partial")].merging(newFilms(stored)) { $1 }) }
                } catch {
                    picksFailed = Self.now
                }
            }
        }
        let current: JSON = ["rows": withoutTurnedDown(memo?.answer.objects("rows") ?? []), "stale": !fresh].merging(newFilms(memo?.answer)) { $1 }
        tell("picks", current)
        return current
    }

    /** Picks without what this profile turned down (Not for Me, hidden) or has watched */
    /** The new films in series they've watched that came with the picks, without any watched or turned down since; empty if none came */
    private func newFilms(_ answer: JSON?) -> JSON {
        guard let films = answer?["newFilms"] as? [Any] else { return [:] }
        return ["newFilms": withoutTurnedDown([["items": films]]).first?.objects("items") ?? []]
    }

    private func withoutTurnedDown(_ rows: [JSON]) -> [JSON] {
        var out = Set(core.watchedIds())
        for h in (core.value(key: "hidden:" + core.viewer).flatMap { Json.decode($0) as? [Any] } ?? []).compactMap({ $0 as? JSON }) {
            if let id = h["id"] as? String, !id.isEmpty { out.insert(id) }
            // (Lumen kept some as {key: "movie:tt…"})
            if let key = h["key"] as? String, let tt = key.split(separator: ":", maxSplits: 1).last, tt.hasPrefix("tt") { out.insert(String(tt)) }
        }
        if out.isEmpty { return rows }
        return rows.compactMap { row in
            let left = row.objects("items").filter { !out.contains($0.string("id")) }
            guard !left.isEmpty else { return nil }
            var r = row; r["items"] = left; return r
        }
    }

    private func number(_ args: [Any], _ i: Int) -> Double? {
        guard args.count > i else { return nil }
        return (args[i] as? NSNumber)?.doubleValue ?? (args[i] as? Double) ?? (args[i] as? Int).map(Double.init)
    }

    // MARK: - Playing

    /** The subtitle language a video starts in (Lumen took Stremio's, English unless changed); it shows only when the audio isn't in it */
    static let subtitleLanguage = "eng"

    /** A link that carries the stream itself (Lumen's PlayedLinks keeps it to play the same stream again) */
    private func link(_ index: Int, own: Bool) async -> String? {
        guard let s = try? await core.phone.source(index: Int32(index), own: own), var source = parse(s) else {
            onToast?("This stream couldn't play: TorBox doesn't have it ready.")
            return nil
        }
        let meta = details?.object("meta")
        source["videoId"] = details?.object("selected")?.object("streamPath")?.text("id") ?? meta?.text("id") ?? ""
        source["metaId"] = meta?.text("id") ?? ""
        source["type"] = meta?.text("type") ?? "movie"
        source["name"] = meta?.text("name") ?? ""
        source["poster"] = meta?.text("poster") ?? NSNull()
        source["background"] = meta?.text("background") ?? NSNull()
        return "lumos:" + Data(Json.encode(source).utf8).base64EncodedString()
    }

    private func play(link: String) {
        Task { await start(link: link) }
    }

    private func start(link: String) async {
        guard link.hasPrefix("lumos:"), let data = Data(base64Encoded: String(link.dropFirst(6))),
              let source = Json.decode(String(decoding: data, as: UTF8.self)) as? JSON else {
            onToast?("This stream couldn't play.")
            return
        }
        let video = source.string("videoId")
        let metaId = source.string("metaId")
        let videos = (details?.object("meta")?.text("id") == metaId ? details?.object("meta")?.objects("videos") : nil) ?? []
        let now = videos.firstIndex { $0.string("id") == video }
        let episode = now.map { videos[$0] }
        let next = now.flatMap { i in videos.dropFirst(i + 1).first { ($0["season"] as? Int ?? 0) > 0 } }
        var start = 0.0
        if fromStart != video, let p = core.resumeOf(id: metaId), p.video == video { start = p.position * 1000 }
        fromStart = nil
        var payload: JSON = [
            "url": source.string("url"),
            "headers": source.object("headers") ?? [:],
            "title": source.string("name"),
            "videoId": video,
            "hash": source.text("play") ?? metaId,
            "startMs": start,
        ]
        if let e = episode { payload["subtitle"] = "S\(e["season"] ?? 0) E\(e["episode"] ?? 0)" + (e.string("title").isEmpty ? "" : " · \(e.string("title"))") }
        if let p = source.text("poster") { payload["poster"] = p }
        if let b = source.text("background") { payload["background"] = b }
        if let n = next {
            payload["next"] = ["id": n.string("id"), "title": "S\(n["season"] ?? 0) · E\(n["episode"] ?? 0) · \(n.string("title"))", "thumbnail": n.string("thumbnail")] as JSON
        }
        // Skip Intro and the credits (fetched ahead while the title's page is up: 1.5 s at most here), and subtitles (2 s)
        let type = source.string("type")
        let phone = core.phone
        async let skips = Self.within(1.5) { (try? await phone.skipSegments(type: type, metaId: metaId, videoId: video)) ?? "[]" }
        async let subtitles = Self.within(2.5) { (try? await phone.subtitles(type: type, videoId: video, language: Self.subtitleLanguage)) ?? "[]" }
        payload["skips"] = Json.decode(await skips ?? "[]") ?? [Any]()
        payload["subtitles"] = Json.decode(await subtitles ?? "[]") ?? [Any]()
        payload["subtitleLanguage"] = Self.subtitleLanguage
        // (Subtitle style and size, as the engine shapes them for every app)
        payload["subtitleStyle"] = Json.decode(LumenSettingDefs.shared.subtitleLook(style: LumenSettings.text("subtitleStyle"), size: LumenSettings.text("subtitleSize"))) ?? [String: Any]()
        payload["autoSkip"] = "off"
        payload["upNext"] = "10"
        playing = ["metaId": metaId, "type": source.string("type"), "name": source.string("name"), "poster": source.text("poster") ?? NSNull(), "videoId": video]
        onPlay?(Json.encode(payload))
    }

    /** [work]'s answer, or nil if it takes longer than [seconds] */
    private static func within(_ seconds: Double, _ work: @escaping @Sendable () async -> String) async -> String? {
        await withTaskGroup(of: String?.self) { group in
            group.addTask { await work() }
            group.addTask { try? await Task.sleep(for: .seconds(seconds)); return nil }
            let first = await group.next() ?? nil
            group.cancelAll()
            return first
        }
    }

    private var savedAt: Int64 = 0
    private var syncedAt: Int64 = 0
    private var stremioAt: Int64 = 0
    private var wasPaused = false

    /**
     * The player's place, every few seconds; as the TV keeps it: saved on the phone and synced every minute, told to
     * Stremio every three, and all at once as soon as it's paused (so another device picks up where this one is)
     */
    func progress(position: Double, duration: Double, paused: Bool = false) {
        guard let p = playing, duration > 0, position > 5 else { return }
        let now = Self.now
        core.saveProgress(id: p.string("metaId"), type: p.string("type"), video: p.string("videoId"), name: p.string("name"),
                          poster: p.text("poster"), position: position, duration: duration, now: now)
        let justPaused = paused && !wasPaused
        wasPaused = paused
        if justPaused || now - savedAt > 60_000 { savedAt = now; save() }
        if justPaused || now - syncedAt > 60_000 {
            syncedAt = now
            Task { _ = try? await core.syncNow(); save() }
        }
        if core.keepsStremio && (justPaused || now - stremioAt > 3 * 60_000) {
            stremioAt = now
            Task {
                _ = try? await core.tellStremio(id: p.string("metaId"), type: p.string("type"), video: p.string("videoId"), name: p.string("name"),
                                                poster: p.text("poster"), position: position, duration: duration, now: now)
            }
        }
    }

    /** The player closed: its place is kept, synced, and told to Stremio (while Lumen's in use) */
    func closed(position: Double, duration: Double) {
        guard let p = playing else { return }
        progress(position: position, duration: duration)
        playing = nil
        wasPaused = false
        // (an episode finished: on to the next one, as Up Next, as the TV does)
        if p.string("type") == "series", duration > 0, position / duration >= Lumos.companion.FINISHED {
            core.phone.moveOn(videos: [p.string("videoId")], now: Self.now)
        }
        save()
        Task {
            await syncNow()
            if core.keepsStremio, duration > 0, position > 5 {
                _ = try? await core.tellStremio(id: p.string("metaId"), type: p.string("type"), video: p.string("videoId"), name: p.string("name"),
                                                poster: p.text("poster"), position: position, duration: duration, now: Self.now)
            }
        }
    }

    // MARK: -

    private func normalizeAddonUrl(_ raw: String) -> String {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        if trimmed.lowercased().hasPrefix("stremio://") {
            return "https://" + String(trimmed.dropFirst("stremio://".count))
        }
        return trimmed
    }

    private func installAddon(url raw: String) throws {
        let normalized = normalizeAddonUrl(raw)
        let lower = normalized.lowercased()
        guard lower.hasPrefix("http://") || lower.hasPrefix("https://"),
              let parsed = URL(string: normalized), let host = parsed.host(), !host.isEmpty else {
            throw Failure(message: "Enter a valid addon manifest link.")
        }
        if !addons.contains(where: { $0.caseInsensitiveCompare(normalized) == .orderedSame }) {
            addons = addons + [normalized]
        }
        tellInstalledAddons()
    }

    private func uninstallAddon(url raw: String) {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        let normalized = normalizeAddonUrl(trimmed)
        let updated = addons.filter {
            $0.caseInsensitiveCompare(trimmed) != .orderedSame &&
            $0.caseInsensitiveCompare(normalized) != .orderedSame
        }
        if updated != addons {
            addons = updated
        }
        tellInstalledAddons()
    }

    private func addonDisplayName(_ url: String) -> String {
        guard let parsed = URL(string: url), let host = parsed.host(), !host.isEmpty else { return url }
        return host.hasPrefix("www.") ? String(host.dropFirst(4)) : host
    }

    private func tellInstalledAddons() {
        let items: [JSON] = addons.map { url in
            [
                "transportUrl": url,
                "id": url,
                "name": addonDisplayName(url),
                "description": url,
                "installed": true,
                "protected": false,
                "isProtected": false,
            ] as JSON
        }
        tell("installed_addons", ["items": items])
    }

    private func myListTitles() -> [JSON] {
        (parse(core.phone.myList())?.objects("items") ?? [])
    }

    private func changed() async {
        save()
        if let d = details?.object("meta"), let type = d.text("type"), let id = d.text("id") {
            details = parse((try? await core.phone.open(type: type, id: id)) ?? "{}")
            tell("meta_details", details)
        }
        tell("continue_watching_preview", parse(core.phone.continueWatching()))
        Task { _ = try? await core.syncNow(); save() }
    }

    private func tell(_ field: String, _ data: JSON?) {
        guard let data else { return }
        onState?(field, data)
    }

    private func parse(_ text: String) -> JSON? { Json.decode(text) as? JSON }

    static var now: Int64 { Int64(Date().timeIntervalSince1970 * 1000) }
}

/** The signed-in account as the screens see it: the owner's login has Manage Accounts and the advanced settings */
@MainActor @Observable
final class Me {
    var owner = UserDefaults.standard.bool(forKey: "owner") { didSet { UserDefaults.standard.set(owner, forKey: "owner") } }
    /** The Lumen login; "" when the account came from Stremio and has none yet, nil until known */
    var email: String? = UserDefaults.standard.string(forKey: "loginEmail") { didSet { UserDefaults.standard.set(email, forKey: "loginEmail") } }
    /** Asked for an account, not approved yet */
    var waiting = false
    var problem: String?
    /** Signed in with no streams set up: the TorBox key is asked for once */
    var needsStreams = false
}

/** Small secrets (the sync key, the TorBox key, the Stremio session) in the Keychain, this device only */
enum Keychain {
    private static let service = "com.harrythedingle.lumos"

    static func get(_ key: String) -> String? {
        let q: [String: Any] = [kSecClass as String: kSecClassGenericPassword, kSecAttrService as String: service,
                                kSecAttrAccount as String: key, kSecReturnData as String: true]
        var out: AnyObject?
        guard SecItemCopyMatching(q as CFDictionary, &out) == errSecSuccess, let data = out as? Data else { return nil }
        return String(data: data, encoding: .utf8)
    }

    static func set(_ key: String, _ value: String?) {
        let q: [String: Any] = [kSecClass as String: kSecClassGenericPassword, kSecAttrService as String: service, kSecAttrAccount as String: key]
        SecItemDelete(q as CFDictionary)
        guard let value, !value.isEmpty else { return }
        var add = q
        add[kSecValueData as String] = Data(value.utf8)
        add[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        SecItemAdd(add as CFDictionary, nil)
    }
}
