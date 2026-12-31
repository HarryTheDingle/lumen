import SwiftUI
import LumosEngine

/**
 * A film or show, the Apple TV way: its art fills the top, darkened (no colour) under the logo, the
 * facts and Play on the left, who's in it on the right; then the seasons and episodes, the trailer,
 * related titles, the cast and About. The art stays put as the page scrolls up over it, fading away.
 */
struct TitleView: View {
    @Environment(Stremio.self) private var stremio
    @Environment(\.dismiss) private var dismiss
    var ref: TitleRef

    @State private var choices: StreamChoices?
    /** The versions its streams come in (Extended, Encore…), when more than one */
    @State private var versions: [StreamVersion] = []
    /** This page, among the title pages showing (see Stremio.titlePages) */
    @State private var pageToken = UUID()
    /** Play was pressed for this video: Lumen's pick plays as soon as it's sure */
    @State private var waitingFor: String?
    @State private var streamsOpen = false
    @State private var season: Int?
    @State private var related: [Title] = []
    /** The rest of a film's series (Harry Potter's other films), oldest first, with the series' name */
    @State private var series: (name: String, films: [Title])?
    /** Download's More: every stream, to download one */
    @State private var downloadsOpen = false
    /** A series' Download: episodes to tick, the size to choose */
    @State private var episodeDownload: EpisodePick?
    /** An episode's saved or saving button: Downloads */
    @State private var showDownloads = false
    /** An anime's other seasons (Kitsu keeps each as a show of its own), shown together on each */
    @State private var seasons: [AnimeSeason] = []
    @State private var reviews: Reviews?
    @State private var reviewsOpen = false
    /** Versions → What's Different? */
    @State private var versionsInfo = false
    @State private var moreText = false
    @State private var autoPlayed = false
    /** Started from Shuffle: Next episode carries on with random ones */
    @State private var shuffling = false
    @State private var userRating: Int?
    @State private var ratingSheetOpen = false
    /** The cast with photos (TMDB, with a key in Lumen settings), else nil */
    @State private var cast: [JSON]?
    /** The trailer, fading in over the art a moment after the page opens */
    @State private var preview = TrailerPreview.Controller()
    @State private var previewOn = false
    /** The art has scrolled away: the top bar's edge shows again */
    @State private var pastArt = false
    /** Lumen settings → Blur unwatched episodes */
    @State private var blurUnwatched = false
    /** Lumen settings → Play Trailers (nil until read) */
    @State private var playTrailers: Bool?
    /** The art at the top, chosen once the title's details are in and kept: it showed a stand-in, then swapped to another picture */
    @State private var backdrop: URL?

    /** The engine's open title, when it's this one (it holds one at a time: the page on top has it) */
    private var live: Details? { stremio.details?.metaId == ref.id ? stremio.details : nil }
    /** This page's own copy of its title, kept while another page has the engine (back to it, nothing greys out) */
    @State private var held: Details?
    private var details: Details? { live ?? held }
    /** Play pressed while the engine was on another title: started once it's back on this one */
    @State private var pendingStart: (videoId: String?, fromStart: Bool, shuffle: Bool)?
    /** A film's dates: not out yet (or only in cinemas), and what to say about it */
    @State private var release: (notOut: Bool, notice: String?)?
    @Environment(\.openURL) private var openURL
    /** The free UK apps that have it, once the addons have nothing */
    @State private var freeApps: [FreeUKApps.App] = []
    private var title: Title { details?.title ?? Title(id: ref.id, type: ref.type, name: ref.name) }
    private var current: StreamChoices? {
        guard let c = choices, let v = details?.videoId, c.videoId == v else { return nil }
        return c
    }

    /** The page and its top bar (body adds what it watches and opens: one expression was too much for the compiler) */
    private var page: some View {
        GeometryReader { g in
            ScrollView {
                VStack(alignment: .leading, spacing: 0) {
                    header(size: g.size)
                    VStack(alignment: .leading, spacing: 34) {
                        seasonsRow
                        if ref.type == "series" { episodes(width: g.size.width) }
                        trailers(width: g.size.width)
                        seriesRow
                        relatedRow
                        extras(width: g.size.width)
                        about
                    }
                    .padding(.vertical, 26)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .background(.black)
                }
            }
            .scrollIndicators(.hidden)
            // the art runs up behind the top bar, as on Apple TV: no band under the bar until the page moves
            .onScrollGeometryChange(for: Bool.self) { $0.contentOffset.y + $0.contentInsets.top > 24 } action: { _, past in
                pastArt = past
            }
            .scrollEdgeEffectHidden(!pastArt, for: .top)
            .ignoresSafeArea(edges: .top)
        }
        .background(Color.black.ignoresSafeArea())
        .navigationBarTitleDisplayMode(.inline)
        .toolbarBackgroundVisibility(.hidden, for: .navigationBar)
        .toolbar {
            if preview.playing {
                ToolbarItem(placement: .topBarTrailing) {
                    Button { preview.setMuted(!preview.muted) } label: {
                        Image(systemName: preview.muted ? "speaker.slash.fill" : "speaker.wave.2.fill")
                            .contentTransition(.symbolEffect(.replace))
                    }
                    .accessibilityLabel(preview.muted ? "Sound on" : "Sound off")
                }
            }
            ToolbarItem(placement: .topBarTrailing) {
                if let link = shareLink { ShareLink(item: link) { Image(systemName: "square.and.arrow.up") } }
            }
        }
    }

