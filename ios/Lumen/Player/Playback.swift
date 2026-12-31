import AVFoundation
import Foundation
import GoogleCast
import MediaPlayer
import Observation
import UIKit

/**
 * One stream playing: what the page handed over (dxbi-tv.js's play payload), the player, and what
 * goes back to the page (watch progress, how it closed).
 */
@MainActor
@Observable
final class Playback: Identifiable {

    struct Segment {
        var type: String
        var start: Double
        var end: Double
        var label: String { type == "intro" ? "Skip Intro" : type == "recap" ? "Skip Recap" : "Skip Credits" }
    }

    struct Subtitle {
        var url: String
        var label: String
        var lang: String
        /** "stream": comes with this stream; "addon": a subtitle addon's search by title (may not fit) */
        var source: String
        /** The one to switch on as the video starts (in Stremio's subtitle language) */
        var start = false
    }

    /** How the picture fits the screen */
    enum Fit: String, CaseIterable {
        case fit = "Fit", fill = "Fill", stretch = "Stretch"
        var gravity: AVLayerVideoGravity { self == .fit ? .resizeAspect : self == .fill ? .resizeAspectFill : .resize }
    }

    let id = UUID()
    let payload: JSON
    let mpv: MPV
    @ObservationIgnored let pip: PictureInPicture
    @ObservationIgnored private weak var stremio: Stremio?

    let title: String
    let subtitle: String
    let accent: UIColor
    let segments: [Segment]
    let autoSkip: String
    let nextTitle: String?
    let nextArt: URL?
    let upNextSeconds: Int
    let subtitles: [Subtitle]

    // what the screen shows (copied from mpv as it changes)
    var position: Double = 0
    var duration: Double = 0
    /** How far the video's loaded (seconds into it), for the seek bar's lighter part ahead of the playhead */
    var buffered: Double = 0
    var paused = false
    var buffering = true
    /** The first picture is playing: the loading screen over the player goes */
    var ready = false
    @ObservationIgnored private var readyFrom: Double?
    /** The playing file's real picture width has been told to the page (once per file: a "4K" that's 1080p) */
    @ObservationIgnored private var pictureTold = false
    var speed: Double = 1
    var tracks: [MPV.Track] = []
    var fit = Fit.fit {
        didSet { mpv.gravity(fit.gravity) }
    }
    var flash: String?
    /** It buffered while playing: the speed it was really getting, and lighter streams that fit it */
    var slow: (mbps: Double, options: [StreamOption])?
    /** The subtitle line Lumen draws (text subtitles), and how it looks (Stremio's subtitle settings) */
    var subtitleLine = ""
    let subtitleStyle: JSON
    /** The Streams button's list */
    var alternatives: [StreamGroup] = []
    /** The stats panel: shown, and what it shows (read every second while it's open) */
    var showStats = false {
        didSet { if showStats { readStats() } }
    }
    var stats: Stats?

    struct Stats {
        var format = "", size = "", fps = "", decoder = "", hdr = false
        var needMbps = 0.0, netMbps = 0.0, ahead = 0.0, dropped = 0, droppedRecently = 0, avsync = 0.0, stalls = 0
        /** What's holding it back, if anything */
        var verdict: (text: String, ok: Bool) {
            if droppedRecently >= 5 || decoder == "Software" {
                return ("The device: \(droppedRecently) frames dropped in 10 s\(decoder == "Software" ? ", decoding in software" : "")", false)
            }
            let starved = ahead < 5 && netMbps > 0 && needMbps > 0 && netMbps < needMbps * 1.2
            if starved || stalls > 0 && ahead < 10 {
                let rates = netMbps > 0 && needMbps > 0 ? ": \(Int(netMbps.rounded())) of \(Int(needMbps.rounded())) Mbps" : ""
                return ("The network\(rates). Try a lighter stream", false)
            }
            return ("Playing smoothly", true)
        }
    }
    @ObservationIgnored private var dropHistory: [(Date, Int)] = []
    @ObservationIgnored private var stallCount = 0
    @ObservationIgnored private var compositing = false
    private static let textCodecs: Set<String> = ["subrip", "srt", "webvtt", "mov_text", "text", "microdvd", "subviewer", "jacosub", "mpl2", "realtext", "sami", "vplayer", "pjs", "stl"]
    /** When the picture started moving (a resumed video starts far in: its position says nothing) */
    @ObservationIgnored private var playingSince: Date?
    /** It's been playing a few seconds: waiting for the network now is a stall, not the start */
    private var settledIn: Bool { playingSince.map { Date().timeIntervalSince($0) > 5 } ?? false }
    /** How far it's gone about stalls: 0 nothing yet, 1 and 2 buffering more, 3 lighter streams offered */
    @ObservationIgnored private var stallStep = 0

    @ObservationIgnored private var timer: Timer?
    @ObservationIgnored private var lastReport: Date = .distantPast
    @ObservationIgnored private var skipped: Set<String> = []
    @ObservationIgnored private var closing = false
    @ObservationIgnored private var artwork: MPMediaItemArtwork?
    @ObservationIgnored private var tracksTask: Task<Void, Never>?
    @ObservationIgnored private var pendingTracks: [MPV.Track] = []
    @ObservationIgnored private var stalledSince: Date?
    @ObservationIgnored private var subtitlesDecided = false
    /** The seek bar's picture of where it's going (a second mpv, opened when scrubbing starts) */
    @ObservationIgnored private(set) var thumbs: SeekPreview?
    /** What the server gave while the buffer was filling (Mbit/s, once a second): the network's real speed */
    @ObservationIgnored private var speedReadings: [Double] = []
    @ObservationIgnored private var offeredLighter = false

    /** Another screen playing it (an Apple TV or a Chromecast): the phone's the remote meanwhile */
    var remote: (any RemoteScreen)?
    /** Opening Apple's player for AirPlay (it's checking the file can go) */
    @ObservationIgnored private var airPlayOpening = false
    /** The AirPlay device that only took the sound (a speaker): not tried again until the route changes */
    @ObservationIgnored private var soundOnlyRoute: String?
    /** The stream playing now (switching streams changes it), for handing to another screen and back */
    @ObservationIgnored private var streamURL = ""
    @ObservationIgnored private var streamHeaders: [String: String] = [:]

