import SwiftUI
import UIKit
import AurumCore
import AurumDesign
import AurumRender

/// The video's text over its picture, drawn by the code that draws the
/// export. The selected text stands still in a gold frame while the video is
/// paused; before it has words, a faint hint holds its place.
///
/// A tap on a text takes it up. One finger drags it, two scale and turn it,
/// wherever the second lands. A tap beside it lets it go, and any other tap
/// plays or pauses.
struct VideoTextStage: UIViewRepresentable {
    @ObservedObject var model: VideoEditorViewModel
    /// Where the picture sits in this view.
    let picture: CGRect

    func makeCoordinator() -> Coordinator { Coordinator(model: model) }

    func makeUIView(context: Context) -> TextStageView {
        let view = TextStageView()
        context.coordinator.attach(to: view)
        return view
    }

    func updateUIView(_ view: TextStageView, context: Context) {
        context.coordinator.model = model
        let selected = model.isPlaying ? nil : model.selectedLayer.flatMap { $0.isVisible(at: model.playhead) ? $0 : nil }
        view.contents = TextStageView.Contents(
            overlays: model.project.overlays(at: model.playhead, atRest: selected?.id),
            arranged: selected?.overlay,
            picture: picture
        )
    }

    @MainActor
    final class Coordinator: NSObject, UIGestureRecognizerDelegate {
        var model: VideoEditorViewModel
        private weak var view: TextStageView?
        private let pan = UIPanGestureRecognizer()
        private let pinch = UIPinchGestureRecognizer()
        private let rotation = UIRotationGestureRecognizer()
        /// The text in hand, and whether it has started to move.
        private var target: UUID?
        private var isMoving = false
        /// Drag, pinch and turn overlap; the change ends with the last of them.
        private var active: Set<ObjectIdentifier> = []

        init(model: VideoEditorViewModel) { self.model = model }

