import SwiftUI
import UIKit
import AurumDesign

/// How closely the photo is being looked at, and where. Scale 1 is the whole
/// photo; the offset moves its middle away from the middle of the canvas.
/// Everything a finger does lands at once; what happens after it lifts slows
/// to a stop.
@MainActor
final class PhotoZoom: ObservableObject {
    @Published private(set) var scale: CGFloat = 1
    @Published private(set) var offset: CGSize = .zero

    /// The canvas, and the whole photo as it fits on it, in points.
    private var viewport: CGSize = .zero
    private var photo: CGSize = .zero
    /// The scale at which one pixel of the photo is one pixel of the screen.
    private var actual: CGFloat = 1
    /// The scale the fingers ask for; the photo resists beyond its limits.
    private var asked: CGFloat = 1

    var isZoomed: Bool { scale > 1.01 }
    /// Where a double tap goes: the photo's own pixels, and at least twice the fitted size when it has few.
    private var closeUp: CGFloat { min(max(actual, 2), 8) }
    private var most: CGFloat { max(closeUp * 1.5, 5) }

    func layout(viewport: CGSize, photo: CGSize, actual: CGFloat) {
        guard viewport != self.viewport || photo != self.photo || actual != self.actual else { return }
        self.viewport = viewport
        self.photo = photo
        self.actual = actual
    }

    func hold() { asked = scale }

    func pinch(by factor: CGFloat, around centroid: CGPoint) {
        asked = min(max(asked * factor, 0.3), most * 3)
        let next: CGFloat
        if asked < 1 {
            next = 1 - (1 - asked) * 0.35
        } else if asked > most {
            next = most * (1 + (asked / most - 1) * 0.15)
        } else {
            next = asked
        }
        offset = Self.offset(offset, from: scale, to: next, around: focus(centroid))
        scale = next
    }

    /// Moves the photo with the finger. While pinching it may leave its limits until the fingers lift.
    func pan(by d: CGPoint, isPinching: Bool) {
        let moved = CGSize(width: offset.width + d.x, height: offset.height + d.y)
        offset = isPinching ? moved : held(moved, at: scale)
    }

    /// Fingers are off: back inside the limits, or coasting on.
    func release(velocity: CGPoint = .zero) {
        let target = min(max(scale, 1), most)
        let rest = held(offset, at: target)
        if target != scale || rest != offset {
            return glide(to: target, rest)
        }
        guard !UIAccessibility.isReduceMotionEnabled, hypot(velocity.x, velocity.y) > 80 else { return }
        let ahead = held(CGSize(width: offset.width + velocity.x * 0.33, height: offset.height + velocity.y * 0.33), at: scale)
        // The curve leaves at the finger's own speed: three times the distance per second at the start.
        withAnimation(.timingCurve(0.2, 0.6, 0.35, 1, duration: 1)) { offset = ahead }
    }

    /// From the whole photo to its actual size around `point`, and back.
    func toggle(at point: CGPoint? = nil) {
        guard !isZoomed else { return fit() }
        let to = closeUp
        let around = focus(point ?? CGPoint(x: viewport.width / 2, y: viewport.height / 2))
        glide(to: to, held(Self.offset(offset, from: scale, to: to, around: around), at: to))
    }

    func fit() { glide(to: 1, .zero) }

    /// The photo's frame on the canvas.
    var frame: CGRect {
        let size = CGSize(width: photo.width * scale, height: photo.height * scale)
        return CGRect(
            x: viewport.width / 2 + offset.width - size.width / 2,
            y: viewport.height / 2 + offset.height - size.height / 2,
            width: size.width, height: size.height
        )
    }

    /// The part of the photo in view, 0...1.
    var visible: CGRect {
        let f = frame
        guard f.width > 0, f.height > 0 else { return CGRect(x: 0, y: 0, width: 1, height: 1) }
        let seen = f.intersection(CGRect(origin: .zero, size: viewport))
        guard !seen.isNull else { return .zero }
        return CGRect(x: (seen.minX - f.minX) / f.width, y: (seen.minY - f.minY) / f.height, width: seen.width / f.width, height: seen.height / f.height)
    }

    private func focus(_ p: CGPoint) -> CGPoint {
        CGPoint(x: p.x - viewport.width / 2, y: p.y - viewport.height / 2)
    }

