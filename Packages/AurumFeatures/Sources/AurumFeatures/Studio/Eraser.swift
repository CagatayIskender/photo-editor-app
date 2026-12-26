import SwiftUI
import UIKit
import AurumCore
import AurumDesign
import AurumRender

/// A stroke of the eraser, normalised to the photo as shown: points to both sides, the radius to its width.
struct EraserStroke: Identifiable, Equatable {
    let id = UUID()
    var points: [AurumCore.NormalizedPoint]
    var radius: Double
}

/// The finger on the photo while the eraser is out. A stroke is carried out
/// when the finger lifts, and dropped when a second finger joins to zoom.
@MainActor
final class EraserHand: ObservableObject {
    struct Waiting: Identifiable {
        let stroke: EraserStroke
        /// How many removals the photo has once this one is made.
        let count: Int
        var id: UUID { stroke.id }
    }

    /// Under the finger now.
    @Published private(set) var current: EraserStroke?
    /// Finished, and kept in sight until the photo without it arrives.
    @Published private(set) var waiting: [Waiting] = []

    /// The eraser's radius on screen, in points. It keeps that size however
    /// close the photo is, so zooming in makes finer work of it.
    var radius: () -> CGFloat = { 16 }
    /// Carries a stroke out and says how many removals the edit now has.
    var onStroke: (EraserStroke) -> Int = { _ in 0 }

    static func radius(for size: Double) -> CGFloat { 6 + 30 * CGFloat(size) }

    /// `frame` is the photo's on the canvas.
    func brush(_ phase: UITouch.Phase, _ points: [CGPoint], on frame: CGRect) {
        guard frame.width > 0, frame.height > 0 else { return }
        func place(_ p: CGPoint) -> AurumCore.NormalizedPoint {
            AurumCore.NormalizedPoint(
                x: (0.0...1.0).clamp(Double((p.x - frame.minX) / frame.width)),
                y: (0.0...1.0).clamp(Double((p.y - frame.minY) / frame.height))
            )
        }
        switch phase {
        case .began:
            guard let start = points.first, frame.contains(start) else { return }
            current = EraserStroke(points: [place(start)], radius: Double(radius() / frame.width))
        case .moved:
            guard var stroke = current else { return }
            for point in points.map(place) {
                if let last = stroke.points.last, hypot(point.x - last.x, point.y - last.y) < 0.002 { continue }
                stroke.points.append(point)
            }
            if stroke.points.count != current?.points.count { current = stroke }
        case .ended:
            guard let stroke = current else { return }
            current = nil
            waiting.append(Waiting(stroke: stroke, count: onStroke(stroke)))
        default:
            current = nil
        }
    }

    /// Lets go of the strokes the photo in view no longer needs: those it was
    /// made without, and those undone or failed before they were made.
    func settle(shown: Int, inDocument: Int, isTouching: Bool) {
        let left = waiting.filter { $0.count > shown && (isTouching || $0.count <= inDocument) }
        guard left.count != waiting.count else { return }
        withAnimation(Motion.respectingReduceMotion(.easeOut(duration: 0.32))) { waiting = left }
    }
}

/// What has been brushed over, in gold: breathing while the photo is filled in, then gone with it.
struct EraserStrokes: View {
    @ObservedObject var hand: EraserHand
    @ObservedObject var scheduler: PreviewScheduler
    /// Removals in the edit, whether or not the photo shows them yet.
    let inDocument: Int
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    private struct Progress: Equatable {
        var shown: Int
        var inDocument: Int
        var isTouching: Bool
    }

    var body: some View {
        let progress = Progress(shown: scheduler.touchesShown.removals, inDocument: inDocument, isTouching: scheduler.isTouching)
        ZStack {
            ForEach(hand.waiting) { waiting in
                Breathing(isStill: reduceMotion || !Motion.loopsEnabled) { mark(waiting.stroke) }
                    .transition(.opacity)
            }
            if let stroke = hand.current { mark(stroke).opacity(0.5) }
        }
        .allowsHitTesting(false)
        .accessibilityHidden(true)
        .onChange(of: progress) { hand.settle(shown: $0.shown, inDocument: $0.inDocument, isTouching: $0.isTouching) }
    }

    private func mark(_ stroke: EraserStroke) -> some View {
        GeometryReader { geo in
            Path { path in
                let points = stroke.points.map { CGPoint(x: CGFloat($0.x) * geo.size.width, y: CGFloat($0.y) * geo.size.height) }
                guard let first = points.first else { return }
                path.move(to: first)
                // A single tap still leaves a round mark.
                for point in points.count > 1 ? Array(points.dropFirst()) : points { path.addLine(to: point) }
            }
            .stroke(AurumColor.accent, style: StrokeStyle(lineWidth: CGFloat(stroke.radius) * 2 * geo.size.width, lineCap: .round, lineJoin: .round))
        }
    }

    private struct Breathing<Content: View>: View {
        let isStill: Bool
        @ViewBuilder let content: Content
        @State private var isFull = false

        var body: some View {
            content
                .opacity(isStill ? 0.5 : isFull ? 0.6 : 0.32)
                .onAppear {
                    guard !isStill else { return }
                    withAnimation(.easeInOut(duration: 0.62).repeatForever(autoreverses: true)) { isFull = true }
                }
        }
    }
}

/// The eraser's size, over the middle of the photo while its dial turns.
struct EraserSize: View {
    let size: Double
    @State private var isShown = false
    @State private var opened: Double?

    var body: some View {
        let side = EraserHand.radius(for: size) * 2
        ZStack {
            Circle().fill(AurumColor.accent.opacity(0.35))
            Circle().stroke(AurumColor.textPrimary, lineWidth: 1.5)
        }
        .frame(width: side, height: side)
        .opacity(isShown ? 1 : 0)
        .allowsHitTesting(false)
        .accessibilityHidden(true)
        .task(id: size) {
            // Not when the eraser is only taken out.
            guard let opened, opened != size || isShown else {
                self.opened = size
                return
            }
            isShown = true
            try? await Task.sleep(nanoseconds: 500_000_000)
            guard !Task.isCancelled else { return }
            withAnimation(Motion.respectingReduceMotion(.easeOut(duration: 0.3))) { isShown = false }
        }
    }
}

extension Array where Element == PhotoTouch {
    var removals: Int { filter { $0.kind == .remove }.count }
}
