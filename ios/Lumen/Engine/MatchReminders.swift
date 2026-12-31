import Foundation
import Observation
import UserNotifications

/** "Remind me" on a match: a notification ten minutes before it starts (the TV and Android phones keep theirs the same way) */
@MainActor @Observable
final class MatchReminders: NSObject, UNUserNotificationCenterDelegate {
    static let shared = MatchReminders()

    private(set) var ids: Set<String> = []
    @ObservationIgnored private var center: UNUserNotificationCenter { .current() }

    override init() {
        super.init()
        center.delegate = self
        Task { ids = Set(await center.pendingNotificationRequests().map(\.identifier).filter { $0.hasPrefix("match:") }) }
    }

    func isSet(_ f: Fixture) -> Bool { ids.contains("match:\(f.id)") }

    /** Sets or takes away the reminder; false when notifications are switched off for Lumen */
    func toggle(_ f: Fixture) async -> Bool {
        let id = "match:\(f.id)"
        if ids.remove(id) != nil {
            center.removePendingNotificationRequests(withIdentifiers: [id])
            return true
        }
        guard (try? await center.requestAuthorization(options: [.alert, .sound])) == true else { return false }
        let content = UNMutableNotificationContent()
        content.title = f.title
        content.body = ["Starts at \(LiveTV.clock(f.start))", f.whereText?.replacingOccurrences(of: "On ", with: "on ")].compactMap { $0 }.joined(separator: " ")
        content.sound = .default
        let wait = max(f.start.addingTimeInterval(-600).timeIntervalSinceNow, 1)
        try? await center.add(UNNotificationRequest(identifier: id, content: content, trigger: UNTimeIntervalNotificationTrigger(timeInterval: wait, repeats: false)))
        ids.insert(id)
        return true
    }

    /** Shown while Lumen is open, too */
    nonisolated func userNotificationCenter(_ center: UNUserNotificationCenter, willPresent notification: UNNotification) async -> UNNotificationPresentationOptions {
        [.banner, .sound]
    }
}
