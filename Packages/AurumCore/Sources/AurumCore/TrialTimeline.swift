import Foundation

/// A free trial laid out day by day: today, the reminder, the day membership
/// starts. The paywall draws it and the reminder is scheduled from it, so what
/// is promised and what happens come from the same dates.
public struct TrialTimeline: Equatable, Sendable {
    public static let leadDays = 2
    public static let minimumDaysForReminder = 3
    static let earliestHour = 10
    static let latestHour = 20

    public let startsAt: Date
    public let days: Int
    /// When the store starts charging, unless the trial was cancelled.
    public let endsAt: Date
    /// When to remind, or nil when the trial is too short for a useful reminder.
    public let reminderAt: Date?
    /// Calendar days after the start on which the reminder comes.
    public let reminderDay: Int?

    public init(startsAt: Date, days: Int, calendar: Calendar = .current) {
        self.startsAt = startsAt
        self.days = days
        endsAt = startsAt.addingTimeInterval(Double(days) * 86_400)
        reminderAt = days < Self.minimumDaysForReminder ? nil : Self.reminder(before: endsAt, calendar: calendar)
        reminderDay = reminderAt.flatMap {
            calendar.dateComponents([.day], from: calendar.startOfDay(for: startsAt), to: calendar.startOfDay(for: $0)).day
        }
    }

    /// Two days before the trial ends, moved into waking hours of the same
    /// day. That leaves at least a day and a half, more than the 24 hours the
    /// App Store asks for to cancel a trial.
    public static func reminder(before endsAt: Date, calendar: Calendar = .current) -> Date {
        let day = calendar.date(byAdding: .day, value: -leadDays, to: endsAt) ?? endsAt.addingTimeInterval(-Double(leadDays) * 86_400)
        let earliest = calendar.date(bySettingHour: earliestHour, minute: 0, second: 0, of: day) ?? day
        let latest = calendar.date(bySettingHour: latestHour, minute: 0, second: 0, of: day) ?? day
        return min(max(day, earliest), latest)
    }
}
