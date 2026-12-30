import UIKit

/// The app's haptic vocabulary. Every slider detent, look application and
/// export gets a light, consistent touch.
@MainActor
public enum Haptics {
    private static let selection = UISelectionFeedbackGenerator()
    private static let soft = UIImpactFeedbackGenerator(style: .soft)
    private static let rigid = UIImpactFeedbackGenerator(style: .rigid)
    private static let notification = UINotificationFeedbackGenerator()

    /// A slider crossed a detent or a segmented choice changed.
    public static func detent() {
        selection.selectionChanged()
    }

    /// An item passed by in a scroll: the lightest tick there is. iOS keeps
    /// it silent when system haptics are off.
    public static func roll() {
        selection.selectionChanged()
        selection.prepare()
    }

    /// Wakes the motor as a scroll begins, so the first tick isn't late.
    public static func prepareToRoll() {
        selection.prepare()
    }

    /// A firmer notch: a dial's neutral point, or its end.
    public static func stop() {
        rigid.impactOccurred(intensity: 0.6)
    }

    /// A look or tool was applied.
    public static func apply() {
        soft.impactOccurred(intensity: 0.7)
    }

    /// An export or purchase finished.
    public static func success() {
        notification.notificationOccurred(.success)
    }

    public static func warning() {
        notification.notificationOccurred(.warning)
    }
}