    private static func offset(_ o: CGSize, from: CGFloat, to: CGFloat, around f: CGPoint) -> CGSize {
        CGSize(width: f.x - (f.x - o.width) * to / from, height: f.y - (f.y - o.height) * to / from)
    }

    private func held(_ o: CGSize, at s: CGFloat) -> CGSize {
        let x = max(0, (photo.width * s - viewport.width) / 2)
        let y = max(0, (photo.height * s - viewport.height) / 2)
        return CGSize(width: min(max(o.width, -x), x), height: min(max(o.height, -y), y))
    }

    private func glide(to s: CGFloat, _ o: CGSize) {
        asked = s
        withAnimation(Motion.respectingReduceMotion(.timingCurve(0.16, 1, 0.3, 1, duration: 0.55))) {
            scale = s
            offset = o
        }
    }
}

/// The canvas's touch surface. UIKit recognisers, because a pinch has to know
/// where the fingers are to zoom around them. Overlays lie above it and take
/// their own touches.
struct PhotoSurface: UIViewRepresentable {
    let zoom: PhotoZoom
    /// Given while one finger brushes over the photo; two still zoom and move it.
    let eraser: EraserHand?
    /// Where on the view the tap was.
    let onTap: (CGPoint) -> Void
    /// +1 for the next look, -1 for the previous one.
    let onSwipe: (Int) -> Void
    let onCompare: (Bool) -> Void

    func makeCoordinator() -> Coordinator { Coordinator(self) }

