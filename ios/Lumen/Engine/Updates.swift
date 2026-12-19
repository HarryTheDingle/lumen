import BackgroundTasks
import Foundation
import UIKit
import UserNotifications

/**
 * A new Lumen for iPhone and iPad, offered once. Lumen on iOS is installed and updated through SideStore, from the source
 * ios/sidestore.sh publishes (the `ios-source` release's source.json), so that's what's read: its newest version against
 * this one. When the app is open, it asks in an alert; in the background (iOS's app refresh, a few times a day at most), it
 * sends a notification, once a version, so an update is known about without opening Lumen.
 */
@MainActor
enum Updates {
    struct Release: Identifiable {
        var version: String
        /** What's new, from the source's version notes */
        var notes: String
        var page: URL
        var id: String { version }
    }

    /** The repository it was built from (the Info.plist's, set by the build) */
    static let repo: String = (Bundle.main.object(forInfoDictionaryKey: "DxbiUpdateRepo") as? String).flatMap { $0.contains("/") ? $0 : nil } ?? "HarryTheDingle/lumen"
    /** SideStore's source: every iOS version sidestore.sh has published, newest first */
    private static var source: URL? { URL(string: "https://github.com/\(repo)/releases/download/ios-source/source.json") }
    /** Opens SideStore itself, where Update is (nil: it isn't installed, so the release page) */
    static let sideStore = URL(string: "sidestore://")!
    private static let recheck: TimeInterval = 6 * 60 * 60
    private static var lastCheck: Date = .distantPast
    private static let defaults = UserDefaults.standard
    /** iOS's background app refresh: Info.plist's BGTaskSchedulerPermittedIdentifiers has it */
    static let refreshTask = "com.harrythedingle.lumen.update-check"

    /** A newer release to offer, or nil (none, offline, or skipped) */
    static func check() async -> Release? {
        guard Date().timeIntervalSince(lastCheck) > recheck else { return nil }
        lastCheck = Date()
        guard let found = await latest(), isNewer(found.version, than: Page.version),
              defaults.string(forKey: "update.skipped") != found.version else { return nil }
        return found
    }

    /** Asked for from Settings: looks now (a skipped version counts again) and says what it found either way */
    enum Answer { case newer(Release), latest, failed }
    static func checkNow() async -> Answer {
        guard let found = await latest() else { return .failed }
        guard isNewer(found.version, than: Page.version) else { return .latest }
        defaults.removeObject(forKey: "update.skipped")
        return .newer(found)
    }

    static func skip(_ release: Release) { defaults.set(release.version, forKey: "update.skipped") }

    /** SideStore if it's there, else the release's page */
    static func open(_ release: Release) {
        UIApplication.shared.open(sideStore) { opened in
            if !opened { UIApplication.shared.open(release.page) }
        }
    }

    /** The newest version in the SideStore source */
    private static func latest() async -> Release? {
        guard let source else { return nil }
        var request = URLRequest(url: source, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: 20)
        request.setValue("lumen-ios", forHTTPHeaderField: "User-Agent")
        guard let (data, response) = try? await URLSession.shared.data(for: request),
              (response as? HTTPURLResponse)?.statusCode == 200,
              let o = (try? JSONSerialization.jsonObject(with: data)) as? JSON,
              let app = o.objects("apps").first else { return nil }
        let newest = app.objects("versions").max { isNewer($1.string("version"), than: $0.string("version")) }
        guard let newest, !newest.string("version").isEmpty else { return nil }
        let version = newest.string("version")
        let page = URL(string: "https://github.com/\(repo)/releases/tag/ios-v\(version)") ?? source
        return Release(version: version, notes: newest.string("localizedDescription"), page: page)
    }

    static func isNewer(_ candidate: String, than current: String) -> Bool {
        let a = candidate.split(separator: ".").map { Int($0) ?? 0 }
        let b = current.split(separator: ".").map { Int($0) ?? 0 }
        for i in 0..<max(a.count, b.count) {
            let x = i < a.count ? a[i] : 0, y = i < b.count ? b[i] : 0
            if x != y { return x > y }
        }
        return false
    }

    // MARK: - The notification

    /** Asked once, when Lumen first opens after this: alerts for new versions (and the release-day ones Discover sends) */
    static func askToNotify() {
        UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound]) { _, _ in }
    }

    /** "Lumen 3.12.0 is ready in SideStore", once for each version (never for one skipped or already told about) */
    static func notify(_ release: Release) {
        guard defaults.string(forKey: "update.notified") != release.version,
              defaults.string(forKey: "update.skipped") != release.version else { return }
        defaults.set(release.version, forKey: "update.notified")
        let content = UNMutableNotificationContent()
        content.title = "Lumen \(release.version) is ready"
        content.body = (release.notes.isEmpty ? "" : release.notes + " ") + "Open SideStore and tap Update."
        content.sound = .default
        content.userInfo = ["update": release.version]
        UNUserNotificationCenter.current().add(UNNotificationRequest(identifier: "update-\(release.version)", content: content, trigger: nil))
    }

    // MARK: - In the background

    /** Called once at launch, before the app finishes launching (BGTaskScheduler's rule) */
    nonisolated static func registerBackgroundCheck() {
        BGTaskScheduler.shared.register(forTaskWithIdentifier: refreshTask, using: nil) { task in
            guard let task = task as? BGAppRefreshTask else { return }
            let work = Task { @MainActor in
                scheduleBackgroundCheck()
                if let found = await latest(), isNewer(found.version, than: Page.version) { notify(found) }
                task.setTaskCompleted(success: true)
            }
            task.expirationHandler = { work.cancel() }
        }
    }

    /** The next look, some hours from now (iOS decides when, by how Lumen is used) */
    nonisolated static func scheduleBackgroundCheck() {
        let request = BGAppRefreshTaskRequest(identifier: refreshTask)
        request.earliestBeginDate = Date(timeIntervalSinceNow: 4 * 60 * 60)
        try? BGTaskScheduler.shared.submit(request)
    }
}
