import Foundation
import UserNotifications
import AurumCore

/// Whether a reminder can be promised.
public enum ReminderPermission: Sendable {
    case granted, canAsk, refused
}

/// One local notification, two days before a free trial ends.
public protocol TrialReminding: Sendable {
    func permission() async -> ReminderPermission
    func requestPermission() async -> Bool
    /// Moves or removes the reminder after every answer from the store.
    func sync(_ trial: TrialState) async
}

public final class TrialReminder: TrialReminding {
    static let requestID = "trial-reminder"

    public init() {}

    public func permission() async -> ReminderPermission {
        switch await UNUserNotificationCenter.current().notificationSettings().authorizationStatus {
        case .notDetermined: return .canAsk
        case .denied: return .refused
        default: return .granted
        }
    }

    public func requestPermission() async -> Bool {
        (try? await UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound])) ?? false
    }

    public func sync(_ trial: TrialState) async {
        let center = UNUserNotificationCenter.current()
        guard trial != .unknown else { return }
        guard case .active(let endsAt, let renews) = trial, renews else {
            center.removePendingNotificationRequests(withIdentifiers: [Self.requestID])
            return
        }
        let at = TrialTimeline.reminder(before: endsAt)
        // Already shown, or the trial is too short for a reminder.
        guard at > Date(), await permission() == .granted else { return }
        let content = UNMutableNotificationContent()
        let day = endsAt.formatted(.dateTime.day().month(.wide))
        content.title = String(localized: "Your free trial ends on \(day)")
        content.body = String(localized: "If you'd rather not continue, cancel in Settings at least a day before and you won't be charged.")
        content.sound = .default
        let parts = Calendar.current.dateComponents([.year, .month, .day, .hour, .minute], from: at)
        // The same identifier replaces the request scheduled before.
        let request = UNNotificationRequest(identifier: Self.requestID, content: content, trigger: UNCalendarNotificationTrigger(dateMatching: parts, repeats: false))
        try? await center.add(request)
    }
}

/// Remembers what it was told, for previews and tests.
public actor SilentTrialReminder: TrialReminding {
    private let answer: ReminderPermission
    public private(set) var asked = false
    public private(set) var last: TrialState?

    public init(permission: ReminderPermission = .canAsk) {
        answer = permission
    }

    public func permission() -> ReminderPermission { asked ? .granted : answer }

    public func requestPermission() -> Bool {
        asked = true
        return true
    }

    public func sync(_ trial: TrialState) { last = trial }
}