    var body: some View {
        page
        // the trailer: a moment after the page is ready (not on mobile data or Low Data Mode)
        // the art: the details' own, once they're in (before then, the page's art is black rather than a stand-in)
        .onChange(of: details?.title?.backdrop, initial: true) { _, url in
            if backdrop == nil, let url { backdrop = url }
        }
        .task(id: previewKey) {
            guard title.trailer != nil, playTrailers == true, !NetworkStatus.shared.saving, !previewOn else { return }
            try? await Task.sleep(for: .seconds(1.5))
            if !Task.isCancelled { previewOn = true }
        }
        // quiet while another page is on top, or a video plays
        .onDisappear {
            preview.pause()
            stremio.titlePages.removeAll { $0 == pageToken }
        }
        .onAppear {
            if previewOn { preview.resume() }
            stremio.titlePages.removeAll { $0 == pageToken }
            stremio.titlePages.append(pageToken)
        }
        // another title page took Stremio's one open title (this page's details went, and Play greyed out): this one's
        // again once it's the page showing
        .onChange(of: "\(stremio.titlePages.last == pageToken)-\(stremio.details?.metaId ?? "")") {
            guard stremio.titlePages.last == pageToken, stremio.details?.metaId != ref.id else { return }
            // (the episode it was on, so its streams come back with it: kept a while by the engine, not asked again)
            stremio.open(ref.type, ref.id, videoId: held?.videoId)
        }
        // the copy kept up to date while the engine's on this title
        .onChange(of: live.map { "\($0.state)|\($0.streamsKey)|\($0.videoId ?? "")|\($0.videos.filter(\.watched).count)|\($0.title?.inLibrary == true)" }, initial: true) {
            if let live, live.state == .ready { held = live }
        }
        .onChange(of: live?.state == .ready) { _, ready in
            guard ready, let p = pendingStart else { return }
            pendingStart = nil
            choices = nil
            start(p.videoId, fromStart: p.fromStart, shuffle: p.shuffle)
        }
        .onChange(of: stremio.playback != nil) { _, playing in
            if playing { preview.setMuted(true); preview.pause() } else { preview.resume() }
        }
        .sheet(isPresented: $streamsOpen) { streamsSheet }
        .sheet(isPresented: $downloadsOpen) { downloadSheet }
        .sheet(item: $episodeDownload) { pick in
            if let d = details {
                EpisodeDownloadSheet(details: d, current: current, start: pick, onPreview: { showEpisode($0) }, onChooseFile: {
                    episodeDownload = nil
                    Task {
                        // (one sheet at a time: the list once this one's gone)
                        try? await Task.sleep(for: .milliseconds(450))
                        downloadsOpen = true
                    }
                }, onDownload: { ids, size in
                    stremio.downloadEpisodes(ref.type, ref.id, ids, size: size)
                }, taken: takenEpisodes)
                .presentationDetents([.medium, .large])
                .presentationDragIndicator(.visible)
            }
        }
        .navigationDestination(isPresented: $showDownloads) { DownloadsView() }
        .sheet(isPresented: $reviewsOpen) { ReviewsView(title: title, reviews: reviews) }
        .sheet(isPresented: $versionsInfo) { VersionsInfoSheet(name: title.name, versions: versions) }
        .sheet(isPresented: $ratingSheetOpen) {
            RatingSheet(titleName: title.name, userRating: $userRating) { score in
                await stremio.setRating(score, for: ref.id, title: title)
            }
        }
        .task {
            let all = await stremio.settings()
            blurUnwatched = all.first { $0.key == "blurUnwatched" }?.value == "true"
            playTrailers = all.first { $0.key == "playTrailers" }?.value != "false"
        }
        .task(id: ref.id) {
            if stremio.details?.metaId != ref.id { stremio.open(ref.type, ref.id) }
            reviews = await stremio.reviews(ref.type, ref.id)
            userRating = await stremio.rating(for: ref.id)
        }
        .task(id: "\(ref.id)-\(details?.state == .ready)") {
            guard let d = details, d.state == .ready else { return }
            let names: [JSON] = d.directors.prefix(3).map { ["name": $0, "role": "Director"] } + d.cast.prefix(13).map { ["name": $0, "role": ""] }
            cast = await stremio.cast(ref.type, imdbId ?? "", names: names)
        }
        .task(id: ref.id) {
            guard ref.type == "movie" else { return }
            release = await stremio.movieRelease(ref.id)
        }
        .task(id: "\(ref.id)-free-\(available == false)") {
            guard available == false, !notOut else { return }
            freeApps = await FreeUKApps.find(type: ref.type, id: ref.id)
        }
        .task(id: ref.id) {
            guard ref.id.hasPrefix("kitsu:") else { return }
            seasons = await stremio.animeSeasons(ref.id)
        }
        .task(id: ref.id) {
            guard ref.type == "movie" else { return }
            series = await TmdbCollection.shared.series(of: ref.id)
        }
        .task(id: "\(ref.id)-related-\(details?.state == .ready)") {
            guard let d = details, d.state == .ready, related.isEmpty else { return }
            related = await stremio.related(ref.type, ref.id, genres: d.title?.genres ?? [])
        }
        // a series: the episode they're on, ready before Play is pressed
        .onChange(of: details?.state == .ready, initial: true) {
            guard let d = details, d.state == .ready, ref.type == "series" else { return }
            if season == nil { season = nextVideo(d)?.season ?? d.seasons.first }
            if d.videoId == nil, let v = nextVideo(d) { stremio.open(ref.type, ref.id, videoId: v.id) }
            if (ref.play || ref.fromStart || ref.shuffle) && !autoPlayed {
                autoPlayed = true
                start(ref.shuffle ? d.shuffled()?.id : nextVideo(d)?.id, fromStart: ref.fromStart, shuffle: ref.shuffle)
            }
        }
        .onChange(of: details?.state == .ready && ref.type != "series", initial: true) { _, ready in
            if ready && (ref.play || ref.fromStart) && !autoPlayed { autoPlayed = true; start(nil, fromStart: ref.fromStart) }
        }
        // The episode picked shows in its season (back from the player, the page picks the next one
        // when the last was finished: dxbi-engine.js afterPlaying)
        .onChange(of: details?.videoId) { _, id in
            guard let d = details, let v = d.videos.first(where: { $0.id == id }), let s = v.season else { return }
            season = s
        }
        // Next episode from the player: this page starts it, as Play does (once the page has come back from the player)
        .onChange(of: stremio.nextEpisode?.videoId, initial: true) {
            guard let n = stremio.nextEpisode, n.metaId == ref.id else { return }
            stremio.nextEpisode = nil
            Task {
                try? await Task.sleep(for: .seconds(1.3))
                start(n.videoId, shuffle: shuffling)
            }
        }
        // Lumen's reading of the streams, again as more addons answer
        .task(id: "\(details?.streamsKey ?? "")|\(live != nil)") {
            guard live?.videoId != nil else { return }  // (only the engine's own title: another page's streams would replace this one's)
            choices = await stremio.streams()
            versions = await stremio.versions()
            // The pick checked (its server asked for the file) and its skip times fetched while the page is read, once the
            // addons have answered or it's a ready one: Play then has nothing left to wait for
            if let c = current, let pick = c.picked, c.settled || c.sameAsLastTime || pick.instant, !NetworkStatus.shared.saving {
                stremio.probeAhead(pick)
                if let v = c.videoId { stremio.prefetchSkips(ref.type, ref.id, v) }
            }
            justPlayIfSure()
            updateLaunch()
        }
        // While Play waits for streams, every half second: ask again (nothing may have changed the stream
        // list's key), move the bar, and once the addons have had a few seconds, play the pick
        // The loading screen's gone (the player's up, or Play was cancelled): nothing's waiting to play any more. (Play
        // straight to the stream from last time left it set, and closing the player then played it again)
        .onChange(of: stremio.launch == nil) { _, gone in
            if gone { waitingFor = nil }
        }
        .task(id: waitingFor) {
            guard waitingFor != nil else { return }
            let began = Date()
            while !Task.isCancelled, waitingFor != nil, stremio.launch != nil {
                try? await Task.sleep(for: .milliseconds(250))
                if Task.isCancelled || waitingFor == nil || stremio.launch == nil { return }
                // (the stream from last time is starting: nothing else is, unless it won't play)
                if stremio.savedAttempt != nil { continue }
                if details?.videoId != nil, let fresh = await stremio.streams() { choices = fresh }
                if waitingFor == nil || stremio.launch == nil { return }
                justPlayIfSure()
                guard waitingFor != nil, stremio.launch != nil else { return }
                updateLaunch(waited: Date().timeIntervalSince(began))
                guard waitingFor != nil, stremio.launch?.failed == false else { return }
                // (checked while the rest answer, so Play needn't wait for it)
                if let pick = current?.picked, !NetworkStatus.shared.saving { stremio.probeAhead(pick) }
                if let c = current, let pick = c.picked, c.settled || Date().timeIntervalSince(began) > 6 || soonEnough(pick) {
                    // (the loading screen never hands over to the list: the best found plays, as on Lumen TV;
                    // on mobile data or Low Data Mode it offers a few, the smaller ones among them, right here)
                    if NetworkStatus.shared.saving { stremio.offerLaunch(dataChoices(c, pick)) } else { play(pick) }
                    return
                }
                if Date().timeIntervalSince(began) > 20 {
                    stremio.failLaunch("No streams found", "Your addons didn't answer in time.")
                    return
                }
            }
        }
    }