    /** A past race (its key in the engine's Replays): its place is kept in Sports, and it has no list of other streams */
    var race: String? { payload.text("race") }

    /** A Live TV channel (its id): no saved place, previews, other streams or Up Next; closing hands it back to LiveTV */
    var live: String? { payload.text("live") }
    /** Live TV: the programme on when it started (its times), and whether the channel keeps catch-up to rewind into */
    var liveProgramme: (start: Date, end: Date)?
    var liveCatchup = false
    /** Live TV from catch-up: the moment the stream starts at (nil: live). The seek bar and ±10 show while it's set */
    var catchupFrom: Date?

    init(payload: JSON, stremio: Stremio) {
        self.payload = payload
        self.stremio = stremio
        subtitleStyle = payload.object("subtitleStyle") ?? [:]
        title = payload.string("title")
        subtitle = payload.string("subtitle")
        if payload.double("programmeStart") > 0, payload.double("programmeEnd") > 0 {
            liveProgramme = (Date(timeIntervalSince1970: payload.double("programmeStart") / 1000), Date(timeIntervalSince1970: payload.double("programmeEnd") / 1000))
        }
        liveCatchup = payload.bool("catchupChannel")
        if payload.double("catchupFrom") > 0 { catchupFrom = Date(timeIntervalSince1970: payload.double("catchupFrom") / 1000) }
        accent = UIColor(hex: payload.string("accent")) ?? UIColor(red: 0.9, green: 0.04, blue: 0.08, alpha: 1)
        segments = payload.objects("skips").compactMap { o in
            let type = o.string("type")
            guard ["intro", "recap", "credits"].contains(type) else { return nil }
            return Segment(type: type, start: o.double("start"), end: o.isNull("end") ? -1 : o.double("end", -1))
        }
        autoSkip = payload.text("autoSkip") ?? "off"
        let next = payload.object("next")
        nextTitle = next?.text("title")
        nextArt = next?.text("thumbnail").flatMap(URL.init(string:))
        upNextSeconds = next == nil ? 0 : Int(payload.text("upNext") ?? "10") ?? 0
        subtitles = payload.objects("subtitles").compactMap { s in
            guard let url = s.text("url") else { return nil }
            return Subtitle(url: url, label: s.text("label") ?? s.string("lang"), lang: s.string("lang"), source: s.text("source") ?? "addon", start: s.bool("start"))
        }
        let player = MPV()
        mpv = player
        pip = PictureInPicture(mpv: player)
        start()
    }

    /**
     * The app's sound as a video player's: only then is it Now Playing (lock screen, Control Centre).
     * Checked every second while it plays: the web page underneath can change it (to ambient sound,
     * which mixes with others and isn't Now Playing)
     */
    private func claimSound() {
        let session = AVAudioSession.sharedInstance()
        guard session.category != .playback || session.mode != .moviePlayback || !session.categoryOptions.isEmpty else { return }
        try? session.setCategory(.playback, mode: .moviePlayback, options: [])
        try? session.setActive(true)
    }

    private func start() {
        claimSound()
        try? AVAudioSession.sharedInstance().setActive(true)
        UIApplication.shared.isIdleTimerDisabled = true
        UIApplication.shared.beginReceivingRemoteControlEvents()
        mpv.onChange = { [weak self] in self?.update() }
        mpv.onLoaded = { [weak self] in self?.loaded() }
        mpv.onEnd = { [weak self] ended, error in
            guard let self else { return }
            if ended { self.finish(ended: true, next: self.nextTitle != nil && self.upNextSeconds > 0) }
            else { self.finish(ended: false, error: error) }
        }
        let headers = (payload.object("headers") ?? [:]).compactMapValues { $0 as? String }
        streamURL = payload.string("url")
        streamHeaders = headers
        if let size = payload.object("subtitleStyle")?.double("size"), size > 0 { mpv.subtitleScale(size / 100) }
        mpv.gravity(fit.gravity)
        // (after a stream switch, exactly where the other one was)
        let start = live != nil ? 0 : stremio?.resumePoint(for: payload.string("videoId")) ?? payload.double("startMs") / 1000
        if live == nil { thumbs = SeekPreview(url: payload.string("url"), headers: headers) }
        // (a lighter stream of the same video for the previews, when there is one; not for a download)
        if payload.text("offline") == nil, live == nil, race == nil {
            let videoId = payload.string("videoId")
            Task { [weak self] in
                if let light = await self?.stremio?.previewSource(videoId: videoId) {
                    self?.thumbs?.useLight(url: light.url, headers: light.headers)
                }
            }
        }
        // (a debrid link already followed goes straight to its file: RedirectMemory)
        mpv.load(RedirectMemory.target(payload.string("url")) ?? payload.string("url"), start: start, headers: headers, audioLanguage: payload.text("audioLanguage") ?? showId.flatMap { ShowChoices.get($0)?.audio }, subtitleLanguage: payload.text("subtitleLanguage"))
        timer = Timer.scheduledTimer(withTimeInterval: 1, repeats: true) { [weak self] _ in
            MainActor.assumeIsolated { self?.tick() }
        }
        remoteCommands()
        nowPlaying()
        loadArtwork()
        // An Apple TV or Chromecast already chosen: straight there
        Casting.shared.playback = self
        if let session = Casting.shared.castSession { cast(to: session) }
        else if let route = Casting.shared.airPlayRoute { airPlay(to: route) }
    }