        func attach(to view: TextStageView) {
            self.view = view
            pan.maximumNumberOfTouches = 2
            for gesture in [pan, pinch, rotation] {
                gesture.addTarget(self, action: #selector(move(_:)))
                gesture.delegate = self
                view.addGestureRecognizer(gesture)
            }
            view.addGestureRecognizer(UITapGestureRecognizer(target: self, action: #selector(tap(_:))))
        }

        private func text(at point: CGPoint) -> UUID? {
            guard let picture = view?.contents.picture else { return nil }
            return VideoTextStage.text(at: point, layers: model.project.layers, playhead: model.playhead, picture: picture, bounds: { TextStageView.bounds(of: $0) })
        }

        @objc private func tap(_ gesture: UITapGestureRecognizer) {
            if !model.isPlaying, let id = text(at: gesture.location(in: view)) {
                model.selectText(id)
                Haptics.detent()
            } else if model.selectedLayerID != nil {
                model.putDownText()
            } else {
                model.togglePlay()
            }
        }

        @objc private func move(_ gesture: UIGestureRecognizer) {
            switch gesture.state {
            case .began, .changed:
                active.insert(ObjectIdentifier(gesture))
                if gesture === pan, gesture.state == .began {
                    let moved = pan.translation(in: view), now = pan.location(in: view)
                    if target == nil { target = text(at: CGPoint(x: now.x - moved.x, y: now.y - moved.y)) }
                }
                if target == nil, gesture.numberOfTouches > 1 {
                    let touched = (0..<gesture.numberOfTouches).compactMap { text(at: gesture.location(ofTouch: $0, in: view)) }
                    target = touched.first ?? model.selectedLayerID
                }
                apply(gesture)
            case .ended, .cancelled, .failed:
                active.remove(ObjectIdentifier(gesture))
                guard active.isEmpty else { return }
                target = nil
                if isMoving {
                    isMoving = false
                    model.endInteraction()
                }
            default:
                break
            }
        }

        /// Hands on what the gesture did since the last call.
        private func apply(_ gesture: UIGestureRecognizer) {
            var shift = CGPoint.zero, zoom = 1.0, turn = 0.0
            if gesture === pan {
                shift = pan.translation(in: view)
                pan.setTranslation(.zero, in: view)
            } else if gesture === pinch {
                zoom = Double(pinch.scale)
                pinch.scale = 1
            } else {
                turn = Double(rotation.rotation) * 180 / .pi
                rotation.rotation = 0
            }
            guard let target, let picture = view?.contents.picture, picture.width > 0, picture.height > 0 else { return }
            if !isMoving {
                isMoving = true
                model.selectText(target)
                model.beginInteraction()
            }
            model.placeSelectedText(dx: Double(shift.x / picture.width), dy: Double(shift.y / picture.height), zoom: zoom, rotation: turn)
        }

        func gestureRecognizerShouldBegin(_ gesture: UIGestureRecognizer) -> Bool { !model.isPlaying }

        func gestureRecognizer(_ gesture: UIGestureRecognizer, shouldRecognizeSimultaneouslyWith other: UIGestureRecognizer) -> Bool {
            other === pan || other === pinch || other === rotation
        }
    }

    /// The topmost text on screen under a point, with room around small ones for a finger.
    nonisolated static func text(at point: CGPoint, layers: [TimedLayer], playhead: Seconds, picture: CGRect, bounds: (Overlay) -> CGRect) -> UUID? {
        let reach: CGFloat = 12
        return layers.last { layer in
            let o = layer.overlay
            guard layer.isVisible(at: playhead), !o.isHidden, case .text = o.content else { return false }
            let scale = CGFloat(o.scale) * picture.width / OverlayRasterizer.referenceWidth
            let dx = point.x - picture.minX - CGFloat(o.center.x) * picture.width
            let dy = point.y - picture.minY - CGFloat(o.center.y) * picture.height
            let back = CGFloat(-o.rotationDegrees * .pi / 180)
            let box = bounds(o)
            let halfWidth = max(box.width / 2 * scale + reach, Size.touch / 2)
            let halfHeight = max(box.height / 2 * scale + reach, Size.touch / 2)
            return abs(dx * cos(back) - dy * sin(back)) <= halfWidth && abs(dx * sin(back) + dy * cos(back)) <= halfHeight
        }?.id
    }
}

final class TextStageView: UIView {
    struct Contents: Equatable {
        var overlays: [Overlay] = []
        /// The selected text, which wears the frame.
        var arranged: Overlay?
        var picture: CGRect = .zero
    }

    var contents = Contents() {
        didSet { if contents != oldValue { setNeedsDisplay() } }
    }

    override init(frame: CGRect) {
        super.init(frame: frame)
        isOpaque = false
        backgroundColor = .clear
        contentMode = .redraw
        isMultipleTouchEnabled = true
    }

    @available(*, unavailable)
    required init?(coder: NSCoder) { fatalError("init(coder:) is not used") }

    override func draw(_ rect: CGRect) {
        guard let cg = UIGraphicsGetCurrentContext(), contents.picture.width > 0 else { return }
        let picture = contents.picture
        cg.translateBy(x: picture.minX, y: picture.minY)
        cg.saveGState()
        cg.clip(to: CGRect(origin: .zero, size: picture.size))
        OverlayRasterizer.draw(contents.overlays, canvasSize: picture.size, in: cg)
        if let arranged = contents.arranged, arranged.isBlank {
            var hint = Self.hinting(arranged)
            hint.opacity = 0.45
            OverlayRasterizer.draw([hint], canvasSize: picture.size, in: cg)
        }
        cg.restoreGState()
        if let arranged = contents.arranged { drawFrame(around: arranged, in: cg) }
    }

    private func drawFrame(around overlay: Overlay, in cg: CGContext) {
        let size = contents.picture.size
        let scale = CGFloat(overlay.scale) * size.width / OverlayRasterizer.referenceWidth
        let box = Self.bounds(of: overlay)
        cg.saveGState()
        cg.translateBy(x: CGFloat(overlay.center.x) * size.width, y: CGFloat(overlay.center.y) * size.height)
        cg.rotate(by: CGFloat(overlay.rotationDegrees * .pi / 180))
        cg.setStrokeColor(UIColor(AurumColor.accent).cgColor)
        cg.setLineWidth(1)
        cg.setLineDash(phase: 0, lengths: [4, 3])
        cg.stroke(CGRect(x: box.minX * scale, y: box.minY * scale, width: box.width * scale, height: box.height * scale).insetBy(dx: -6, dy: -6))
        cg.restoreGState()
    }

    /// How much room a text takes while it is arranged; a hint stands in for missing words.
    static func bounds(of overlay: Overlay) -> CGRect { OverlayRasterizer.bounds(of: hinting(overlay)) }

    private static func hinting(_ overlay: Overlay) -> Overlay {
        guard overlay.isBlank, case .text(var text) = overlay.content else { return overlay }
        text.text = String(localized: "Your words")
        var o = overlay
        o.content = .text(text)
        return o
    }
}