    // MARK: - Playing

    /** What Play starts: the episode last played if it was left part-way, the one after it if it was finished, else the first (the engine decides) */
    private func nextVideo(_ d: Details) -> Video? {
        guard ref.type == "series" else { return nil }
        if let id = d.nextVideoId, let v = d.videos.first(where: { $0.id == id }) { return v }
        return d.videos.first { $0.id == d.videoId } ?? d.videos.first { $0.id == d.resumeVideoId } ?? d.videos.first { ($0.season ?? 0) > 0 && !$0.upcoming } ?? d.videos.first
    }

    private func start(_ videoId: String?, fromStart: Bool = false, shuffle: Bool = false) {
        // (the engine's still on the page that was on top: this one's back in a moment, then it plays)
        guard live?.state == .ready else {
            pendingStart = (videoId, fromStart, shuffle)
            stremio.open(ref.type, ref.id, videoId: held?.videoId)
            return
        }
        let target = videoId ?? details?.videoId ?? ref.id
        stremio.startFromBeginning(target, on: fromStart)
        // (Shuffle carries on with random episodes after this one, Next episode included; any other Play ends it)
        shuffling = shuffle
        stremio.shuffling(ref.id, on: shuffle)
        if ref.type == "series", let videoId, videoId != details?.videoId {
            choices = nil
            stremio.open(ref.type, ref.id, videoId: videoId)
        }
        waitingFor = target
        // (always the loading screen, on mobile data too: … → Choose a Stream has the list)
        let video = details?.videos.first { $0.id == target }
        let line = video.flatMap { v in v.season.flatMap { s in v.episode.map { "S\(s), E\($0)" + (v.title.isEmpty ? "" : " · \(v.title)") } } }
        stremio.beginLaunch(title, episode: line, text: "Opening \(title.name)")
        stremio.onLaunchCancel = { waitingFor = nil }
        stremio.onLaunchChoose = { option in play(option) }
        stremio.onLaunchMore = {
            waitingFor = nil
            streamsOpen = true
        }
        // The stream played last time, in the last few hours: straight back to it (PlayedLinks); the page's own pick waits
        // behind it, for if it won't play
        stremio.savedAttempt = nil
        if !NetworkStatus.shared.saving, let link = PlayedLinks.get(target) {
            stremio.stepLaunch("Starting", progress: 0.88)
            stremio.playSaved(link, video: target)
            return
        }
        justPlayIfSure()
        updateLaunch()
    }

    /** For mobile data: the pick, then the smallest stream of each quality (4K, 1080p, 720p…), four at most */
    private func dataChoices(_ c: StreamChoices, _ pick: StreamOption) -> [StreamOption] {
        var out = [pick]
        let sized = c.items.filter { $0.size > 0 }
        for res in Array(Set(sized.map(\.res))).sorted(by: >) {
            guard out.count < 4, let small = sized.filter({ $0.res == res }).min(by: { $0.size < $1.size }), !out.contains(where: { $0.index == small.index }) else { continue }
            out.append(small)
        }
        return out
    }

    /**
     * Good enough not to wait for the slower addons: ready to play at once (cached) and 4K, or most addons have
     * answered. Waiting for every addon (or 6 seconds) made most of the time on the loading screen.
     */
    private func soonEnough(_ pick: StreamOption) -> Bool {
        guard pick.instant, let d = details, d.addonsAsked > 0 else { return false }
        // (or ready from the addon first in Stremio's order, once it's answered: a fallback like Easynews+ needn't be waited for)
        if d.firstAddonAnswered, !d.firstAddon.isEmpty, pick.addon == d.firstAddon { return true }
        return pick.res >= 2160 || d.addonsAnswered * 3 >= d.addonsAsked * 2
    }

    /** What the loading screen says while the streams come in */
    private func updateLaunch(waited: Double = 0) {
        guard waitingFor != nil, stremio.launch != nil else { return }
        guard let d = details, d.state == .ready else { return stremio.stepLaunch("Opening \(title.name)", progress: 0.1) }
        let found = current?.items.count ?? 0
        // (and a little more every second, so the bar never stands still while addons are slow)
        let progress = min(0.25 + 0.55 * (d.addonsAsked == 0 ? 0 : Double(d.addonsAnswered) / Double(d.addonsAsked)) + 0.01 * waited, 0.85)
        if let c = current, c.settled, c.picked == nil {
            if !c.items.isEmpty, c.items.allSatisfy(\.pending) {
                return stremio.failLaunch("Nothing's ready to play yet", "Its streams aren't cached: try … → Choose a Stream to download one to TorBox.")
            }
            return stremio.failLaunch("No streams found", "Your addons may not have this one yet.")
        }
        let addons = d.addonsAsked == 0 ? "Asking your addons" : found == 0 ? "\(d.addonsAnswered) of \(d.addonsAsked) addons answered" : "\(found) streams from \(d.addonsAnswered) of \(d.addonsAsked) addons"
        stremio.stepLaunch(
            "Finding the best stream",
            detail: [addons, internetText].compactMap { $0 }.joined(separator: " · "),
            progress: progress
        )
    }

    /** "Your internet: 120 Mbps", once Match my internet speed has measured it */
    private var internetText: String? {
        guard let s = current?.speed, s > 0 else { return nil }
        return "Your internet: \(Int(s)) Mbps"
    }

    /**
     * Just press Play (or the loading screen is up): the stream chosen last time plays at once, anything
     * else once every addon has answered
     */
    private func justPlayIfSure() {
        guard stremio.savedAttempt == nil, let c = current, c.justPlay || stremio.launch != nil, waitingFor == c.videoId, let pick = c.picked else { return }
        // (on mobile data or Low Data Mode the loading screen offers a choice instead: the loop above)
        guard !NetworkStatus.shared.saving else { return }
        if c.sameAsLastTime || c.settled { play(pick) }
    }

    private func play(_ option: StreamOption, in target: Stremio.Target = .player) {
        waitingFor = nil
        streamsOpen = false
        if stremio.launch != nil {
            let what = [option.quality, option.dv ? "Dolby Vision" : option.hdr ? "HDR" : nil].compactMap { $0 }.joined(separator: " · ")
            stremio.stepLaunch("Starting \(what)", detail: [option.provider, option.sizeText ?? "", option.mbpsText.map { "\($0) stream" } ?? "", internetText ?? "", option.source].filter { !$0.isEmpty && $0 != "Other" }.joined(separator: " · "), progress: 0.88)
        }
        stremio.play(option, in: target)
    }

    /** There's a saved place to go back to (the film's, or the episode Play would start's) */
    private var hasPlace: Bool {
        guard let d = details, d.resumeMs > 0 else { return false }
        if ref.type == "series" { return nextVideo(d)?.id == d.resumeVideoId }
        return d.resumeVideoId == ref.id
    }