    /**
     * Another stream of the same video, in this player at this second (the Streams button, or lighter
     * ones offered after stalls): the other file opens where this one was, nothing closes
     */
    /**
     * Live TV: the same channel from another point, in this player: catch-up of what's on from [from], or live again
     * (nil). The stream starts at its own beginning.
     */
    func retune(url: String, headers: [String: String], from: Date?, programme: (start: Date, end: Date)?) {
        catchupFrom = from
        if let programme { liveProgramme = programme }
        position = 0
        duration = 0
        streamURL = url
        streamHeaders = headers
        mpv.property("cache-pause-wait", "1")
        mpv.load(url, start: 0, headers: headers, audioLanguage: payload.text("audioLanguage"), subtitleLanguage: payload.text("subtitleLanguage"))
        if paused { toggle() }
        show(from == nil ? "Back to live" : "From \(LiveTV.clock(from!))")
    }

    func switchTo(url: String, headers: [String: String], label: String) {
        let at = position
        slow = nil
        offeredLighter = false
        stallCount = 0
        stallStep = 0
        stalledSince = nil
        playingSince = nil
        dropHistory = []
        alternatives = []
        subtitlesDecided = false
        compositing = false
        pictureTold = false
        streamURL = url
        streamHeaders = headers
        if let remote {
            // (on the TV: the TV gets the other stream)
            let name = remote.name
            endRemote(resume: false)
            if remote is CastScreen, let session = Casting.shared.castSession { position = at; cast(to: session) }
            else { position = at; airPlay(to: name) }
            show(label.isEmpty ? "Switching stream" : "Switching to \(label)")
            return
        }
        mpv.property("cache-pause-wait", "1")
        mpv.load(url, start: at, headers: headers, audioLanguage: payload.text("audioLanguage"), subtitleLanguage: payload.text("subtitleLanguage"))
        thumbs?.change(url: url, headers: headers)
        show(label.isEmpty ? "Switching stream" : "Switching to \(label)")
    }

    /** The Streams list, from the page (again when the button's opened: the list may have grown) */
    func loadAlternatives() {
        guard live == nil, race == nil else { return }
        let size = mpv.number("file-size") ?? 0
        let nowMbps = size > 0 && duration > 0 ? size * 8 / duration / 1e6 : 0
        Task {
            let groups = await stremio?.alternatives(nowMbps: nowMbps) ?? []
            // (a new list while the menu's open redraws it under the finger)
            let ids = { (g: [StreamGroup]) in g.map { [$0.title] + $0.options.map { String($0.index) } } }
            if !closing, ids(groups) != ids(alternatives) { alternatives = groups }
        }
    }

    private func loaded() {
        Task {
            // (once the file's size is known, and again when slower addons have answered)
            try? await Task.sleep(for: .seconds(3))
            loadAlternatives()
            try? await Task.sleep(for: .seconds(30))
            loadAlternatives()
        }
        // (listed, not shown: decideSubtitles turns one on only if the audio needs it)
        for s in subtitles { mpv.addSubtitle(s.url, title: s.label, lang: s.lang, start: false) }
    }

    private func update() {
        guard remote == nil else { return }
        // (only what changed: each change redraws what shows it, open menus included)
        if position != mpv.position { position = mpv.position }
        if duration != mpv.duration { duration = mpv.duration }
        // (whole seconds: the seek bar only needs to move when it's loaded a little more)
        let loaded = mpv.cachedUntil.rounded(.down)
        if buffered != loaded { buffered = loaded }
        if paused != mpv.paused { paused = mpv.paused; nowPlaying() }
        if buffering != mpv.buffering { buffering = mpv.buffering }
        if speed != mpv.speed { speed = mpv.speed; nowPlaying() }
        if tracks != mpv.tracks, pendingTracks != mpv.tracks { settleTracks() }
        // Text subtitles (SRT, WebVTT: forced ones, the addons') Lumen draws over the picture. Styled ones
        // (ASS) and pictures (Blu-ray, DVD) need mpv, which then repaints every frame to draw them
        let shown = mpv.tracks.first { $0.type == "sub" && $0.selected }
        let mpvDraws = shown.map { !Self.textCodecs.contains($0.codec.lowercased()) } ?? false
        if mpvDraws != compositing {
            compositing = mpvDraws
            mpv.property("avfoundation-composite-osd", mpvDraws ? "yes" : "no")
            mpv.property("sub-visibility", mpvDraws ? "yes" : "no")
        }
        let line = shown != nil && !mpvDraws ? mpv.subtitleText : ""
        if line != subtitleLine { subtitleLine = line }
        if mpv.pipShowing != pip.active { mpv.pipShowing = pip.active }
        pip.refresh()
        autoSkipIfDue()
        if mpv.started, !mpv.buffering, playingSince == nil { playingSince = Date() }
        // (playing isn't yet showing: the picture layer is a moment behind the decoder, so it waits until
        // the video has played most of a second, and the loading screen doesn't lift onto a black screen)
        if !ready, mpv.started, !mpv.buffering {
            let from = readyFrom ?? mpv.position
            readyFrom = from
            if mpv.position - from >= 0.8 { ready = true; Log.note("playing (the first picture)") }
        }
        if ready, !pictureTold, playingSince != nil, let w = mpv.number("video-params/w"), w > 0 {
            pictureTold = true
            stremio?.realPicture(width: w)
        }
        if mpv.stalled { if stalledSince == nil, settledIn, Date().timeIntervalSince(mpv.lastSeek) > 4 { stallCount += 1 }; stalledSince = stalledSince ?? Date() } else { stalledSince = nil }
        if !subtitlesDecided, mpv.started { decideSubtitles() }
        replayCheck()
    }

    // MARK: - Going back a little

    /**
     * Back a little (the back-10 button, a double tap on the left, the keyboard, the lock screen): English subtitles over
     * the bit gone back over, in case a line was missed, then back to how they were once it's past where it was, as the
     * Apple TV app does. Not when full subtitles are on already, nor for more than a minute back. (Lumen TV does the same.)
     */
    func back(_ seconds: Double = 10) {
        if remote != nil { seek(by: -seconds); return }
        let from = mpv.position
        mpv.seek(by: -seconds)
        replaySubtitles(from: from, to: max(0, from - seconds))
    }

