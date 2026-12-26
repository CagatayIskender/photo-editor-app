import SwiftUI
import AurumCore
import AurumDesign

/// A template playing silently on its card: its own cuts, transitions, look
/// and effects over the bundled photos. There is no video file and no decoder
/// behind it; the look is rendered once per photo and the rest is drawn, so
/// scrolling stays smooth and a changed template changes its preview.
struct TemplatePreviewPicture: View {
    let template: TemplateDefinition
    let gallery: SampleGallery
    let photos: [SamplePhoto]
    let swatch: [Color]
    /// False while another page covers the cards.
    let isPlaying: Bool

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var pictures: [CGImage] = []
    @State private var start: Date?

    private static let photosPerCard = 4
    /// The pictures' longest side: sharp enough for a card in two columns.
    private static let previewPixels = 600

    /// Cards side by side and one above the other start on different photos.
    static func photos(forCard index: Int) -> [SamplePhoto] {
        (0..<photosPerCard).map { SamplePhoto.at((index % 2) * 3 + index / 2 + $0) }
    }

    private var plays: Bool { isPlaying && !reduceMotion && Motion.loopsEnabled && pictures.count == photos.count }

    var body: some View {
        LinearGradient(colors: swatch.count >= 2 ? swatch : [AurumColor.surfaceRaised, AurumColor.surface], startPoint: .topTrailing, endPoint: .bottomLeading)
            .overlay {
                if let first = pictures.first {
                    // Starts from the first cut once every picture is there; until then the first one stands still.
                    if let start, let preview = TemplatePreview(template: template, pictureCount: photos.count) {
                        TimelineView(.animation(paused: !plays)) { timeline in
                            Canvas { context, size in
                                let t = max(0, timeline.date.timeIntervalSince(start))
                                PreviewPainter(context: context, size: size, pictures: pictures).draw(preview.frame(at: t), t: t)
                            }
                        }
                    } else {
                        Image(decorative: first, scale: 1).resizable().scaledToFill().transition(.aurumDevelop)
                    }
                }
            }
            .clipped()
            .animation(Motion.settle, value: pictures.isEmpty)
            .task(id: template.id) {
                guard pictures.count < photos.count else { return }
                pictures = []
                for photo in photos {
                    guard let image = await gallery.image(photo, lookID: template.lookID, maxPixelSize: Self.previewPixels) else { return }
                    pictures.append(image)
                }
                if !reduceMotion, Motion.loopsEnabled { start = Date() }
            }
            .accessibilityHidden(true)
    }
}

private struct PreviewPainter {
    let context: GraphicsContext
    let size: CGSize
    let pictures: [CGImage]

    private var bounds: CGRect { CGRect(origin: .zero, size: size) }