    private var playLabel: String {
        guard let d = details else { return "Play" }
        if ref.type == "series", let v = nextVideo(d), let s = v.season, let e = v.episode {
            let resuming = v.id == d.resumeVideoId && d.resumeMs > 0
            return "\(resuming ? "Resume" : "Play") S\(s), E\(e)"
        }
        return d.resumeMs > 0 && d.resumeVideoId == ref.id ? "Resume" : "Play"
    }

    /** Choose a Stream (with the free UK apps when no addon has it) */
    private var streamsSheet: some View {
        StreamsSheet(choices: current, heading: title.name, subheading: episodeLine, onPlay: { option, target in
            play(option, in: target)
        }, onDownload: { option in
            queueTorBoxDownload(option)
        }, title: ref)
        .presentationDetents([.medium, .large])
        .presentationDragIndicator(.visible)
    }

    private func queueTorBoxDownload(_ option: StreamOption) {
        let label = [title.name, episodeLine].compactMap { $0 }.filter { !$0.isEmpty }.joined(separator: " · ")
        streamsOpen = false
        Task {
            let result = await stremio.queueTorBoxDownload(option, title: label.isEmpty ? title.name : label)
            switch result.status {
            case "queued":
                stremio.show("Downloading to TorBox…")
            case "already_cached":
                play(option)
            default:
                stremio.show(result.message)
            }
        }
    }

    /** Download: the same list, a tap downloads */
    private var downloadSheet: some View {
        StreamsSheet(choices: current, heading: title.name, subheading: [episodeLine, "Choose a file to download"].compactMap { $0 }.joined(separator: " · "), onPlay: { option, target in
            downloadsOpen = false
            play(option, in: target)
        }, tapTarget: .download)
        .presentationDetents([.medium, .large])
        .presentationDragIndicator(.visible)
    }

    /** The trailer's wait restarts when any of these change */
    private var previewKey: String { "\(ref.id)-preview-\(title.trailer ?? "")-\(playTrailers.map(String.init) ?? "")" }

    private var episodeLine: String? {
        guard let d = details, let v = d.videos.first(where: { $0.id == d.videoId }), let s = v.season, let e = v.episode else { return nil }
        return "S\(s), E\(e) · \(v.title)"
    }

    /** The title's IMDb id (tt…): Stremio's own id for most titles. (Its "imdb" link is the IMDb rating.) */
    private var imdbId: String? {
        ref.id.wholeMatch(of: /tt\d+/) != nil ? ref.id : nil
    }

    private var shareLink: URL? {
        imdbId.flatMap { URL(string: "https://www.imdb.com/title/\($0)/") }
    }

    // MARK: - The top: art, logo, Play

    /** Apple TV's: the art fills the top (most of the screen on an iPad); the details sit on it, low */
    private func artHeight(_ size: CGSize) -> CGFloat {
        size.width > 600 ? max(min(size.height * 0.8, size.width * 0.75), 520) : max(size.width * 1.35, 520)
    }

    private func header(size: CGSize) -> some View {
        let width = size.width
        let wide = width > 600
        let artHeight = artHeight(size)
        return ZStack(alignment: .bottom) {
            Color.clear.frame(width: width, height: artHeight)
            HStack(alignment: .bottom, spacing: 30) {
                info(wide: wide)
                    .frame(maxWidth: wide ? 520 : .infinity, alignment: .leading)
                // (wide only: on a phone the spacer's gap took 30 points from Play's line)
                if wide {
                    Spacer(minLength: 0)
                    credits.frame(maxWidth: 340, alignment: .leading)
                }
            }
            // (a little further in than the rows on a phone: the words over the picture need room from the edge)
            .padding(.horizontal, wide ? 44 : 28)
            .padding(.bottom, wide ? 50 : 26)
        }
        .frame(width: width)
        .background(alignment: .top) {
            // the page scrolls up over the art, which moves up at half its speed (parallax, as Apple TV's) and
            // fades as it's covered (and grows when the page is pulled down). Darkened, no colour: low and on the left, under the text
            // (the trailer plays under the art, which fades away once it's going: WebKit won't start a
            // video in a view that can't be seen)
            ZStack {
                // (black under everything: the art's place until it's in, never over the trailer)
                Rectangle().fill(.black)
                if previewOn, let trailer = title.trailer {
                    TrailerPreview(id: trailer, controller: preview)
                }
                if let backdrop {
                    Art(url: backdrop)
                        .transition(.opacity)
                        .opacity(preview.playing ? 0 : 1)
                    // (in slowly over the trailer's start; back at once when it stops)
                        .animation(preview.playing ? .easeIn(duration: 0.9) : .easeOut(duration: 0.25), value: preview.playing)
                }
            }
            .animation(.easeOut(duration: 0.3), value: backdrop)
                .frame(width: width, height: artHeight)
                .clipped()
                .overlay(LinearGradient(stops: [.init(color: .black.opacity(0.35), location: 0), .init(color: .clear, location: 0.22), .init(color: .clear, location: wide ? 0.42 : 0.3), .init(color: .black.opacity(wide ? 0.4 : 0.55), location: 0.6), .init(color: .black.opacity(wide ? 0.72 : 0.82), location: 0.8), .init(color: .black, location: 1)], startPoint: .top, endPoint: .bottom))
                .overlay(wide ? LinearGradient(colors: [.black.opacity(0.6), .clear], startPoint: .leading, endPoint: UnitPoint(x: 0.55, y: 0.5)) : nil)
                .visualEffect { content, proxy in
                    let y = proxy.frame(in: .scrollView(axis: .vertical)).minY
                    let covered = min(max(-y / (artHeight * 0.8), 0), 1)
                    return content
                        .scaleEffect(y > 0 ? 1 + y / artHeight : 1, anchor: .bottom)
                        .offset(y: y < 0 ? -y * 0.5 : 0)
                        .opacity(1 - covered * 0.9)
                }
        }
    }

    /** On the art's left: the logo, what it is, the story (the episode Play starts), the facts, Play */
    private func info(wide: Bool) -> some View {
        let video = details.flatMap(nextVideo)
        let label = video.flatMap { v in v.season.flatMap { s in v.episode.map { "S\(s), E\($0)" + (v.title.isEmpty ? "" : " · \(v.title)") } } }
        return TitleInfo(
            title: title, detailed: true, logoHeight: wide ? 120 : 100,
            episodeLabel: label, episodeText: video?.overview ?? (label == nil ? nil : title.description),
            more: $moreText, formats: formats, tag: watchedAll ? "Watched" : nil
        ) {
            // Rotten Tomatoes, the audience, Metacritic, IMDb: each its own mark and value (tap for the reviews)
            let order = ["tomatoes", "popcorn", "metacritic", "imdb"]
            let scores = (reviews?.scores ?? []).filter { order.contains($0.source) }.sorted { order.firstIndex(of: $0.source)! < order.firstIndex(of: $1.source)! }
            if !scores.isEmpty {
                Button { reviewsOpen = true } label: {
                    HStack(spacing: 12) {
                        ForEach(scores.prefix(4)) { s in
                            HStack(spacing: 5) {
                                ScoreMark(source: s.source, value: s.value)
                                Text(s.value).fontWeight(.semibold)
                            }
                        }
                    }
                    .lineLimit(1)
                }
                .buttonStyle(.plain)
            }
        } buttons: {
            VStack(alignment: .leading, spacing: 14) {
                buttons
                if !wide { credits }
            }
        }
    }