    @ObservationIgnored private var replayUntil: Double?
    /** The subtitles before (nil: off), and the track put up for the bit gone back over */
    @ObservationIgnored private var replayBefore: Int?
    @ObservationIgnored private var replayTrack: Int?

    private func replaySubtitles(from: Double, to: Double) {
        guard from - to <= 60, from > to else { return }
        if let until = replayUntil { replayUntil = max(until, from); return }
        let subs = mpv.tracks.filter { $0.type == "sub" }
        let shown = subs.first { $0.selected }
        if let shown, !Self.isForced(shown) { return }
        // the video's own English first (made for this release, so in time), else a subtitle file's
        let english = subs.filter { !Self.isForced($0) && ["en", "eng", "english", ""].contains($0.lang.lowercased()) }
        guard let pick = english.first(where: { !$0.external && !$0.lang.isEmpty }) ?? english.first(where: { !$0.external }) ?? english.first else { return }
        replayBefore = shown?.id
        replayTrack = pick.id
        replayUntil = from
        Log.note("subtitles over the \(Int(from - to)) s gone back: \(pick.title)")
        mpv.select("sub", pick.id)
    }

    /** Past where it was (or the subtitles changed in the menu meanwhile): back as it was */
    private func replayCheck() {
        guard let until = replayUntil else { return }
        let showing = mpv.tracks.first { $0.type == "sub" && $0.selected }?.id
        if showing != replayTrack, Date().timeIntervalSince(mpv.lastSeek) > 1.5 {
            // (chosen in the menu: theirs, left as it is)
            replayUntil = nil
            return
        }
        if mpv.position >= until + 1.5 {
            replayUntil = nil
            mpv.select("sub", replayBefore)
        }
    }

