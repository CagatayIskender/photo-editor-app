import Foundation

/// Decides which steps of a scroll are felt. A slow finger feels every one; a
/// fast throw passes more than a hand can tell apart, so there the ticks keep
/// their distance and never run together into a buzz.
///
/// Mirrors `ScrollTicker.kt`.
public struct ScrollTicker {
    /// The least time between two ticks, in seconds: about eighteen a second.
    public static let gap = 0.055

    private var place: Int?
    private var last: TimeInterval?

    public init() {}

    /// Where the scroll is when a finger takes hold of it.
    public mutating func start(at place: Int) { self.place = place }

    /// True when arriving at step `at`, at `time`, should be felt.
    public mutating func moved(to at: Int, time: TimeInterval) -> Bool {
        let from = place
        place = at
        guard let from, from != at else { return false }
        if let last, time - last < Self.gap { return false }
        last = time
        return true
    }
}