    /**
     * Seen all of it. Stremio marks a show watched once one episode has been, and a film as soon as it's been
     * on a while: so a show needs every episode that's out, and a film mustn't have a place to go back to
     */
    private var watchedAll: Bool {
        guard title.watched else { return false }
        guard ref.type == "series" else { return !hasPlace }
        let out = (details?.videos ?? []).filter { ($0.season ?? 0) > 0 && !$0.upcoming }
        return !out.isEmpty && out.allSatisfy(\.watched)
    }

    /** What the best stream offers, as small badges: 4K, Dolby Vision or HDR, Dolby Atmos, IMAX */
    private var formats: [String] {
        guard let p = current?.picked else { return [] }
        return [p.res >= 2160 ? "4K" : nil, p.dv ? "Dolby Vision" : p.hdr10plus ? "HDR10+" : p.hdr ? "HDR" : nil, p.atmos ? "Dolby Atmos" : nil, p.imax ? "IMAX" : nil].compactMap { $0 }
    }

    /** On the art's right: who's in it, and who made it */
    @ViewBuilder
    private var credits: some View {
        if let d = details, !(d.cast.isEmpty && d.directors.isEmpty) {
            VStack(alignment: .leading, spacing: 4) {
                if !d.cast.isEmpty { Text("Starring ").foregroundStyle(Dx.muted) + Text(d.cast.prefix(3).joined(separator: ", ")) }
                if !d.directors.isEmpty { Text(d.directors.count > 1 ? "Directors " : "Director ").foregroundStyle(Dx.muted) + Text(d.directors.prefix(2).joined(separator: ", ")) }
            }
            .font(.subheadline)
            .lineLimit(3)
            // (its full three lines: squeezed by the art's height, a phone showed one, cut short)
            .fixedSize(horizontal: false, vertical: true)
        }
    }

    // MARK: - Anything to play?

    /** Not out yet: today's date, as the episodes' release dates are written */
    private func comingOut(_ v: Video) -> Bool {
        if v.upcoming { return true }
        guard let day = v.released?.prefix(10), !day.isEmpty else { return false }
        let f = DateFormatter()
        f.dateFormat = "yyyy-MM-dd"
        return day > f.string(from: Date())
    }

    /**
     * Nothing real to play, so the Library takes Play's place (as on the TV): a film not out anywhere yet or only in
     * cinemas (what the addons have are fakes and cinema recordings), or a show with no episode out
     */
    private var notOut: Bool {
        if release?.notOut == true { return true }
        guard ref.type == "series", let d = details, d.state == .ready, !d.videos.isEmpty else { return false }
        return d.videos.allSatisfy(comingOut)
    }

    /** Anything to play: nil while the addons are answering, false once they all have with nothing (or it isn't out) */
    private var available: Bool? {
        if notOut { return false }
        if ref.type == "series", let d = details, let v = nextVideo(d), comingOut(v) { return false }
        guard let c = current else { return nil }
        if !c.items.isEmpty { return true }
        return c.settled ? false : nil
    }

    /** Why there's no Play: the dates, or that nothing has it yet */
    private var nothingNotice: String? {
        let next = details.flatMap(nextVideo)
        if notOut {
            if ref.type == "series", let day = next?.released, let ms = Release.shared.dayMs(s: day) {
                return "Coming \(Release.shared.shortDay(ms: ms.int64Value))"
            }
            return release?.notice ?? "Not out yet"
        }
        guard available == false else { return release?.notice }
        if let v = next, comingOut(v), let s = v.season, let e = v.episode { return "S\(s), E\(e) isn't out yet" }
        if let app = freeApps.first { return "Free to watch on \(app.name)" }
        return ref.type == "series" ? "This episode isn't available to stream yet" : "Not available to stream yet"
    }

    // (one button that turns, as the TV's: Play once there's a stream, else the free app that has it or the Library)
    private var libraryInstead: Bool { notOut || (available == false && freeApps.isEmpty) }

    private func toggleList() {
        let inList = title.inLibrary
        stremio.setInLibrary(!inList)
        stremio.show(inList ? "Removed from your Library" : "Added to your Library")
    }

    private var buttons: some View {
        VStack(alignment: .leading, spacing: 14) {
            if let n = nothingNotice { Text(n).font(.subheadline.weight(.semibold)).foregroundStyle(.white.opacity(0.85)) }
            // (Play and the round buttons on one line, a little closer together and smaller on a small phone; when its words need more
            // room than that leaves ("Resume S12, E10", or larger text), Play has the line to itself)
            ViewThatFits(in: .horizontal) {
                HStack(spacing: 12) { mainButton(); roundButtons() }
                HStack(spacing: 8) { mainButton(compact: true); roundButtons(size: 44) }
                VStack(alignment: .leading, spacing: 10) { mainButton(); HStack(spacing: 12) { roundButtons(size: 44) } }
            }
            .frame(maxWidth: 400, alignment: .leading)
        }
    }

    @ViewBuilder private func mainButton(compact: Bool = false) -> some View {
        let inList = title.inLibrary
        if libraryInstead {
            PrimaryPill(label: inList ? "In your Library" : "Add to Library", icon: inList ? "checkmark" : "plus", compact: compact) { toggleList() }
        } else if available == false, let free = freeApps.first {
            PrimaryPill(label: "Watch on \(free.name)", icon: "arrow.up.forward.app", compact: compact) {
                if let url = free.link(title.name) { openURL(url) }
            }
        } else {
            PrimaryPill(label: playLabel, loading: details?.state == .ready && available == nil, compact: compact) { start(details.flatMap(nextVideo)?.id) }
                .disabled(details?.state != .ready)
        }
    }