    /** A forced track: flagged so, or named so ("Forced", "Foreign", "FRC") */
    static func isForced(_ t: MPV.Track) -> Bool {
        t.forced || t.title.range(of: #"\b(forced|foreign|frc)\b"#, options: [.regularExpression, .caseInsensitive]) != nil
    }

    /**
     * Subtitles are off unless the audio needs them. mpv starts forced ones (foreign-language lines)
     * itself, and full ones in the viewer's language when the audio's in another. On top of that: a
     * subtitle addon's track for audio in another language, and nothing (but forced) when the audio
     * doesn't say what language it is.
     */
    private func decideSubtitles() {
        let current = mpv.tracks
        guard let audio = current.first(where: { $0.type == "audio" && $0.selected }) else { return }
        // What the viewer chose in an earlier episode comes first
        if let show = showId, let choice = ShowChoices.get(show) {
            applyShowChoice(choice, tracks: current, audio: audio)
            return
        }
        let wanted = Set([payload.text("subtitleLanguage") ?? "", "eng", "en", "english"].filter { !$0.isEmpty })
        let addon = subtitles.first { $0.start }
        // (an addon's file is fetched after the video opens: it's given a few seconds to arrive)
        let arrived = addon.map { a in current.contains { $0.file == a.url } } ?? true
        guard arrived || position > 8 else { return }
        subtitlesDecided = true
        let shown = current.first { $0.type == "sub" && $0.selected }
        if audio.lang.isEmpty {
            if let shown, !shown.forced { mpv.select("sub", nil) }
        } else if !wanted.contains(audio.lang.lowercased()), shown == nil,
                  let a = addon, let track = current.first(where: { $0.file == a.url }) {
            mpv.select("sub", track.id)
        }
    }

    // MARK: - Choices per show

    /** The show an episode belongs to: "tt1234" from "tt1234:2:5" (a film has none) */
    private var showId: String? {
        payload.string("videoId").wholeMatch(of: /(.+):\d+:\d+/).map { String($0.1) }
    }

    /** A track chosen from the menu or the keyboard: chosen again for the show's next episodes */
    func choose(_ type: String, _ track: MPV.Track?) {
        mpv.select(type, track?.id)
        guard let show = showId else { return }
        var choice = ShowChoices.get(show) ?? ShowChoices.Choice()
        if type == "audio" {
            choice.audio = track?.lang
        } else {
            choice.subtitles = track.map { $0.lang.isEmpty ? $0.title : $0.lang } ?? "off"
            choice.forced = track?.forced ?? false
        }
        ShowChoices.set(show, choice)
    }

    /** The show's earlier choices, on this episode (an addon's subtitle file gets a few seconds to arrive) */
    private func applyShowChoice(_ choice: ShowChoices.Choice, tracks current: [MPV.Track], audio: MPV.Track) {
        if let lang = choice.audio, !lang.isEmpty, audio.lang != lang,
           let other = current.first(where: { $0.type == "audio" && $0.lang == lang }) {
            mpv.select("audio", other.id)
        }
        guard let wanted = choice.subtitles else { subtitlesDecided = true; return }
        if wanted == "off" {
            subtitlesDecided = true
            if current.contains(where: { $0.type == "sub" && $0.selected }) { mpv.select("sub", nil) }
            return
        }
        let subs = current.filter { $0.type == "sub" && ($0.lang == wanted || $0.title == wanted) }
        // the same kind (forced or full), from the video before an addon's
        let match = subs.first { $0.forced == choice.forced && !$0.external } ?? subs.first { $0.forced == choice.forced } ?? subs.first
        guard let match else {
            if position > 8 { subtitlesDecided = true }
            return
        }
        subtitlesDecided = true
        if !match.selected { mpv.select("sub", match.id) }
    }

    /** The keyboard's ↑ and ↓: mpv's own volume (the device's stays where it is) */
    func changeVolume(by step: Double) {
        let now = min(max((mpv.number("volume") ?? 100) + step, 0), 100)
        mpv.property("volume", String(format: "%.0f", now))
        if mpv.text("mute") == "yes" { mpv.property("mute", "no") }
        show("Volume \(Int(now))%")
    }

    func toggleMute() {
        let muted = mpv.text("mute") == "yes"
        mpv.property("mute", muted ? "no" : "yes")
        show(muted ? "Sound on" : "Muted")
    }

    /** Subtitles on or off from the keyboard: on is the show's language, else the viewer's, else English */
    func toggleSubtitles() {
        let subs = subtitleTracks
        if subs.contains(where: \.selected) {
            choose("sub", nil)
            show("Subtitles off")
            return
        }
        let remembered = showId.flatMap { ShowChoices.get($0)?.subtitles }.flatMap { $0 == "off" ? nil : $0 }
        let langs = [remembered, payload.text("subtitleLanguage"), "eng", "en"].compactMap { $0 }.filter { !$0.isEmpty }
        let full = subs.filter { !$0.forced }
        guard let pick = langs.lazy.compactMap({ l in full.first { $0.lang == l || $0.title == l } }).first ?? full.first else {
            show("No subtitles for this video")
            return
        }
        choose("sub", pick)
        show("Subtitles: \(trackLabel(pick))")
    }

    private func trackLabel(_ t: MPV.Track) -> String {
        let name = Locale.current.localizedString(forLanguageCode: t.lang) ?? t.lang
        return t.title.isEmpty || t.title == t.lang ? name : "\(name) · \(t.title)"
    }

    /** What the stats panel shows, from mpv */
    private func readStats() {
        var s = Stats()
        s.format = (mpv.text("video-format") ?? "").uppercased()
        let w = Int(mpv.number("video-params/w") ?? 0), h = Int(mpv.number("video-params/h") ?? 0)
        s.size = w > 0 ? "\(w)×\(h)" : ""
        if let fps = mpv.number("container-fps") ?? mpv.number("estimated-vf-fps"), fps > 0 { s.fps = String(format: "%.3g fps", fps) }
        // (mpv says which decoder once the first frame's out: before that it's not known)
        let hw = mpv.text("hwdec-current") ?? ""
        s.decoder = !mpv.started ? "" : hw.isEmpty || hw == "no" ? "Software" : "Hardware"
        s.hdr = ["pq", "hlg"].contains(mpv.text("video-params/gamma") ?? "")
        let size = mpv.number("file-size") ?? 0
        let bitrate = (mpv.number("video-bitrate") ?? 0) + (mpv.number("audio-bitrate") ?? 0)
        s.needMbps = bitrate > 0 ? bitrate / 1e6 : size > 0 && duration > 0 ? size * 8 / duration / 1e6 : 0
        s.netMbps = (mpv.number("cache-speed") ?? 0) * 8 / 1e6
        s.ahead = mpv.number("demuxer-cache-duration") ?? 0
        s.dropped = Int((mpv.number("frame-drop-count") ?? 0) + (mpv.number("decoder-frame-drop-count") ?? 0))
        let now = Date()
        dropHistory.append((now, s.dropped))
        dropHistory.removeAll { now.timeIntervalSince($0.0) > 10 }
        s.droppedRecently = s.dropped - (dropHistory.first?.1 ?? s.dropped)
        s.avsync = mpv.number("avsync") ?? 0
        s.stalls = stallCount
        stats = s
    }

    /**
     * A real stall (playing a while, not just after a seek, not a download): first it
     * waits for more before carrying on, 15 seconds (5 when the connection is clearly quicker than the
     * stream needs: over 3 times its bitrate), which rides out a slow patch. Stalling
     * again after that (or at the second stall when the server is clearly slower than the stream needs),
     * it offers lighter streams that fit the speed mpv is really getting from the server.
     */
    private func offerLighterIfStalling() {
        guard !offeredLighter, let since = stalledSince, Date().timeIntervalSince(since) >= 1.5,
              settledIn, Date().timeIntervalSince(mpv.lastSeek) > 4,
              payload.text("offline") == nil, stallStep < stallCount else { return }
        stallStep = stallCount
        // (bytes a second while it's catching up: all the server can give)
        let mbps = (mpv.number("cache-speed") ?? 0) * 8 / 1e6
        let size = mpv.number("file-size") ?? 0
        let nowMbps = size > 0 && duration > 0 ? size * 8 / duration / 1e6 : 0
        let tooSlow = mbps > 0 && nowMbps > 0 && mbps < nowMbps * 0.8
        if stallStep == 1 || (stallStep == 2 && !tooSlow) {
            // (the quickest reading of this connection: now, or the high ones from earlier in this video)
            let best = max(mbps, speedReadings.isEmpty ? 0 : speedReadings.sorted()[speedReadings.count * 3 / 4])
            let wait = nowMbps > 0 && best > nowMbps * 3 ? 5 : 15
            mpv.property("cache-pause-wait", String(wait))
            show("Buffering \(wait) seconds ahead to keep it smooth")
            return
        }
        offeredLighter = true
        guard live == nil, race == nil else { return }
        Task {
            let options = await stremio?.lighter(mbps: mbps, nowMbps: nowMbps) ?? []
            guard !closing else { return }
            slow = (mbps, options)
        }
    }

    private func tick() {
        guard !closing else { return }
        if let remote { followRemote(remote) }
        if !paused { claimSound() }
        if remote == nil { offerLighterIfStalling() }
        if showStats { readStats() }
        // (only while it's filling the buffer: with the buffer full it reads nothing, and that's no speed)
        if settledIn, !paused, payload.text("offline") == nil, (mpv.number("demuxer-cache-duration") ?? 999) < 40,
           let speed = mpv.number("cache-speed"), speed > 40_000, speedReadings.count < 1800 {
            speedReadings.append(speed * 8 / 1e6)
        }
        // Stremio's watch progress, every few seconds
        if Date().timeIntervalSince(lastReport) > 5, mpv.started, live == nil {
            lastReport = Date()
            stremio?.progress(position: position, duration: duration, paused: paused)
        }
        nowPlaying()
    }

    // MARK: - Skip intro, up next

    /** The intro, recap or credits playing now */
    var segment: Segment? {
        segments.first { s in position >= s.start && position < (s.end > 0 ? s.end : duration) - 1 && !(s.type == "credits" && nextTitle != nil) }
    }

    func skip() {
        guard let s = segment else { return }
        skipped.insert("\(s.type)\(s.start)")
        if s.end > 0 { seek(to: s.end) } else { finish(ended: true, next: nextTitle != nil) }
    }

    private func autoSkipIfDue() {
        guard autoSkip != "off", let s = segment, !skipped.contains("\(s.type)\(s.start)") else { return }
        if autoSkip == "all" || (autoSkip == "intro" && s.type != "credits") { skip() }
    }

    /** The end credits of an episode with another after it: Up Next shows (from the credits, or the last seconds) */
    var upNextDue: Bool {
        guard nextTitle != nil, upNextSeconds > 0, duration > 60 else { return false }
        // (credits are in the second half: a time from the start of the episode is wrong data, and Up Next showed at once)
        if let credits = segments.first(where: { $0.type == "credits" && $0.start > duration / 2 && $0.start < duration }) { return position >= credits.start }
        return duration - position <= Double(upNextSeconds) + 20
    }

    func playNext() { finish(ended: true, next: true) }

    // MARK: - Subtitles and sound

    /**
     * The first list straight away; changes after that once they stop coming. Subtitle files arrive one
     * by one for a while after the start, and each change redrew an open subtitle menu, jumping it about
     */
    private func settleTracks() {
        guard !tracks.isEmpty else { tracks = mpv.tracks; return }
        // (only a list not already waited for: every tick of the clock asked again, and it never settled)
        pendingTracks = mpv.tracks
        tracksTask?.cancel()
        tracksTask = Task {
            try? await Task.sleep(for: .seconds(1.5))
            if !Task.isCancelled { tracks = mpv.tracks }
        }
    }

    var audioTracks: [MPV.Track] { tracks.filter { $0.type == "audio" } }
    var subtitleTracks: [MPV.Track] { tracks.filter { $0.type == "sub" } }

    /** Where a subtitle comes from: in the video, with this stream, or a subtitle addon's guess */
    func source(of track: MPV.Track) -> String {
        guard track.external else { return "video" }
        return subtitles.first { $0.url == track.file }?.source ?? "addon"
    }

    // MARK: - From the page (controls)

    func control(_ c: JSON) {
        switch c.string("cmd") {
        case "play": play()
        case "pause": pause()
        case "seek": seek(to: c.double("ms") / 1000)
        case "rate": setSpeed(c.double("rate", 1))
        case "close": finish(ended: false)
        case "toast": show(c.string("text"))
        default: break
        }
    }

    func show(_ text: String) {
        flash = text
        Task { @MainActor in
            try? await Task.sleep(for: .seconds(2.5))
            if flash == text { flash = nil }
        }
    }

    // MARK: - Lock screen and Control Centre

    private func nowPlaying() {
        var info: [String: Any] = [
            MPMediaItemPropertyTitle: subtitle.isEmpty ? title : subtitle,
            MPMediaItemPropertyArtist: subtitle.isEmpty ? "" : title,
            MPMediaItemPropertyPlaybackDuration: duration,
            MPNowPlayingInfoPropertyElapsedPlaybackTime: position,
            MPNowPlayingInfoPropertyPlaybackRate: paused ? 0 : speed,
        ]
        if let artwork { info[MPMediaItemPropertyArtwork] = artwork }
        MPNowPlayingInfoCenter.default().nowPlayingInfo = info
    }

    /** The title's poster, for the lock screen and Control Centre */
    private func loadArtwork() {
        // the poster, else the backdrop (a download's are on the phone)
        let urls = [payload.text("poster"), payload.text("background")].compactMap { $0 }.compactMap { link -> URL? in
            link.hasPrefix("/") ? URL(fileURLWithPath: link) : URL(string: link)
        }
        guard !urls.isEmpty else { return }
        Task {
            for attempt in 0..<2 {
                for url in urls {
                    if let image = await Self.picture(url) {
                        artwork = Self.artwork(image)
                        nowPlaying()
                        return
                    }
                }
                if attempt == 0 { try? await Task.sleep(for: .seconds(3)) }
            }
        }
    }

    /** The picture, at most 1000 pixels across (iOS drops an artwork it finds too big) */
    nonisolated private static func picture(_ url: URL) async -> UIImage? {
        let data: Data
        if url.isFileURL {
            guard let d = try? Data(contentsOf: url) else { return nil }
            data = d
        } else {
            var request = URLRequest(url: url, timeoutInterval: 15)
            request.setValue("image/jpeg,image/png,image/*", forHTTPHeaderField: "Accept")
            guard let (d, response) = try? await URLSession.shared.data(for: request),
                  ((response as? HTTPURLResponse)?.statusCode ?? 200) < 400 else { return nil }
            data = d
        }
        guard let image = UIImage(data: data), image.size.width > 0, image.size.height > 0 else { return nil }
        let scale = min(1, 1000 / max(image.size.width * image.scale, image.size.height * image.scale))
        let size = CGSize(width: (image.size.width * image.scale * scale).rounded(), height: (image.size.height * image.scale * scale).rounded())
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        format.opaque = true
        return UIGraphicsImageRenderer(size: size, format: format).image { _ in image.draw(in: CGRect(origin: .zero, size: size)) }
    }

    /**
     * (iOS asks for the picture from its own thread: the closure mustn't belong to the main one.)
     * Drawn at the size it asks for
     */
    nonisolated private static func artwork(_ image: UIImage) -> MPMediaItemArtwork {
        MPMediaItemArtwork(boundsSize: image.size) { @Sendable asked in
            guard asked.width > 0, asked.height > 0, asked != image.size else { return image }
            let fit = min(asked.width / image.size.width, asked.height / image.size.height)
            let size = CGSize(width: max(1, (image.size.width * fit).rounded()), height: max(1, (image.size.height * fit).rounded()))
            let format = UIGraphicsImageRendererFormat()
            format.scale = 1
            return UIGraphicsImageRenderer(size: size, format: format).image { _ in image.draw(in: CGRect(origin: .zero, size: size)) }
        }
    }

    private func remoteCommands() {
        let center = MPRemoteCommandCenter.shared()
        for command in [center.playCommand, center.pauseCommand, center.togglePlayPauseCommand, center.skipForwardCommand,
                        center.skipBackwardCommand, center.changePlaybackPositionCommand] {
            command.isEnabled = true
        }
        center.playCommand.addTarget { [weak self] _ in self?.play(); return .success }
        center.pauseCommand.addTarget { [weak self] _ in self?.pause(); return .success }
        center.togglePlayPauseCommand.addTarget { [weak self] _ in self?.toggle(); return .success }
        center.skipForwardCommand.preferredIntervals = [10]
        center.skipBackwardCommand.preferredIntervals = [10]
        center.skipForwardCommand.addTarget { [weak self] e in self?.seek(by: (e as? MPSkipIntervalCommandEvent)?.interval ?? 10); return .success }
        center.skipBackwardCommand.addTarget { [weak self] e in self?.back((e as? MPSkipIntervalCommandEvent)?.interval ?? 10); return .success }
        center.changePlaybackPositionCommand.addTarget { [weak self] e in
            if let e = e as? MPChangePlaybackPositionCommandEvent { self?.seek(to: e.positionTime) }
            return .success
        }
        if nextTitle != nil {
            center.nextTrackCommand.isEnabled = true
            center.nextTrackCommand.addTarget { [weak self] _ in self?.playNext(); return .success }
        }
    }

    private func clearRemoteCommands() {
        let center = MPRemoteCommandCenter.shared()
        for command in [center.playCommand, center.pauseCommand, center.togglePlayPauseCommand, center.skipForwardCommand,
                        center.skipBackwardCommand, center.changePlaybackPositionCommand, center.nextTrackCommand] {
            command.removeTarget(nil)
        }
        center.nextTrackCommand.isEnabled = false
        MPNowPlayingInfoCenter.default().nowPlayingInfo = nil
    }

    // MARK: - Kept after closing

    /** Taken back after it was closed (HeldPlayback): playing again, where it was unless Play asked for elsewhere */
    func revive(startMs: Double) {
        closing = false
        claimSound()
        try? AVAudioSession.sharedInstance().setActive(true)
        UIApplication.shared.isIdleTimerDisabled = true
        UIApplication.shared.beginReceivingRemoteControlEvents()
        // Where it is now is the latest place: the page's can be older (a scrub back to the very start isn't recorded, so
        // it still had the place from before, and the player jumped back there). Only Start from the Beginning moves it
        if startMs <= 0 && position > 5 { mpv.seek(to: 0) }
        timer = Timer.scheduledTimer(withTimeInterval: 1, repeats: true) { [weak self] _ in
            MainActor.assumeIsolated { self?.tick() }
        }
        remoteCommands()
        nowPlaying()
        mpv.play()
        Log.note("player taken back from before, at \(Int(position)) s")
    }

    // MARK: - Playing, here or on another screen

    func play() { if let remote { remote.play(); paused = false } else { mpv.play() } }
    func pause() { if let remote { remote.pause(); paused = true } else { mpv.pause() } }
    func toggle() { paused ? play() : pause() }
    func seek(to seconds: Double) {
        if let remote { remote.seek(to: seconds); position = seconds } else { mpv.seek(to: seconds) }
    }
    func seek(by seconds: Double) {
        if let remote { seek(to: max(0, min(position + seconds, duration > 0 ? duration : .infinity))) } else { mpv.seek(by: seconds) }
    }
    /** (a TV plays at its own speed) */
    func setSpeed(_ rate: Double) { if remote == nil { mpv.setSpeed(rate) } }

    /** What the other screen says, once a second */
    private func followRemote(_ r: any RemoteScreen) {
        let p = r.position
        if p > 0 || live != nil { position = p }
        if r.duration > 0, r.duration != duration { duration = r.duration }
        if r.paused != paused { paused = r.paused }
        if r.buffering != buffering { buffering = r.buffering }
    }

    /**
     * AirPlay picked (or already on as it starts): Apple's player sends it to the Apple TV, from here.
     * Files Apple's player can't open (MKV and the like) stay on the phone with the sound on the TV,
     * for Screen Mirroring to show; a speaker takes only the sound, so it stays here too
     */
    func airPlay(to name: String) {
        guard remote == nil, !airPlayOpening, soundOnlyRoute != name, !closing else { return }
        airPlayOpening = true
        let at = position, url = RedirectMemory.target(streamURL) ?? streamURL, headers = streamHeaders
        Task {
            defer { airPlayOpening = false }
            guard let asset = await AirPlayScreen.open(url: url, headers: headers, live: live != nil), !closing, remote == nil,
                  Casting.shared.airPlayRoute == name else {
                if !closing, Casting.shared.airPlayRoute == name {
                    soundOnlyRoute = name
                    show("This file can't AirPlay on its own: use Screen Mirroring for the picture")
                    Log.note("AirPlay: Apple's player can't open this stream (sound only to \(name))")
                }
                return
            }
            let screen = AirPlayScreen(asset: asset, name: name, start: live != nil ? 0 : at)
            handOff(to: screen)
            // (a speaker: Apple's player never goes external, and the phone carries on)
            try? await Task.sleep(for: .seconds(4))
            if remote === screen, !screen.external {
                soundOnlyRoute = name
                endRemote()
            }
        }
    }

    /** A Chromecast connected: the stream goes to it (not a download: a Chromecast can't reach the phone's files) */
    func cast(to session: GCKCastSession) {
        guard remote == nil, !closing else { return }
        guard payload.text("offline") == nil else {
            show("Downloads can't play on a Chromecast")
            return
        }
        if !streamHeaders.isEmpty { Log.note("Chromecast: this stream needs headers the Chromecast can't send") }
        let screen = CastScreen(session: session, url: RedirectMemory.target(streamURL) ?? streamURL, live: live != nil,
                                title: title, subtitle: subtitle, poster: payload.text("poster") ?? payload.text("background"),
                                start: position, duration: duration)
        handOff(to: screen)
    }

    private func handOff(to screen: any RemoteScreen) {
        remote = screen
        screen.onEnd = { [weak self] ended, error in self?.remoteEnded(ended: ended, error: error) }
        // (the phone stops loading: the TV fetches it, and an IPTV line has one connection)
        mpv.command(["stop"])
        ready = true
        buffering = true
        pip.end()
        show("Playing on \(screen.name)")
        Log.note("playing on \(screen.name) at \(Int(position)) s")
    }

    private func remoteEnded(ended: Bool, error: String?) {
        if ended {
            finish(ended: true, next: nextTitle != nil && upNextSeconds > 0)
            return
        }
        let name = remote?.name ?? "the TV"
        if let error { Log.note("\(name) stopped: \(error)"); show("\(name) couldn't play this: back on the phone") }
        endRemote()
    }

    /** Back on the phone, where the TV was (paused: the TV just stopped) */
    func endRemote(resume: Bool = true) {
        guard let r = remote else { return }
        let at = live != nil ? 0 : (r.position > 0 ? r.position : position)
        r.stop()
        remote = nil
        guard resume, !closing else { return }
        Log.note("back on the phone at \(Int(at)) s")
        mpv.load(RedirectMemory.target(streamURL) ?? streamURL, start: at, headers: streamHeaders, audioLanguage: payload.text("audioLanguage"), subtitleLanguage: payload.text("subtitleLanguage"))
        if live == nil { mpv.pause() }
        show("Playing on this \(UIDevice.current.userInterfaceIdiom == .pad ? "iPad" : "iPhone")")
    }

    // MARK: - Closing

    func finish(ended: Bool, error: String? = nil, next: Bool = false) {
        guard !closing else { return }
        closing = true
        Log.note("player closed (ended: \(ended), next: \(next)\(error.map { ", error: \($0)" } ?? ""))")
        timer?.invalidate()
        let at = position, length = duration
        thumbs?.stop()
        let wasRemote = remote != nil
        remote?.stop()
        remote = nil
        if Casting.shared.playback === self { Casting.shared.playback = nil }
        // What this network really gave: a high reading (the 75th of 100), from enough of them
        if speedReadings.count >= 10 {
            let sorted = speedReadings.sorted()
            stremio?.networkSample(sorted[sorted.count * 3 / 4])
        }
        pip.end()
        // Closed by the viewer (not the end, not a failure): kept a few minutes, paused, with all it's downloaded, for Play
        // or Resume on the same stream to carry straight on (HeldPlayback)
        // (not Live TV: a paused channel still holds the provider's one connection)
        if !ended, error == nil, !next, ready, payload.text("offline") == nil, live == nil, !wasRemote {
            mpv.pause()
            HeldPlayback.hold(self, url: payload.string("url"))
        } else {
            mpv.quit()
        }
        UIApplication.shared.isIdleTimerDisabled = false
        clearRemoteCommands()
        try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
        stremio?.closed(position: at, duration: length, ended: ended, error: error, next: next)
    }
}

extension UIColor {
    convenience init?(hex: String) {
        var s = hex.trimmingCharacters(in: .whitespaces)
        guard s.hasPrefix("#") else { return nil }
        s.removeFirst()
        guard s.count == 6 || s.count == 8, let v = UInt64(s, radix: 16) else { return nil }
        let rgb = s.count == 8 ? v >> 8 : v
        self.init(red: CGFloat((rgb >> 16) & 0xff) / 255, green: CGFloat((rgb >> 8) & 0xff) / 255, blue: CGFloat(rgb & 0xff) / 255, alpha: 1)
    }
}

/** Audio and subtitles chosen for a show, kept on this device (the newest 300 shows) */
enum ShowChoices {
    struct Choice: Codable {
        /** The audio track's language */
        var audio: String?
        /** "off", or the subtitle track's language */
        var subtitles: String?
        var forced = false
        var at = Date()
    }

