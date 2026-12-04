import AVFoundation
import AVKit
import GoogleCast
import SwiftUI
import UIKit

/**
 * Another screen playing the stream instead of the phone: an Apple TV (AirPlay, through Apple's own
 * player, which hands the link to the TV) or a Chromecast (Google Cast's default receiver, which fetches
 * the link itself). The phone's player stops loading while it plays there and becomes its remote.
 */
@MainActor
protocol RemoteScreen: AnyObject {
    /** "Living Room": the device's name */
    var name: String { get }
    var icon: String { get }
    var position: Double { get }
    var duration: Double { get }
    var paused: Bool { get }
    var buffering: Bool { get }
    /** AirPlay's player layer (Apple's player only sends video out while it has one on screen) */
    var layer: CALayer? { get }
    /** It ended (true: played to the end) or failed (the error) */
    var onEnd: ((Bool, String?) -> Void)? { get set }
    func play()
    func pause()
    func seek(to seconds: Double)
    /** Stops it there (the device stays connected for the next video) */
    func stop()
}

enum CastLinks {
    /**
     * The link a TV can open itself: an IPTV channel's MPEG-TS (".../live/user/pass/123.ts") as the same
     * provider's HLS (".m3u8"), which Apple's player and Chromecasts play and raw TS isn't
     */
    static func forTV(_ url: String, live: Bool) -> String {
        guard live, url.contains("/live/"), url.hasSuffix(".ts") else { return url }
        return String(url.dropLast(3)) + ".m3u8"
    }

    /** What the file is, for the Chromecast (from its name: links rarely say otherwise) */
    static func contentType(_ url: String) -> String {
        let ext = URL(string: url)?.pathExtension.lowercased() ?? ""
        switch ext {
        case "m3u8": return "application/x-mpegurl"
        case "mkv": return "video/x-matroska"
        case "webm": return "video/webm"
        case "ts": return "video/mp2t"
        case "mpd": return "application/dash+xml"
        default: return "video/mp4"
        }
    }
}

// MARK: - AirPlay

@MainActor
final class AirPlayScreen: RemoteScreen {
    let name: String
    let icon = "airplay.video"
    let player: AVPlayer
    private let playerLayer: AVPlayerLayer
    var onEnd: ((Bool, String?) -> Void)?
    private var observers: [NSObjectProtocol] = []
    private var statusWatch: NSKeyValueObservation?

    /**
     * Apple's player on the link, or nil when Apple's player can't open it (MKV and other files only mpv
     * plays: those need Screen Mirroring)
     */
    static func open(url: String, headers: [String: String], live: Bool) async -> AVURLAsset? {
        let link = CastLinks.forTV(url, live: live)
        guard let u = link.hasPrefix("/") ? URL(fileURLWithPath: link) : URL(string: link) else { return nil }
        let asset = AVURLAsset(url: u, options: headers.isEmpty ? nil : ["AVURLAssetHTTPHeaderFieldsKey": headers])
        let playable = (try? await asset.load(.isPlayable)) ?? false
        return playable ? asset : nil
    }

    init(asset: AVURLAsset, name: String, start: Double) {
        self.name = name
        let item = AVPlayerItem(asset: asset)
        player = AVPlayer(playerItem: item)
        player.allowsExternalPlayback = true
        player.usesExternalPlaybackWhileExternalScreenIsActive = true
        playerLayer = AVPlayerLayer(player: player)
        playerLayer.videoGravity = .resizeAspect
        if start > 1 { player.seek(to: CMTime(seconds: start, preferredTimescale: 600), toleranceBefore: .zero, toleranceAfter: .zero) }
        player.play()
        observers.append(NotificationCenter.default.addObserver(forName: AVPlayerItem.didPlayToEndTimeNotification, object: item, queue: .main) { [weak self] _ in
            MainActor.assumeIsolated { self?.onEnd?(true, nil) }
        })
        statusWatch = item.observe(\.status) { [weak self] item, _ in
            guard item.status == .failed else { return }
            let error = item.error?.localizedDescription ?? "it couldn't be opened"
            Task { @MainActor in self?.onEnd?(false, error) }
        }
    }