    @ViewBuilder private func roundButtons(size: CGFloat = 50) -> some View {
        let inList = title.inLibrary
        if !libraryInstead {
            GlassCircle(icon: inList ? "checkmark" : "plus", label: inList ? "Remove from Library" : "Add to Library", size: size) { toggleList() }
        }
        GlassCircle(icon: userRating != nil ? "star.fill" : "star", label: userRating != nil ? "Rated \(userRating!)/10" : "Rate", size: size) {
            ratingSheetOpen = true
        }
        .foregroundStyle(userRating != nil ? Color.yellow : Color.white)
        .tint(userRating != nil ? Color.yellow : Color.white)
        Menu {
            if hasPlace {
                Button { start(details.flatMap(nextVideo)?.id, fromStart: true) } label: { Label("Start from the Beginning", systemImage: "arrow.counterclockwise") }
            }
            if ref.type == "series", let d = details, d.state == .ready {
                Button { start(d.shuffled()?.id, shuffle: true) } label: { Label("Shuffle", systemImage: "shuffle") }
            }
            if !title.watched {
                Button { stremio.setWatched(true) } label: { Label("Mark as Watched", systemImage: "eye") }
            }
            // (partly seen counts: Unwatched puts it back to the start)
            if title.watched || (details?.resumeMs ?? 0) > 0 || stremio.isStarted(title) {
                Button { stremio.setWatched(false) } label: { Label("Mark as Unwatched", systemImage: "eye.slash") }
            }
            if let trailer = title.trailer, let url = URL(string: "https://www.youtube.com/watch?v=\(trailer)") {
                Link(destination: url) { Label("Trailer", systemImage: "film") }
            }
            Button { reviewsOpen = true } label: { Label("Reviews", systemImage: "star") }
            // (another cut of the film in the streams: Extended, Encore, a Director's Cut. The tick is the one Play plays)
            if versions.count > 1 {
                Section("Version") {
                    ForEach(versions) { v in
                        Button {
                            Task {
                                await stremio.chooseVersion(v.edition)
                                versions = await stremio.versions()
                                choices = await stremio.streams()
                            }
                        } label: { Label("\(v.name) · \(v.label)", systemImage: v.chosen ? "checkmark" : "film.stack") }
                    }
                    // (what each version is: Choose a Stream then lists the chosen one's streams only)
                    Button { versionsInfo = true } label: { Label("What's Different?", systemImage: "info.circle") }
                }
            }
            if details?.videoId != nil {
                Button { streamsOpen = true } label: { Label("Choose a Stream", systemImage: "list.bullet") }
            }
            if ref.type == "series", let d = details, d.state == .ready, let v = nextVideo(d) {
                Button { episodeDownload = EpisodePick(selected: [v.id], season: v.season ?? 1) } label: { Label("Download…", systemImage: "arrow.down.circle") }
            }
            if let pick = current?.picked {
                Button { play(pick, in: .otherApp) } label: { Label("Play with External Player", systemImage: "arrow.up.forward.app") }
                let sizes = StreamOption.downloadSizes(current?.items ?? [])
                if ref.type == "series" {
                    // (a series: Download… above, with its episodes to tick)
                } else if sizes.isEmpty {
                    // (no sizes known: the whole list, to choose from)
                    Button { downloadsOpen = true } label: { Label("Download…", systemImage: "arrow.down.circle") }
                } else {
                    Menu {
                        ForEach(sizes, id: \.option.index) { size in
                            Button { play(size.option, in: .download) } label: {
                                Text(size.name)
                                Text([size.option.quality, ByteCountFormatter.string(fromByteCount: Int64(size.option.size), countStyle: .file), size.option.mbpsText, size.option.provider.isEmpty ? nil : size.option.provider].compactMap { $0 }.joined(separator: " · "))
                            }
                        }
                        Divider()
                        // (every stream, with its size: to choose a file yourself)
                        Button { downloadsOpen = true } label: { Label("More…", systemImage: "list.bullet") }
                    } label: { Label("Download", systemImage: "arrow.down.circle") }
                }
            }
        } label: {
            Image(systemName: "ellipsis").font(.system(size: 20, weight: .semibold)).frame(width: size - 14, height: size - 14)
        }
        .buttonStyle(.glass)
        .buttonBorderShape(.circle)
    }

    // MARK: - Trailers, related, about

    @ViewBuilder
    private func trailers(width: CGFloat) -> some View {
        if let id = title.trailer, let link = URL(string: "https://www.youtube.com/watch?v=\(id)") {
            let w = min(width * 0.72, 350)
            VStack(alignment: .leading, spacing: 12) {
                SectionHeader(title: "Trailers")
                Link(destination: link) {
                    Art(url: URL(string: "https://img.youtube.com/vi/\(id)/hqdefault.jpg"))
                        .frame(width: w, height: w * 9 / 16)
                        .overlay(LinearGradient(colors: [.clear, .black.opacity(0.75)], startPoint: .center, endPoint: .bottom))
                        .overlay(alignment: .bottomLeading) {
                            VStack(alignment: .leading, spacing: 3) {
                                Text("\(title.name) Trailer").font(.subheadline.weight(.semibold)).lineLimit(1)
                                Label("YouTube", systemImage: "play.fill").font(.caption).foregroundStyle(.white.opacity(0.8))
                            }
                            .padding(14)
                        }
                        .clipShape(.rect(cornerRadius: 14))
                        .foregroundStyle(.white)
                }
                .padding(.horizontal, Dx.gutter)
            }
        }
    }

    /** An anime's seasons, together: this one marked, the others open their own page */
    @ViewBuilder
    private var seasonsRow: some View {
        if seasons.count > 1 {
            VStack(alignment: .leading, spacing: 12) {
                SectionHeader(title: "Seasons")
                ScrollView(.horizontal) {
                    LazyHStack(alignment: .top, spacing: 14) {
                        ForEach(seasons) { s in
                            let card = VStack(alignment: .leading, spacing: 6) {
                                PosterCard(title: s.title, width: Dx.poster * 0.85)
                                    .overlay(RoundedRectangle(cornerRadius: 14).strokeBorder(.white, lineWidth: s.current ? 2.5 : 0))
                                Text(s.label).font(.footnote.weight(.semibold)).foregroundStyle(s.current ? .white : Dx.muted).lineLimit(2)
                                    .frame(width: Dx.poster * 0.85, alignment: .leading)
                            }
                            if s.current { card } else {
                                NavigationLink(value: Route.title(s.title.ref)) { card }.buttonStyle(.plain)
                            }
                        }
                    }
                    .padding(.horizontal, Dx.gutter)
                }
                .scrollIndicators(.hidden)
                .scrollClipDisabled()
            }
        }
    }

    @ViewBuilder
    private var seriesRow: some View {
        if let series, ref.type == "movie" {
            VStack(alignment: .leading, spacing: 12) {
                SectionHeader(title: "More from \(series.name)")
                ScrollView(.horizontal) {
                    LazyHStack(alignment: .top, spacing: 14) {
                        ForEach(series.films, id: \.id) { t in
                            NavigationLink(value: Route.title(t.ref)) { PosterCard(title: t, width: Dx.poster).zoomSource(t.id) }
                                .buttonStyle(.plain)
                                .titleMenu(t)
                        }
                    }
                    .padding(.horizontal, Dx.gutter)
                }
                .scrollIndicators(.hidden)
                .scrollClipDisabled()
            }
        }
    }

    /** Related, less what the rows above already show (the film's series, an anime's other seasons) */
    private var relatedShown: [Title] {
        let shown = Set((series?.films.map(\.id) ?? []) + seasons.map(\.id))
        return related.filter { !shown.contains($0.id) }
    }

    @ViewBuilder
    private var relatedRow: some View {
        let related = relatedShown
        if !related.isEmpty {
            VStack(alignment: .leading, spacing: 12) {
                SectionHeader(title: "Related")
                ScrollView(.horizontal) {
                    LazyHStack(alignment: .top, spacing: 14) {
                        ForEach(related, id: \.id) { t in
                            NavigationLink(value: Route.title(t.ref)) { PosterCard(title: t, width: Dx.poster).zoomSource(t.id) }
                                .buttonStyle(.plain)
                                .titleMenu(t)
                        }
                    }
                    .padding(.horizontal, Dx.gutter)
                }
                .scrollIndicators(.hidden)
                .scrollClipDisabled()
            }
        }
    }