    func makeUIView(context: Context) -> UIView {
        let c = context.coordinator
        let view = BrushView()
        view.isAccessibilityElement = false
        view.isMultipleTouchEnabled = true
        view.onBrush = { [weak c] phase, points in c?.brushed(phase, points) }
        let pinch = UIPinchGestureRecognizer(target: c, action: #selector(Coordinator.pinched(_:)))
        let pan = UIPanGestureRecognizer(target: c, action: #selector(Coordinator.panned(_:)))
        pan.maximumNumberOfTouches = 2
        let double = UITapGestureRecognizer(target: c, action: #selector(Coordinator.doubleTapped(_:)))
        double.numberOfTapsRequired = 2
        let single = UITapGestureRecognizer(target: c, action: #selector(Coordinator.tapped(_:)))
        let hold = UILongPressGestureRecognizer(target: c, action: #selector(Coordinator.held(_:)))
        hold.minimumPressDuration = 0.25
        hold.allowableMovement = 12
        for recogniser in [pinch, pan, double, single, hold] as [UIGestureRecognizer] {
            recogniser.delegate = c
            view.addGestureRecognizer(recogniser)
        }
        c.oneFinger = [double, single, hold]
        c.pan = pan
        return view
    }

    func updateUIView(_ view: UIView, context: Context) { context.coordinator.update(self) }

    @MainActor
    final class Coordinator: NSObject, UIGestureRecognizerDelegate {
        private(set) var surface: PhotoSurface
        /// What one finger does while it isn't brushing.
        var oneFinger: [UIGestureRecognizer] = []
        weak var pan: UIPanGestureRecognizer?
        private var isPinching = false
        private var isPanning = false
        private var hasPinched = false

        init(_ surface: PhotoSurface) { self.surface = surface }

        func update(_ next: PhotoSurface) {
            surface = next
            let isErasing = next.eraser != nil
            for recogniser in oneFinger where recogniser.isEnabled == isErasing { recogniser.isEnabled = !isErasing }
            pan?.minimumNumberOfTouches = isErasing ? 2 : 1
        }

        func brushed(_ phase: UITouch.Phase, _ points: [CGPoint]) {
            surface.eraser?.brush(phase, points, on: surface.zoom.frame)
        }

        func gestureRecognizer(_ a: UIGestureRecognizer, shouldRecognizeSimultaneouslyWith b: UIGestureRecognizer) -> Bool {
            (a is UIPinchGestureRecognizer && b is UIPanGestureRecognizer) || (a is UIPanGestureRecognizer && b is UIPinchGestureRecognizer)
                || (a is UITapGestureRecognizer && b is UITapGestureRecognizer)
        }

        @objc func pinched(_ g: UIPinchGestureRecognizer) {
            let zoom = surface.zoom
            switch g.state {
            case .began:
                isPinching = true
                hasPinched = true
                zoom.hold()
            case .changed:
                guard g.numberOfTouches > 1 else { return }
                zoom.pinch(by: g.scale, around: g.location(in: g.view))
                g.scale = 1
            case .ended, .cancelled, .failed:
                isPinching = false
                if !isPanning { finish() }
            default: break
            }
        }

        @objc func panned(_ g: UIPanGestureRecognizer) {
            let zoom = surface.zoom
            switch g.state {
            case .began:
                isPanning = true
                hasPinched = isPinching
            case .changed:
                guard isPinching || zoom.isZoomed else { return }
                zoom.pan(by: g.translation(in: g.view), isPinching: isPinching)
                g.setTranslation(.zero, in: g.view)
            case .ended:
                isPanning = false
                let t = g.translation(in: g.view)
                if surface.eraser == nil, !hasPinched, !zoom.isZoomed, abs(t.x) > 56, abs(t.x) > abs(t.y) * 1.5 {
                    surface.onSwipe(t.x < 0 ? 1 : -1)
                } else if !isPinching {
                    finish(velocity: g.velocity(in: g.view))
                }
            case .cancelled, .failed:
                isPanning = false
                if !isPinching { finish() }
            default: break
            }
        }

        private func finish(velocity: CGPoint = .zero) {
            surface.zoom.release(velocity: surface.zoom.isZoomed ? velocity : .zero)
        }

        @objc func doubleTapped(_ g: UITapGestureRecognizer) {
            surface.zoom.toggle(at: g.location(in: g.view))
            Haptics.detent()
        }

        @objc func tapped(_ g: UITapGestureRecognizer) { surface.onTap(g.location(in: g.view)) }

        @objc func held(_ g: UILongPressGestureRecognizer) {
            switch g.state {
            case .began: surface.onCompare(true)
            case .ended, .cancelled, .failed: surface.onCompare(false)
            default: break
            }
        }
    }
}

/// Hands on where one finger goes, until a second one joins it.
private final class BrushView: UIView {
    var onBrush: ((UITouch.Phase, [CGPoint]) -> Void)?
    private var finger: UITouch?

    override func touchesBegan(_ touches: Set<UITouch>, with event: UIEvent?) {
        guard finger == nil, touches.count == 1, let touch = touches.first, event?.allTouches?.count == 1 else { return drop() }
        finger = touch
        onBrush?(.began, [touch.location(in: self)])
    }

    override func touchesMoved(_ touches: Set<UITouch>, with event: UIEvent?) {
        guard let finger, touches.contains(finger) else { return }
        onBrush?(.moved, (event?.coalescedTouches(for: finger) ?? [finger]).map { $0.location(in: self) })
    }

    override func touchesEnded(_ touches: Set<UITouch>, with event: UIEvent?) {
        guard let finger, touches.contains(finger) else { return }
        self.finger = nil
        onBrush?(.ended, [finger.location(in: self)])
    }

    override func touchesCancelled(_ touches: Set<UITouch>, with event: UIEvent?) { drop() }

    private func drop() {
        guard finger != nil else { return }
        finger = nil
        onBrush?(.cancelled, [])
    }
}

/// The whole photo, small, with the part in view left bright.
struct ZoomMap: View {
    let image: CGImage
    @ObservedObject var zoom: PhotoZoom

    var body: some View {
        let ratio = CGFloat(image.width) / CGFloat(max(image.height, 1))
        let size = ratio >= 1 ? CGSize(width: 76, height: 76 / ratio) : CGSize(width: 76 * ratio, height: 76)
        let v = zoom.visible
        let seen = CGRect(x: v.minX * size.width, y: v.minY * size.height, width: v.width * size.width, height: v.height * size.height)
        ZStack {
            Image(decorative: image, scale: 1).resizable()
            AurumColor.background.opacity(0.6)
                .mask {
                    Path { p in
                        p.addRect(CGRect(origin: .zero, size: size))
                        p.addRect(seen)
                    }
                    .fill(style: FillStyle(eoFill: true))
                }
            Path(seen).stroke(AurumColor.accent, lineWidth: 1)
        }
        .frame(width: size.width, height: size.height)
        .border(AurumColor.textPrimary.opacity(0.8), width: 1)
        .allowsHitTesting(false)
        .accessibilityHidden(true)
    }
}