    func draw(_ frame: TemplatePreview.Frame, t: Double) {
        let fx = frame.effects
        // A shaken or pulsing camera moves in, so the edges never show.
        let camera = max(fx.zoom, 1 + max(abs(fx.offsetX), abs(fx.offsetY)) * 2, 1)
        let dx = fx.offsetX * size.width, dy = fx.offsetY * size.height
        var lit = context
        if abs(fx.exposure - 1) >= 0.004 { lit.addFilter(.brightness((fx.exposure - 1) * 0.5)) }

        func incoming(_ alpha: Double = 1, x: Double = 0, in canvas: GraphicsContext? = nil) {
            picture(frame.picture, scale: frame.scale * camera, dx: dx + x, dy: dy, alpha: alpha, in: canvas ?? lit)
        }
        func outgoing(_ alpha: Double = 1, x: Double = 0, closer: Double = 1, in canvas: GraphicsContext? = nil) {
            guard let index = frame.outgoing else { return }
            picture(index, scale: frame.outgoingScale * camera * closer, dx: dx + x, dy: dy, alpha: alpha, in: canvas ?? lit)
        }
        let p = frame.progress
        switch frame.transition {
        case .cut:
            incoming()
        case .dissolve:
            outgoing()
            incoming(p)
        case .dipToBlack:
            context.fill(Path(bounds), with: .color(.black))
            if p < 0.5 { outgoing(1 - p * 2) } else { incoming(p * 2 - 1) }
        case .slide:
            let edge = size.width * (1 - p * p * (3 - 2 * p))
            var left = lit, right = lit
            left.clip(to: Path(CGRect(x: 0, y: 0, width: edge, height: size.height)))
            right.clip(to: Path(CGRect(x: edge, y: 0, width: size.width - edge, height: size.height)))
            outgoing(x: edge - size.width, in: left)
            incoming(x: edge, in: right)
        case .zoom:
            outgoing(closer: 1 + 0.25 * p)
            incoming(p)
        }

        if fx.tracking > 0.02 { tape(frame.picture, scale: frame.scale * camera, strength: fx.tracking, t: t, in: lit) }
        if fx.leak > 0.02 {
            let strength = min(fx.leak, 1) * 0.6
            var screen = context
            screen.blendMode = .screen
            let colors = Gradient(colors: [
                Color(red: 1, green: 0.62, blue: 0.24).opacity(strength),
                Color(red: 0.94, green: 0.32, blue: 0.26).opacity(strength * 0.5),
                .clear
            ])
            let centre = CGPoint(x: size.width * fx.leakPosition, y: size.height * 0.96)
            screen.fill(Path(bounds), with: .radialGradient(colors, center: centre, startRadius: 0, endRadius: size.height * 0.75))
        }
        if fx.glitter > 0.02 { sparkles(fx.glitter, t: t) }
    }

    /// Aspect fill, `scale` closer around the centre, moved by `dx` and `dy` points.
    private func picture(_ index: Int, scale: Double, dx: Double, dy: Double, alpha: Double, in canvas: GraphicsContext) {
        guard pictures.indices.contains(index) else { return }
        let image = pictures[index]
        let s = max(size.width / CGFloat(image.width), size.height / CGFloat(image.height)) * scale
        let w = CGFloat(image.width) * s, h = CGFloat(image.height) * s
        var canvas = canvas
        canvas.opacity = min(max(alpha, 0), 1)
        canvas.draw(Image(decorative: image, scale: 1), in: CGRect(x: (size.width - w) / 2 + dx, y: (size.height - h) / 2 + dy, width: w, height: h))
    }

    /// Two or three bands of the picture slip sideways, a new set on every frame of tape.
    private func tape(_ index: Int, scale: Double, strength: Double, t: Double, in canvas: GraphicsContext) {
        let frame = (t * 24).rounded(.down)
        for i in 0..<3 {
            let salt = Double(i) * 3.1
            let height = size.height * (0.02 + 0.07 * chance(frame, salt))
            let top = chance(frame, salt + 1) * (size.height - height)
            let shift = size.width * strength * (0.015 + 0.035 * chance(frame, salt + 2)) * (i % 2 == 0 ? 1 : -1)
            var band = canvas
            band.clip(to: Path(CGRect(x: 0, y: top, width: size.width, height: height)))
            picture(index, scale: scale, dx: shift, dy: 0, alpha: 1, in: band)
        }
    }

    private func sparkles(_ density: Double, t: Double) {
        let frame = (t * 12).rounded(.down)
        var light = context
        light.blendMode = .plusLighter
        for i in 0..<Int((density * 34).rounded()) {
            let salt = Double(i) * 2.7
            let k = chance(frame, salt + 2)
            let radius = size.width * (0.002 + 0.006 * k * k)
            let x = size.width * chance(frame, salt), y = size.height * 0.85 * chance(frame, salt + 1)
            light.fill(
                Path(ellipseIn: CGRect(x: x - radius, y: y - radius, width: radius * 2, height: radius * 2)),
                with: .color(Color(red: 1, green: 0.95, blue: 0.82).opacity(0.25 + 0.65 * k))
            )
        }
    }

    /// An even, repeatable 0...1 for a frame.
    private func chance(_ frame: Double, _ salt: Double) -> Double {
        let x = sin(frame * 12.9898 + salt * 78.233) * 43758.5453
        return x - x.rounded(.down)
    }
}