    private static let key = "lumen.showChoices"

    static func get(_ show: String) -> Choice? { all()[show] }

    static func set(_ show: String, _ choice: Choice) {
        var list = all()
        var c = choice
        c.at = Date()
        list[show] = c
        if list.count > 300 {
            for old in list.sorted(by: { $0.value.at < $1.value.at }).prefix(list.count - 300) { list[old.key] = nil }
        }
        UserDefaults.standard.set(try? JSONEncoder().encode(list), forKey: key)
    }

    private static func all() -> [String: Choice] {
        guard let data = UserDefaults.standard.data(forKey: key) else { return [:] }
        return (try? JSONDecoder().decode([String: Choice].self, from: data)) ?? [:]
    }
}

/**
 * A player closed by the viewer, kept paused for a few minutes with everything it had downloaded: closed by accident, or
 * gone back to the title's page for a moment, Play or Resume on the same stream takes it back and it carries on at once
 * (as Lumen TV's HeldPlayer). Anything else played, or the few minutes up, and it's let go.
 */
@MainActor
enum HeldPlayback {
    private static var kept: Playback?
    private static var url: String?
    private static var drop: Task<Void, Never>?

    static func hold(_ playback: Playback, url: String) {
        release()
        kept = playback
        self.url = url
        drop = Task {
            try? await Task.sleep(for: .seconds(180))
            if !Task.isCancelled { release() }
        }
        Log.note("player kept for 3 minutes")
    }

    /** The kept player, when it's playing [url]; anything else lets it go */
    static func take(url: String) -> Playback? {
        guard let p = kept else { return nil }
        let same = self.url == url
        drop?.cancel()
        kept = nil
        self.url = nil
        if same { return p }
        p.mpv.quit()
        return nil
    }

    static func release() {
        drop?.cancel()
        kept?.mpv.quit()
        kept = nil
        url = nil
    }
}