    /** Sending video to the TV (not just sound: a HomePod or other speaker is AirPlay too) */
    var external: Bool { player.isExternalPlaybackActive }
    var layer: CALayer? { playerLayer }
    var position: Double { player.currentTime().seconds.isFinite ? player.currentTime().seconds : 0 }
    var duration: Double {
        guard let d = player.currentItem?.duration.seconds, d.isFinite else { return 0 }
        return d
    }
    var paused: Bool { player.timeControlStatus == .paused }
    var buffering: Bool { player.timeControlStatus == .waitingToPlayAtSpecifiedRate }
    func play() { player.play() }
    func pause() { player.pause() }
    func seek(to seconds: Double) {
        player.seek(to: CMTime(seconds: max(0, seconds), preferredTimescale: 600), toleranceBefore: .zero, toleranceAfter: .zero)
    }
    func stop() {
        onEnd = nil
        player.pause()
        player.replaceCurrentItem(with: nil)
        observers.forEach(NotificationCenter.default.removeObserver)
        observers = []
        statusWatch = nil
    }
}

// MARK: - Chromecast

@MainActor
final class CastScreen: NSObject, RemoteScreen, GCKRemoteMediaClientListener {
    let session: GCKCastSession
    let icon = "tv.badge.wifi"
    var onEnd: ((Bool, String?) -> Void)?
    private var client: GCKRemoteMediaClient? { session.remoteMediaClient }
    /** It's started playing there (before that an idle status is the one from before this video) */
    private var started = false
    private var lastDuration: Double

    var name: String { session.device.friendlyName ?? "Chromecast" }

    init(session: GCKCastSession, url: String, live: Bool, title: String, subtitle: String, poster: String?, start: Double, duration: Double) {
        self.session = session
        lastDuration = duration
        super.init()
        let link = CastLinks.forTV(url, live: live)
        guard let u = URL(string: link) else { return }
        let metadata = GCKMediaMetadata(metadataType: subtitle.isEmpty ? .movie : .tvShow)
        metadata.setString(subtitle.isEmpty ? title : subtitle, forKey: kGCKMetadataKeyTitle)
        if !subtitle.isEmpty { metadata.setString(title, forKey: kGCKMetadataKeySeriesTitle) }
        if let poster, let p = URL(string: poster) { metadata.addImage(GCKImage(url: p, width: 780, height: 1170)) }
        let info = GCKMediaInformationBuilder(contentURL: u)
        info.streamType = live ? .live : .buffered
        info.contentType = CastLinks.contentType(link)
        info.metadata = metadata
        let load = GCKMediaLoadRequestDataBuilder()
        load.mediaInformation = info.build()
        load.autoplay = true
        if !live, start > 1 { load.startTime = start }
        client?.add(self)
        client?.loadMedia(with: load.build())
    }

    var layer: CALayer? { nil }
    var position: Double { client?.approximateStreamPosition() ?? 0 }
    var duration: Double {
        if let d = client?.mediaStatus?.mediaInformation?.streamDuration, d.isFinite, d > 0 { lastDuration = d }
        return lastDuration
    }
    var paused: Bool { client?.mediaStatus?.playerState == .paused }
    var buffering: Bool { [.buffering, .loading].contains(client?.mediaStatus?.playerState ?? .unknown) }
    func play() { client?.play() }
    func pause() { client?.pause() }
    func seek(to seconds: Double) {
        let options = GCKMediaSeekOptions()
        options.interval = max(0, seconds)
        options.resumeState = .unchanged
        client?.seek(with: options)
    }
    func stop() {
        onEnd = nil
        client?.remove(self)
        client?.stop()
    }

    nonisolated func remoteMediaClient(_ client: GCKRemoteMediaClient, didUpdate mediaStatus: GCKMediaStatus?) {
        MainActor.assumeIsolated {
            guard let status = mediaStatus else { return }
            switch status.playerState {
            case .playing, .paused, .buffering: started = true
            case .idle where started:
                switch status.idleReason {
                case .finished: onEnd?(true, nil)
                case .error: onEnd?(false, "the Chromecast couldn't play this file")
                case .cancelled, .interrupted: onEnd?(false, nil)
                default: break
                }
            case .idle where status.idleReason == .error:
                onEnd?(false, "the Chromecast couldn't play this file")
            default: break
            }
        }
    }
}