    /** The title, its genres and the whole story, in a box (and the facts, as Apple TV's Information) */
    @ViewBuilder
    private var about: some View {
        if title.description != nil || !title.genres.isEmpty {
            VStack(alignment: .leading, spacing: 12) {
                Text("About").font(.title2.bold()).padding(.horizontal, Dx.gutter)
                VStack(alignment: .leading, spacing: 6) {
                    Text(title.name).font(.title3.bold())
                    if !title.genres.isEmpty {
                        Text(title.genres.joined(separator: ", ").uppercased()).font(.caption.weight(.semibold)).foregroundStyle(Dx.muted)
                    }
                    if let d = title.description { Text(d).font(.subheadline).foregroundStyle(.white.opacity(0.85)).padding(.top, 6) }
                    let info = [title.year.map { "Released \($0)" }, title.runtime, details.flatMap { $0.directors.isEmpty ? nil : "Directed by \($0.directors.joined(separator: ", "))" }].compactMap { $0 }
                    if !info.isEmpty { Text(info.joined(separator: " · ")).font(.footnote).foregroundStyle(Dx.muted).padding(.top, 6) }
                }
                .padding(20)
                .frame(maxWidth: 620, alignment: .leading)
                .background(Dx.raised, in: .rect(cornerRadius: 16))
                .padding(.horizontal, Dx.gutter)
            }
        }
    }

    // MARK: - Episodes

    @ViewBuilder
    private func episodes(width: CGFloat) -> some View {
        if let d = details, !d.videos.isEmpty {
            let shown = d.videos.filter { $0.season == (season ?? d.seasons.first) }
            VStack(alignment: .leading, spacing: 14) {
                HStack {
                Menu {
                    Picker("Season", selection: Binding(get: { season ?? d.seasons.first ?? 1 }, set: { season = $0 })) {
                        ForEach(d.seasons, id: \.self) { s in Text(s == 0 ? "Specials" : "Season \(s)").tag(s) }
                    }
                } label: {
                    HStack(spacing: 6) {
                        let s = season ?? d.seasons.first ?? 1
                        Text(s == 0 ? "Specials" : "Season \(s)").font(.title2.bold())
                        Image(systemName: "chevron.up.chevron.down").font(.headline).foregroundStyle(Dx.muted)
                    }
                    .foregroundStyle(.white)
                }
                    Spacer()
                    if shown.contains(where: \.isOut) {
                        Button {
                            episodeDownload = EpisodePick(selected: [], season: season ?? d.seasons.first ?? 1)
                        } label: { Label("Download…", systemImage: "arrow.down.circle").font(.subheadline.weight(.semibold)) }
                        .foregroundStyle(.white)
                    }
                }
                .padding(.horizontal, Dx.gutter)
                ScrollViewReader { proxy in
                    ScrollView(.horizontal) {
                        LazyHStack(spacing: 14) {
                            ForEach(shown) { v in episodeButton(v, width: min(width * 0.72, 340), d: d).id(v.id) }
                        }
                        .scrollTargetLayout()
                        .padding(.horizontal, Dx.gutter)
                    }
                    .scrollTargetBehavior(.viewAligned)
                    .scrollIndicators(.hidden)
                    .scrollClipDisabled()
                    // the episode they're on, in view (once the episodes are there, and again on its season)
                    .task(id: "\(shown.count)-\(season ?? -1)-\(d.videoId ?? "")") {
                        guard let v = nextVideo(d), shown.contains(where: { $0.id == v.id }) else { return }
                        try? await Task.sleep(for: .milliseconds(250))
                        withAnimation(.smooth) { proxy.scrollTo(v.id, anchor: .leading) }
                    }
                }
            }
        }
    }

    /**
     * The episode whose streams the sheets show. Another episode is opened afresh; the one already open keeps its
     * streams (cleared, they never came back: the stream list's key hadn't changed, so nothing asked again)
     */
    private func showEpisode(_ id: String) {
        guard id != details?.videoId else { return }
        choices = nil
        stremio.open(ref.type, ref.id, videoId: id)
    }

    private func episodeButton(_ v: Video, width: CGFloat, d: Details) -> some View {
        Button { start(v.id) } label: {
            EpisodeCard(video: v, width: width, fallbackArt: title.backdrop, playing: v.id == nextVideo(d)?.id, blurUnwatched: blurUnwatched)
        }
        .buttonStyle(.plain)
        .overlay(alignment: .topTrailing) { if v.isOut { downloadButton(v) } }
        .contextMenu {
            Button { start(v.id) } label: { Label("Play", systemImage: "play.fill") }
            Button {
                showEpisode(v.id)
                streamsOpen = true
            } label: { Label("Choose a Stream", systemImage: "list.bullet") }
            // (this episode's streams, with their sizes: tapping one downloads it)
            if !v.upcoming {
                Button {
                    episodeDownload = EpisodePick(selected: [v.id], season: v.season ?? 1)
                } label: { Label("Download…", systemImage: "arrow.down.circle") }
            }
            Divider()
            if !v.watched {
                Button { stremio.setWatched(video: v.id, true) } label: { Label("Mark as Watched", systemImage: "eye") }
            }
            // (part-way through can go either way: unwatched puts it back to the start)
            if v.watched || (v.progress ?? 0) > 0 {
                Button { stremio.setWatched(video: v.id, false) } label: { Label("Mark as Unwatched", systemImage: "eye.slash") }
            }
            // (earlier seasons count too: the first of season 2 marks all of season 1)
            if (v.season ?? 0) > 0 && ((v.episode ?? 0) > 1 || (v.season ?? 0) > 1) {
                Button { stremio.setWatched(video: v.id, true, upTo: true) } label: { Label("Mark Up to Here as Watched", systemImage: "checkmark.circle") }
            }
        }
    }

    /** The episodes saved, saving or waiting to be */
    private var takenEpisodes: Set<String> {
        Set(Downloads.shared.items.filter { $0.state != .failed }.map { $0.payload.string("videoId") }).union(stremio.episodesWaiting)
    }

    /** Download, top right of the card: an arrow, a ring while it saves, a tick once it's on the device (those two go to Downloads) */
    private func downloadButton(_ v: Video) -> some View {
        let item = Downloads.shared.items.first { $0.state != .failed && $0.payload.string("videoId") == v.id }
        let saved = item?.state == .done
        let saving = !saved && (item != nil || stremio.episodesWaiting.contains(v.id))
        return Button {
            if saved || saving {
                showDownloads = true
            } else {
                episodeDownload = EpisodePick(selected: [v.id], season: v.season ?? 1)
            }
        } label: {
            ZStack {
                Circle().fill(.black.opacity(0.6))
                if saving, let p = item?.progress, p > 0 {
                    Circle().stroke(.white.opacity(0.25), lineWidth: 2.5).padding(9)
                    Circle().trim(from: 0, to: p).stroke(.white, lineWidth: 2.5).rotationEffect(.degrees(-90)).padding(9)
                } else if saving {
                    ProgressView().tint(.white)
                } else {
                    Image(systemName: saved ? "checkmark" : "arrow.down").font(.system(size: 17, weight: .semibold)).foregroundStyle(.white)
                }
            }
            .frame(width: 40, height: 40)
            .padding(10)
            .contentShape(.rect)
        }
        .buttonStyle(.plain)
        .accessibilityLabel(saved ? "Downloaded" : saving ? "Downloading" : "Download")
    }

