import Foundation

/// A calendar month, independent of time zone once made.
public struct MonthStamp: Codable, Equatable, Hashable, Comparable, Sendable {
    public var year: Int
    /// 1 to 12.
    public var month: Int

    public init(year: Int, month: Int) {
        self.year = year
        self.month = month
    }

    /// The month `date` falls in, in the calendar's time zone (Gregorian).
    public init(date: Date, calendar: Calendar) {
        let day = DayStamp(date: date, calendar: calendar)
        self.init(year: day.year, month: day.month)
    }

    public var previous: MonthStamp { month == 1 ? MonthStamp(year: year - 1, month: 12) : MonthStamp(year: year, month: month - 1) }
    public var next: MonthStamp { month == 12 ? MonthStamp(year: year + 1, month: 1) : MonthStamp(year: year, month: month + 1) }

    public static func < (lhs: MonthStamp, rhs: MonthStamp) -> Bool { (lhs.year, lhs.month) < (rhs.year, rhs.month) }
}

/// The finished pictures of one month, laid out as a single print of up to nine frames.
public struct MonthlySheet: Equatable, Sendable {
    public static let maxFrames = 9
    /// How long the Salon offers last month's print.
    public static let offerDays = 10

    public let month: MonthStamp
    /// Every photo printed that month, also those that did not fit.
    public let count: Int
    /// The look used most; nil when no look was used twice.
    public let topLookID: String?
    /// Oldest first.
    public let frames: [PrintRecord]

    /// A frame's place, in widths of the picture area.
    public struct Slot: Equatable, Sendable {
        public let x: Double
        public let y: Double
        public let width: Double
        public let height: Double
    }

    /// The month's print, or nil when nothing was printed.
    public init?(prints: [PrintRecord], month: MonthStamp, calendar: Calendar) {
        let all = prints
            .filter { $0.kind != PrintRecord.video && MonthStamp(date: $0.createdAt, calendar: calendar) == month }
            .sorted { $0.createdAt < $1.createdAt }
        guard !all.isEmpty else { return nil }
        self.month = month
        count = all.count
        topLookID = Self.topLook(all)
        frames = Self.choose(all)
    }

    /// A month is ready on its last day.
    public static func isReady(_ month: MonthStamp, today: DayStamp) -> Bool {
        let next = month.next
        return today.dayNumber >= DayStamp(year: next.year, month: next.month, day: 1).dayNumber - 1
    }

    /// The month whose print the Salon should offer today, whether or not anything was printed in it.
    public static func offered(today: DayStamp) -> MonthStamp? {
        let month = MonthStamp(year: today.year, month: today.month)
        if isReady(month, today: today) { return month }
        return today.day <= offerDays ? month.previous : nil
    }

    /// How many frames sit in each row, so that no count leaves a hole.
    public static func rows(_ count: Int) -> [Int] {
        switch count {
        case ...0: return []
        case 1, 2: return [count]
        case 3: return [1, 2]
        case 4: return [2, 2]
        case 5: return [2, 3]
        case 6: return [3, 3]
        case 7: return [1, 3, 3]
        case 8: return [2, 3, 3]
        default: return [3, 3, 3]
        }
    }

    /// Places `count` frames in rows of upright 4:5 pictures. A lone frame above others lies on its side.
    public static func slots(_ count: Int, gap: Double) -> [Slot] {
        var out: [Slot] = []
        var y = 0.0
        let rows = rows(count)
        for n in rows {
            let width = (1 - gap * Double(n - 1)) / Double(n)
            let height = n == 1 && rows.count > 1 ? width * 0.8 : width * 1.25
            for i in 0..<n {
                out.append(Slot(x: Double(i) * (width + gap), y: y, width: width, height: height))
            }
            y += height + gap
        }
        return out
    }

    private static func topLook(_ prints: [PrintRecord]) -> String? {
        var uses: [String: (count: Int, last: Int)] = [:]
        for (i, print) in prints.enumerated() {
            guard let look = print.lookID else { continue }
            uses[look] = ((uses[look]?.count ?? 0) + 1, i)
        }
        // A tie goes to the look used last.
        return uses.filter { $0.value.count > 1 }
            .max { ($0.value.count, $0.value.last) < ($1.value.count, $1.value.last) }?.key
    }

    /// One frame per edit where there are enough, spread over the month.
    /// Further prints of the same edit only fill empty places.
    private static func choose(_ prints: [PrintRecord]) -> [PrintRecord] {
        var seen = Set<UUID>()
        var distinct: [PrintRecord] = []
        var repeats: [PrintRecord] = []
        for print in prints.reversed() {
            if let id = print.documentID, !seen.insert(id).inserted { repeats.append(print) } else { distinct.append(print) }
        }
        distinct.reverse()
        if distinct.count > maxFrames {
            let step = Double(distinct.count - 1) / Double(maxFrames - 1)
            return (0..<maxFrames).map { distinct[Int((Double($0) * step).rounded())] }
        }
        return (distinct + repeats.prefix(maxFrames - distinct.count)).sorted { $0.createdAt < $1.createdAt }
    }
}
