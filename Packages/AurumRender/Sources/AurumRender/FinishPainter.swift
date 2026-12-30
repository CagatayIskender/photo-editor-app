import CoreImage
import UIKit
import AurumCore

/// How a print is finished: what it is on, and the photo's own date when it is to carry it.
public struct Finishing: Equatable, Sendable {
    public var finish: PrintFinish
    public var stamp: DateStamp?
    public var frame: FilmFrame

    public init(finish: PrintFinish = .plain, stamp: DateStamp? = nil, frame: FilmFrame = FilmFrame()) {
        self.finish = finish
        self.stamp = stamp
        self.frame = frame
    }

    public var isPlain: Bool { finish == .plain && stamp == nil }
}

/// Draws a `FinishLayout`. The preview and the saved file both come from here, so they agree.
public enum FinishPainter {
    /// Paper and film are smooth, so past this size they are drawn smaller and
    /// enlarged. The photo and the date always keep every pixel.
    private static let largestMat: CGFloat = 4096

    /// A small picture in its finish, for the screen.
    public static func picture(_ photo: CGImage, finishing: Finishing, isMarked: Bool) -> (image: CGImage, window: NormalizedRect)? {
        let layout = FinishLayout(finishing.finish, width: photo.width, height: photo.height, stamp: finishing.stamp, frame: finishing.frame, isCornerTaken: isMarked)
        let image = draw(CGSize(width: layout.width, height: layout.height)) { cg in
            for mark in layout.under { paint(mark, in: cg, scale: 1) }
            UIImage(cgImage: photo).draw(in: layout.picture.rect)
            for mark in layout.over { paint(mark, in: cg, scale: 1) }
        }
        return image.map { ($0, layout.window) }
    }

    /// The photo itself, no larger than `longest`, for a row of small prints.
    public static func small(_ photo: CGImage, longest: CGFloat) -> CGImage? {
        let scale = longest / CGFloat(max(photo.width, photo.height))
        guard scale < 1 else { return photo }
        let size = CGSize(width: max(1, (CGFloat(photo.width) * scale).rounded()), height: max(1, (CGFloat(photo.height) * scale).rounded()))
        return draw(size) { cg in
            cg.interpolationQuality = .high
            UIImage(cgImage: photo).draw(in: CGRect(origin: .zero, size: size))
        }
    }

    /// A full-size photo, its extent at the origin and on whole pixels, in its finish.
    static func compose(_ photo: CIImage, layout: FinishLayout) -> CIImage {
        let whole = CGSize(width: layout.width, height: layout.height)
        var out = photo.transformed(by: CGAffineTransform(translationX: layout.picture.x, y: whole.height - layout.picture.y - layout.picture.height))
        if !layout.under.isEmpty {
            let scale = min(1, largestMat / max(whole.width, whole.height))
            let size = CGSize(width: (whole.width * scale).rounded(.up), height: (whole.height * scale).rounded(.up))
            let mat = draw(size) { cg in
                cg.scaleBy(x: size.width / whole.width, y: size.height / whole.height)
                for mark in layout.under { paint(mark, in: cg, scale: scale) }
            }
            if let mat {
                let full = CIImage(cgImage: mat).clampedToExtent()
                    .transformed(by: CGAffineTransform(scaleX: whole.width / size.width, y: whole.height / size.height))
                    .cropped(to: CGRect(origin: .zero, size: whole))
                out = out.composited(over: full)
            }
        }
        for mark in layout.over {
            guard case .burn(let shapes, _, _, let radius) = mark else { continue }
            let points = shapes.joined()
            guard let left = points.map(\.x).min(), let right = points.map(\.x).max(), let top = points.map(\.y).min(), let bottom = points.map(\.y).max() else { continue }
            // Only the corner the date is in, with room for its glow.
            let box = CGRect(x: left, y: top, width: right - left, height: bottom - top)
                .insetBy(dx: -radius * 3, dy: -radius * 3).integral
                .intersection(CGRect(origin: .zero, size: whole))
            let date = draw(box.size) { cg in
                cg.translateBy(x: -box.minX, y: -box.minY)
                paint(mark, in: cg, scale: 1)
            }
            if let date {
                out = CIImage(cgImage: date)
                    .transformed(by: CGAffineTransform(translationX: box.minX, y: whole.height - box.maxY))
                    .composited(over: out)
            }
        }
        return out
    }

