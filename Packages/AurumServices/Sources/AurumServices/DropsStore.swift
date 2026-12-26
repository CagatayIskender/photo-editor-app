import Foundation
import AurumCore

/// The seasonal drop calendar, from `drops.json` in the bundle.
public final class DropsStore: Sendable {
    public let schedule: DropSchedule

    public init(schedule: DropSchedule) {
        self.schedule = schedule
    }

    /// Loads `drops.json` from a bundle. A missing or invalid file gives an
    /// empty calendar rather than a crash.
    public convenience init(bundle: Bundle) {
        self.init(schedule: Self.loadSchedule(from: bundle))
    }

    public static func loadSchedule(from bundle: Bundle) -> DropSchedule {
        guard let url = bundle.url(forResource: "drops", withExtension: "json"),
              let data = try? Data(contentsOf: url),
              let schedule = try? DropSchedule.decode(from: data) else { return DropSchedule(drops: []) }
        return schedule
    }

    public func active(at date: Date = Date()) -> [Drop] { schedule.active(at: date) }
    public func upcoming(after date: Date = Date()) -> [Drop] { schedule.upcoming(after: date) }
}