// MARK: - Watching for TVs

/**
 * Google Cast set up for the app, and the AirPlay route watched: picking an Apple TV or a Chromecast while
 * a video plays sends it there; picking the phone again (or disconnecting) brings it back
 */
@MainActor
@Observable
final class Casting: NSObject, GCKSessionManagerListener {
    static let shared = Casting()
    @ObservationIgnored weak var playback: Playback?
    /** A Chromecast is on the network (the Cast button shows only then, as Google's own does) */
    var castAvailable = false

    func setUp() {
        let options = GCKCastOptions(discoveryCriteria: GCKDiscoveryCriteria(applicationID: kGCKDefaultMediaReceiverApplicationID))
        options.physicalVolumeButtonsWillControlDeviceVolume = true
        GCKCastContext.setSharedInstanceWith(options)
        GCKCastContext.sharedInstance().sessionManager.add(self)
        NotificationCenter.default.addObserver(forName: NSNotification.Name.gckCastStateDidChange, object: nil, queue: .main) { [weak self] _ in
            MainActor.assumeIsolated { self?.castAvailable = GCKCastContext.sharedInstance().castState != .noDevicesAvailable }
        }
        castAvailable = GCKCastContext.sharedInstance().castState != .noDevicesAvailable
        NotificationCenter.default.addObserver(forName: AVAudioSession.routeChangeNotification, object: nil, queue: .main) { [weak self] _ in
            MainActor.assumeIsolated { self?.routeChanged() }
        }
    }

    /** A Chromecast connected now */
    var castSession: GCKCastSession? {
        let manager = GCKCastContext.sharedInstance().sessionManager
        return manager.hasConnectedCastSession() ? manager.currentCastSession : nil
    }

    /** The Apple TV (or speaker) the sound goes to, when it's AirPlay */
    var airPlayRoute: String? {
        AVAudioSession.sharedInstance().currentRoute.outputs.first { $0.portType == .airPlay }?.portName
    }

    private func routeChanged() {
        guard let playback else { return }
        if let name = airPlayRoute {
            if playback.remote == nil, castSession == nil { playback.airPlay(to: name) }
        } else if playback.remote is AirPlayScreen {
            playback.endRemote()
        }
    }

    nonisolated func sessionManager(_ sessionManager: GCKSessionManager, didStart session: GCKCastSession) {
        MainActor.assumeIsolated { started(session) }
    }

    nonisolated func sessionManager(_ sessionManager: GCKSessionManager, didResumeCastSession session: GCKCastSession) {
        MainActor.assumeIsolated { started(session) }
    }

    nonisolated func sessionManager(_ sessionManager: GCKSessionManager, didEnd session: GCKCastSession, withError error: Error?) {
        MainActor.assumeIsolated {
            if playback?.remote is CastScreen { playback?.endRemote() }
        }
    }

    private func started(_ session: GCKCastSession) {
        Log.note("Chromecast connected: \(session.device.friendlyName ?? "")")
        guard let playback, !(playback.remote is CastScreen) else { return }
        if playback.remote != nil { playback.endRemote(resume: false) }
        playback.cast(to: session)
    }
}

// MARK: - The buttons

/** Apple's AirPlay button: its list of Apple TVs (and speakers) */
struct AirPlayButton: UIViewRepresentable {
    func makeUIView(context: Context) -> AVRoutePickerView {
        let v = AVRoutePickerView()
        v.prioritizesVideoDevices = true
        v.tintColor = .white
        v.activeTintColor = .white
        return v
    }
    func updateUIView(_ v: AVRoutePickerView, context: Context) {}
}

/** Google's Cast button: its list of Chromecasts (and Google TVs), or the one playing */
struct CastButton: UIViewRepresentable {
    func makeUIView(context: Context) -> GCKUICastButton {
        let b = GCKUICastButton(frame: CGRect(x: 0, y: 0, width: 24, height: 24))
        b.tintColor = .white
        return b
    }
    func updateUIView(_ v: GCKUICastButton, context: Context) {}
}
