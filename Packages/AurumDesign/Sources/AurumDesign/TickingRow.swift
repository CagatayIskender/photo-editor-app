import AurumCore
import QuartzCore
import SwiftUI
import UIKit

/// A sideways scrolling row that can be felt: one light tick for each item
/// that passes under the finger and while the row runs on, never when the app
/// itself scrolls it. The same as `rememberTickingListState` on Android.
public struct TickingRow<Content: View>: View {
    let step: CGFloat
    let snaps: Bool
    let content: Content

    /// `step` is the distance between two items. A row that `snaps` always
    /// comes to rest on a whole number of steps.
    public init(every step: CGFloat = 64, snaps: Bool = false, @ViewBuilder content: () -> Content) {
        self.step = max(step, 1)
        self.snaps = snaps
        self.content = content()
    }

    public var body: some View {
        if snaps, #available(iOS 17.0, *) {
            row(settles: false).scrollTargetBehavior(WholeSteps(step: step))
        } else {
            row(settles: snaps)
        }
    }

    private func row(settles: Bool) -> some View {
        ScrollView(.horizontal, showsIndicators: false) {
            content.background(ScrollFeeler(step: step, settles: settles).accessibilityHidden(true))
        }
    }
}

@available(iOS 17.0, *)
private struct WholeSteps: ScrollTargetBehavior {
    let step: CGFloat

    func updateTarget(_ target: inout ScrollTarget, context: TargetContext) {
        target.rect.origin.x = (target.rect.origin.x / step).rounded() * step
    }
}

/// Lies behind a row's content and watches the scroll view it is in. SwiftUI
/// itself doesn't say on iOS 16 whether a finger or the app is scrolling.
private struct ScrollFeeler: UIViewRepresentable {
    let step: CGFloat
    let settles: Bool

    func makeUIView(context: Context) -> FeelerView { FeelerView() }

    func updateUIView(_ view: FeelerView, context: Context) {
        view.step = step
        view.settles = settles
    }
}

private final class FeelerView: UIView {
    var step: CGFloat = 64
    /// Brings the row to rest on a whole step, where iOS doesn't do that by itself.
    var settles = false

    private var watch: NSKeyValueObservation?
    private weak var scroll: UIScrollView?
    private var ticker = ScrollTicker()
    /// True from a finger's first movement until the row has run out.
    private var isHandled = false
    private var lastX: CGFloat = 0

    override func didMoveToWindow() {
        super.didMoveToWindow()
        isUserInteractionEnabled = false
        watch = nil
        scroll?.panGestureRecognizer.removeTarget(self, action: #selector(panned(_:)))
        scroll = nil
        guard window != nil else { return }
        var parent = superview
        while let view = parent, !(view is UIScrollView) { parent = view.superview }
        guard let found = parent as? UIScrollView else { return }
        scroll = found
        if settles { found.decelerationRate = .fast }
        found.panGestureRecognizer.addTarget(self, action: #selector(panned(_:)))
        watch = found.observe(\.contentOffset) { [weak self] _, _ in
            MainActor.assumeIsolated { self?.moved() }
        }
    }

    private func moved() {
        guard let scroll else { return }
        let x = scroll.contentOffset.x
        defer { lastX = x }
        guard scroll.isTracking || scroll.isDragging || scroll.isDecelerating else {
            isHandled = false
            return
        }
        // Pulling past either end passes nothing.
        let end = max(scroll.contentSize.width - scroll.bounds.width, 0)
        let place = Int((min(max(x, 0), end) / step).rounded())
        if !isHandled {
            isHandled = true
            ticker.start(at: place)
            Haptics.prepareToRoll()
        } else if ticker.moved(to: place, time: CACurrentMediaTime()) {
            Haptics.roll()
        }
        if settles, !scroll.isTracking, scroll.isDecelerating, x > 0, x < end, abs(x - lastX) < 1 { settle() }
    }

    @objc private func panned(_ pan: UIPanGestureRecognizer) {
        guard settles, pan.state == .ended || pan.state == .cancelled else { return }
        // Let go without a push, the row would stay between two steps.
        DispatchQueue.main.async { [weak self] in
            guard let self, let scroll = self.scroll, !scroll.isTracking, !scroll.isDecelerating else { return }
            self.settle()
        }
    }

    private func settle() {
        guard let scroll else { return }
        let x = (scroll.contentOffset.x / step).rounded() * step
        guard abs(x - scroll.contentOffset.x) > 0.5 else { return }
        scroll.setContentOffset(CGPoint(x: x, y: scroll.contentOffset.y), animated: !UIAccessibility.isReduceMotionEnabled)
    }
}