    // MARK: - Cast, crew

    @ViewBuilder
    private func extras(width: CGFloat) -> some View {
        let size: CGFloat = width > 600 ? 120 : 84
        if let d = details, !(d.cast.isEmpty && d.directors.isEmpty) || cast?.isEmpty == false {
            VStack(alignment: .leading, spacing: 12) {
                SectionHeader(title: "Cast & Crew")
                ScrollView(.horizontal) {
                    HStack(alignment: .top, spacing: width > 600 ? 26 : 12) {
                        if let cast, !cast.isEmpty {
                            ForEach(Array(cast.enumerated()), id: \.offset) { _, p in person(name: p.string("name"), role: p.text("role"), photo: p.text("photo"), id: p.text("id"), size: size) }
                        } else if let d = details {
                            ForEach(d.directors.prefix(3), id: \.self) { person(name: $0, role: "Director", photo: nil, id: nil, size: size) }
                            ForEach(d.cast.prefix(15), id: \.self) { person(name: $0, role: nil, photo: nil, id: nil, size: size) }
                        }
                    }
                    .padding(.horizontal, Dx.gutter)
                }
                .scrollIndicators(.hidden)
                .scrollClipDisabled()
            }
        }
    }

    /** Someone in it: tapping them opens their page (with a TMDB key), else searches for them, as on the desktop */
    @ViewBuilder
    private func person(name: String, role: String?, photo: String?, id: String?, size: CGFloat) -> some View {
        if let id, !id.isEmpty {
            NavigationLink(value: Route.person(id: id, name: name, photo: photo)) { personFace(name: name, role: role, photo: photo, size: size) }
                .buttonStyle(.plain)
        } else {
            Button { stremio.searchFor(name) } label: { personFace(name: name, role: role, photo: photo, size: size) }
                .buttonStyle(.plain)
        }
    }

    private func personFace(name: String, role: String?, photo: String?, size: CGFloat) -> some View {
        VStack(spacing: 6) {
            ZStack {
                Circle().fill(Color(white: 0.45))
                Text(name.split(separator: " ").compactMap(\.first).prefix(2).map(String.init).joined())
                    .font(.system(size: size * 0.36, weight: .semibold))
                if let photo, let url = URL(string: photo) {
                    WebImage(url: url) { $0.resizable().scaledToFill() } placeholder: { _ in Color.clear }
                }
            }
            .frame(width: size, height: size)
            .clipShape(.circle)
            Text(name).font(.footnote.weight(.medium)).lineLimit(2).multilineTextAlignment(.center)
            if let role, !role.isEmpty { Text(role).font(.caption).foregroundStyle(Dx.muted).lineLimit(2).multilineTextAlignment(.center) }
        }
        .frame(width: size + 16)
    }
}

struct RatingSheet: View {
    @Environment(\.dismiss) private var dismiss
    let titleName: String
    @Binding var userRating: Int?
    let onSetRating: (Int?) async -> Void

    private static let tiers: [Int: String] = [
        10: "Masterpiece",
        9: "Outstanding",
        8: "Great",
        7: "Good",
        6: "Decent",
        5: "Average",
        4: "Mediocre",
        3: "Bad",
        2: "Terrible",
        1: "Unwatchable"
    ]

    var body: some View {
        NavigationStack {
            VStack(spacing: 24) {
                VStack(spacing: 6) {
                    if let rating = userRating {
                        HStack(alignment: .firstTextBaseline, spacing: 4) {
                            Text("\(rating)")
                                .font(.system(size: 60, weight: .bold, design: .rounded))
                                .foregroundStyle(Color.yellow)
                            Text("/10")
                                .font(.title.weight(.semibold))
                                .foregroundStyle(Dx.muted)
                        }
                        if let label = Self.tiers[rating] {
                            Text(label)
                                .font(.title3.weight(.semibold))
                                .foregroundStyle(.white)
                        }
                    } else {
                        Text("Not Rated")
                            .font(.system(size: 40, weight: .bold, design: .rounded))
                            .foregroundStyle(Dx.muted)
                        Text("Tap a score to rate")
                            .font(.subheadline)
                            .foregroundStyle(Dx.muted)
                    }
                }
                .padding(.top, 16)

                VStack(spacing: 10) {
                    HStack(spacing: 8) {
                        ForEach(1...5, id: \.self) { score in
                            scoreButton(score)
                        }
                    }
                    HStack(spacing: 8) {
                        ForEach(6...10, id: \.self) { score in
                            scoreButton(score)
                        }
                    }
                }
                .padding(.horizontal, Dx.gutter)

                if userRating != nil {
                    Button(role: .destructive) {
                        pick(nil)
                    } label: {
                        Text("Remove Rating")
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(.red)
                    }
                    .padding(.top, 6)
                }

                Spacer()
            }
            .frame(maxWidth: .infinity)
            .background(Color.black.ignoresSafeArea())
            .navigationTitle("Rate \(titleName)")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button("Done") { dismiss() }
                        .fontWeight(.semibold)
                }
            }
        }
        .presentationDetents([.height(380), .medium])
        .presentationDragIndicator(.visible)
    }

    /** Save the pick, then close after a short beat so the yellow choice is seen */
    private func pick(_ score: Int?) {
        UIImpactFeedbackGenerator(style: .light).impactOccurred()
        userRating = score
        Task {
            await onSetRating(score)
            try? await Task.sleep(for: .milliseconds(350))
            dismiss()
        }
    }

    private func scoreButton(_ score: Int) -> some View {
        let isSelected = userRating == score
        return Button {
            pick(score)
        } label: {
            Text("\(score)")
                .font(.headline.weight(isSelected ? .bold : .medium))
                .frame(maxWidth: .infinity, minHeight: 46)
                .background(
                    RoundedRectangle(cornerRadius: 12)
                        .fill(isSelected ? Color.yellow : Color.white.opacity(0.12))
                )
                .foregroundStyle(isSelected ? Color.black : Color.white)
        }
        .buttonStyle(.plain)
    }
}

/** Versions → What's Different?: each version of the film, what it is, how long it runs and what its streams come in */
struct VersionsInfoSheet: View {
    let name: String
    let versions: [StreamVersion]
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 18) {
                    ForEach(versions) { v in
                        VStack(alignment: .leading, spacing: 3) {
                            HStack(spacing: 6) {
                                Text(v.name).font(.headline)
                                if v.chosen { Image(systemName: "checkmark").font(.subheadline.weight(.semibold)) }
                            }
                            if !v.runtime.isEmpty { Text("Runtime: \(v.runtime)").font(.footnote).foregroundStyle(Dx.muted) }
                            if !v.comesIn.isEmpty { Text(v.comesIn).font(.footnote).foregroundStyle(Dx.muted) }
                            if !v.about.isEmpty { Text(v.about).font(.subheadline).padding(.top, 2) }
                        }
                    }
                    Text("Choosing a version plays it, and Choose a Stream then lists its streams only.")
                        .font(.footnote).foregroundStyle(Dx.muted)
                }
                .padding(20)
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            .navigationTitle("Versions")
            .navigationSubtitle(name)
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button("Done") { dismiss() } } }
        }
        .presentationDetents([.medium, .large])
    }
}