    /// A bitmap drawn from the upper left corner, one point to a pixel.
    private static func draw(_ size: CGSize, _ body: (CGContext) -> Void) -> CGImage? {
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        format.opaque = false
        format.preferredRange = .standard
        return UIGraphicsImageRenderer(size: size, format: format).image { body($0.cgContext) }.cgImage
    }

    /// `scale` is the drawing's own scale: Core Graphics leaves shadows out of it.
    private static func paint(_ mark: FinishLayout.Mark, in cg: CGContext, scale: CGFloat) {
        switch mark {
        case .fill(let box, let color, let radius):
            cg.setFillColor(UIColor(argb: color).cgColor)
            if radius > 0 {
                cg.addPath(UIBezierPath(roundedRect: box.rect, cornerRadius: radius).cgPath)
                cg.fillPath()
            } else {
                cg.fill(box.rect)
            }
        case .shade(let box, let from, let to, let isVertical):
            let colors = [UIColor(argb: from).cgColor, UIColor(argb: to).cgColor] as CFArray
            guard let gradient = CGGradient(colorsSpace: CGColorSpace(name: CGColorSpace.sRGB), colors: colors, locations: [0, 1]) else { return }
            let rect = box.rect
            cg.saveGState()
            cg.clip(to: rect)
            cg.drawLinearGradient(gradient, start: rect.origin, end: CGPoint(x: isVertical ? rect.minX : rect.maxX, y: isVertical ? rect.maxY : rect.minY), options: [])
            cg.restoreGState()
        case .grain(let box, let size):
            guard let grain else { return }
            let side = CGFloat(PaperGrain.side) * size
            cg.saveGState()
            cg.clip(to: box.rect)
            cg.interpolationQuality = .medium
            cg.draw(grain, in: CGRect(x: box.x, y: box.y, width: side, height: side), byTiling: true)
            cg.restoreGState()
        case .shape(let points, let color):
            cg.setFillColor(UIColor(argb: color).cgColor)
            add(points, to: cg)
            cg.fillPath()
        case .burn(let shapes, let color, let glow, let radius):
            cg.saveGState()
            cg.setShadow(offset: .zero, blur: radius * 2 * scale, color: UIColor(argb: glow).cgColor)
            cg.setFillColor(UIColor(argb: color).cgColor)
            for shape in shapes { add(shape, to: cg) }
            cg.fillPath()
            cg.restoreGState()
        case .words(let words):
            let font = OverlayRasterizer.uiFont(for: words.fontID, size: words.size)
            var attributes: [NSAttributedString.Key: Any] = [.font: font, .foregroundColor: UIColor(argb: words.color)]
            if words.tracking > 0 { attributes[.kern] = words.size * words.tracking }
            let string = NSAttributedString(string: words.text, attributes: attributes)
            let width = string.size().width
            let x: CGFloat
            switch words.align {
            case .start: x = 0
            case .center: x = -width / 2
            case .end: x = -width
            }
            cg.saveGState()
            cg.translateBy(x: words.at.x, y: words.at.y)
            if words.isTurned { cg.rotate(by: .pi / 2) }
            string.draw(at: CGPoint(x: x, y: -font.ascender))
            cg.restoreGState()
        }
    }

    private static func add(_ points: [FinishLayout.Point], to cg: CGContext) {
        cg.addLines(between: points.map { CGPoint(x: $0.x, y: $0.y) })
        cg.closePath()
    }

    /// Black, as strong as the grain is dark.
    private static let grain: CGImage? = {
        var pixels = [UInt8](repeating: 0, count: PaperGrain.tile.count * 4)
        for (i, dark) in PaperGrain.tile.enumerated() { pixels[i * 4 + 3] = dark }
        guard let provider = CGDataProvider(data: Data(pixels) as CFData) else { return nil }
        return CGImage(
            width: PaperGrain.side, height: PaperGrain.side, bitsPerComponent: 8, bitsPerPixel: 32, bytesPerRow: PaperGrain.side * 4,
            space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGBitmapInfo(rawValue: CGImageAlphaInfo.premultipliedLast.rawValue),
            provider: provider, decode: nil, shouldInterpolate: true, intent: .defaultIntent
        )
    }()
}

private extension FinishLayout.Box {
    var rect: CGRect { CGRect(x: x, y: y, width: width, height: height) }
}

private extension UIColor {
    convenience init(argb: UInt32) {
        self.init(red: CGFloat((argb >> 16) & 0xFF) / 255, green: CGFloat((argb >> 8) & 0xFF) / 255, blue: CGFloat(argb & 0xFF) / 255, alpha: CGFloat(argb >> 24) / 255)
    }
}
