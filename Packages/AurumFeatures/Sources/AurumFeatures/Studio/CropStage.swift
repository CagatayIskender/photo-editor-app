import SwiftUI
import AurumCore
import AurumDesign

/// The whole graded photo with the crop frame over it. Corners resize the
/// frame, and its sides too when the shape is free; a finger inside moves it
/// and two fingers grow or shrink it. Nothing is re-rendered while a finger
/// is down: SwiftUI turns, tilts and dims the picture it already has.
struct CropStage: View {
    @ObservedObject var model: StudioViewModel
    /// The photo with its looks and adjustments, before the crop.
    let image: CGImage

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var hold: Hold?
    @State private var pinchBase: NormalizedRect?
    /// Where the finger left over from a pinch went down: it no longer moves the frame.
    @State private var spent: CGPoint?
    @State private var swing: Double = 0
    @State private var turns: Int?

    /// What a finger is doing: resizing by `handle`, or moving the whole frame when nil.
    private struct Hold {
        let handle: CropHandle?
        let origin: CGPoint
        let start: NormalizedRect
        var edges: Int
    }

    private var crop: CropSpec { model.document.crop }
    private var source: PixelSize { model.document.source.pixelSize }

    var body: some View {
        GeometryReader { geo in
            let area = Self.fitted(ratio: CropFrame.shownRatio(crop, source: source), in: geo.size)
            let aside = Self.fitted(ratio: 1 / CropFrame.shownRatio(crop, source: source), in: geo.size)
            let frame = CropFrame.shown(crop)
            let isHeld = hold != nil || pinchBase != nil
            ZStack {
                photo(in: area.size)
                    .position(x: area.midX, y: area.midY)
                CropFrameLayer(
                    frame: CGRect(x: frame.x, y: frame.y, width: frame.width, height: frame.height), area: area,
                    hasSides: crop.aspect == .free, held: hold?.handle, gridOpacity: isHeld || model.isStraightening ? 1 : 0,
                    gridParts: model.isStraightening ? 6 : 3
                )
                // Under a finger the frame is where the finger is; choosing a shape lets it glide there.
                .animation(isHeld || swing != 0 || reduceMotion ? nil : Motion.settle, value: frame)
                .animation(reduceMotion ? nil : .easeOut(duration: 0.3), value: isHeld || model.isStraightening)
            }
            // A quarter turn swings the photo round instead of swapping it. Upright and on its
            // side it fits at different sizes, so the size passes smoothly between them.
            .modifier(Swing(degrees: swing, sideways: area.height > 0 ? aside.width / area.height : 1))
            .contentShape(Rectangle())
            .gesture(drag(in: area).simultaneously(with: pinch))
        }
        .clipped()
        .onAppear { turns = crop.quarterTurns }
        .onChange(of: crop.quarterTurns) { now in
            let by = (now - (turns ?? now) + 4) % 4
            turns = now
            guard by != 0, !reduceMotion else { return }
            swing = by == 3 ? 90 : -90 * Double(by)
            DispatchQueue.main.async { withAnimation(Motion.settle) { swing = 0 } }
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("Crop frame")
        .accessibilityAddTraits(.isImage)
        .accessibilityAdjustableAction { direction in
            let factor = direction == .increment ? 1.1 : 1 / 1.1
            model.setCropFrame(CropFrame.scaled(CropFrame.shown(crop), by: factor))
        }
        .accessibilityAction(named: "Move the frame left") { nudge(-0.05, 0) }
        .accessibilityAction(named: "Move the frame right") { nudge(0.05, 0) }
        .accessibilityAction(named: "Move the frame up") { nudge(0, -0.05) }
        .accessibilityAction(named: "Move the frame down") { nudge(0, 0.05) }
    }

    private func nudge(_ dx: Double, _ dy: Double) {
        model.setCropFrame(CropFrame.moved(CropFrame.shown(crop), dx: dx, dy: dy))
    }

    /// The uncropped photo as the crop leaves it: straightened, flipped, then turned (see `FilterGraph.applyCrop`).
    private func photo(in size: CGSize) -> some View {
        let upright = crop.quarterTurns % 2 == 0
        let w = upright ? size.width : size.height
        let h = upright ? size.height : size.width
        let radians = abs(crop.straightenDegrees) * .pi / 180
        let fill = w > 0 && h > 0 ? max(cos(radians) + h / w * sin(radians), w / h * sin(radians) + cos(radians)) : 1
        return Image(decorative: image, scale: 1)
            .resizable()
            .frame(width: w, height: h)
            .scaleEffect(fill)
            // Core Image counts degrees anticlockwise, SwiftUI clockwise.
            .rotationEffect(.degrees(-crop.straightenDegrees))
            .frame(width: w, height: h)
            .clipped()
            .scaleEffect(x: crop.flipHorizontal ? -1 : 1, y: crop.flipVertical ? -1 : 1)
            .rotationEffect(.degrees(90 * Double(crop.quarterTurns)))
            .frame(width: size.width, height: size.height)
    }

    // MARK: Touch

    private func drag(in area: CGRect) -> some Gesture {
        DragGesture(minimumDistance: 0)
            .onChanged { value in
                guard pinchBase == nil, value.startLocation != spent, area.width > 0, area.height > 0 else { return }
                if hold?.origin != value.startLocation {
                    let start = CropFrame.shown(crop)
                    let onScreen = Self.onScreen(start, area)
                    let handle = Self.handle(at: value.startLocation, frame: onScreen, sides: crop.aspect == .free)
                    guard handle != nil || onScreen.contains(value.startLocation) else { return }
                    hold = Hold(handle: handle, origin: value.startLocation, start: start, edges: CropFrame.sidesAtEdge(start))
                    if handle != nil { Haptics.detent() }
                }
                guard let held = hold, value.translation != .zero else { return }
                model.beginInteraction()
                // Measured from where the finger went down, so the frame meets the finger again after an edge.
                let dx = Double(value.translation.width / area.width)
                let dy = Double(value.translation.height / area.height)
                let next: NormalizedRect
                if let handle = held.handle {
                    next = CropFrame.resized(held.start, handle: handle, dx: dx, dy: dy, lock: CropFrame.lock(crop, source: source), shownRatio: CropFrame.shownRatio(crop, source: source))
                } else {
                    next = CropFrame.moved(held.start, dx: dx, dy: dy)
                }
                model.setCropFrame(next)
                let edges = CropFrame.sidesAtEdge(next)
                if edges > held.edges { Haptics.detent() }
                hold?.edges = edges
            }
            .onEnded { _ in
                hold = nil
                spent = nil
                if pinchBase == nil { model.endInteraction() }
            }
    }

    private var pinch: some Gesture {
        MagnificationGesture()
            .onChanged { value in
                let base = pinchBase ?? CropFrame.shown(crop)
                pinchBase = base
                model.beginInteraction()
                model.setCropFrame(CropFrame.scaled(base, by: Double(value)))
            }
            .onEnded { _ in
                pinchBase = nil
                spent = hold?.origin
                hold = nil
                model.endInteraction()
            }
    }

    // MARK: Geometry

    static func fitted(ratio: Double, in size: CGSize) -> CGRect {
        let margin: CGFloat = 22
        let w = max(0, min(size.width - margin * 2, (size.height - margin * 2) * CGFloat(ratio)))
        let h = w / CGFloat(ratio)
        return CGRect(x: (size.width - w) / 2, y: (size.height - h) / 2, width: w, height: h)
    }

    static func onScreen(_ f: NormalizedRect, _ area: CGRect) -> CGRect {
        CGRect(x: area.minX + CGFloat(f.x) * area.width, y: area.minY + CGFloat(f.y) * area.height, width: CGFloat(f.width) * area.width, height: CGFloat(f.height) * area.height)
    }

    /// The handle under `point`, or nil when the finger is not on one. Corners win over sides.
    static func handle(at point: CGPoint, frame r: CGRect, sides: Bool) -> CropHandle? {
        func distance(_ h: CropHandle) -> CGFloat {
            let x = h.horizontal < 0 ? r.minX : h.horizontal > 0 ? r.maxX : min(max(point.x, r.minX), r.maxX)
            let y = h.vertical < 0 ? r.minY : h.vertical > 0 ? r.maxY : min(max(point.y, r.minY), r.maxY)
            return hypot(point.x - x, point.y - y)
        }
        let reach: CGFloat = 34
        // On a small frame the handles must leave room in the middle to move it.
        let limit = r.contains(point) ? min(reach, min(r.width, r.height) * 0.4) : reach
        func nearest(_ handles: [CropHandle], within: CGFloat) -> CropHandle? {
            handles.min { distance($0) < distance($1) }.flatMap { distance($0) <= within ? $0 : nil }
        }
        return nearest(CropHandle.allCases.filter(\.isCorner), within: limit)
            ?? (sides ? nearest(CropHandle.allCases.filter { !$0.isCorner }, within: limit * 0.75) : nil)
    }
}

/// Turns the stage by `degrees`, easing its size towards how large it was on its side.
private struct Swing: ViewModifier, Animatable {
    var degrees: Double
    let sideways: CGFloat

    var animatableData: Double {
        get { degrees }
        set { degrees = newValue }
    }

    func body(content: Content) -> some View {
        let quarter = abs(degrees) / 90
        let lying = CGFloat(quarter > 1 ? 2 - quarter : quarter)
        content
            .scaleEffect(1 + (sideways - 1) * lying)
            .rotationEffect(.degrees(degrees))
    }
}

/// The dimmed surroundings, the frame, its thirds and its gold handles.
/// Animatable, so choosing a shape moves the real frame.
private struct CropFrameLayer: View, Animatable {
    /// Normalised to `area`.
    var frame: CGRect
    let area: CGRect
    let hasSides: Bool
    let held: CropHandle?
    var gridOpacity: Double
    let gridParts: Int

    var animatableData: AnimatablePair<CGRect.AnimatableData, Double> {
        get { AnimatablePair(frame.animatableData, gridOpacity) }
        set {
            frame.animatableData = newValue.first
            gridOpacity = newValue.second
        }
    }

    var body: some View {
        Canvas { context, _ in
            let r = CGRect(x: area.minX + frame.minX * area.width, y: area.minY + frame.minY * area.height, width: frame.width * area.width, height: frame.height * area.height)
            var shade = Path(area.insetBy(dx: -1, dy: -1))
            shade.addRect(r)
            context.fill(shade, with: .color(AurumColor.background.opacity(0.68 - 0.18 * gridOpacity)), style: FillStyle(eoFill: true))

            if gridOpacity > 0.01 {
                var grid = Path()
                for i in 1..<gridParts {
                    let x = r.minX + r.width * CGFloat(i) / CGFloat(gridParts)
                    let y = r.minY + r.height * CGFloat(i) / CGFloat(gridParts)
                    grid.move(to: CGPoint(x: x, y: r.minY))
                    grid.addLine(to: CGPoint(x: x, y: r.maxY))
                    grid.move(to: CGPoint(x: r.minX, y: y))
                    grid.addLine(to: CGPoint(x: r.maxX, y: y))
                }
                context.stroke(grid, with: .color(AurumColor.textPrimary.opacity(0.5 * gridOpacity)), lineWidth: 0.75)
            }
            context.stroke(Path(r), with: .color(AurumColor.textPrimary.opacity(0.85)), lineWidth: 1)

            let out: CGFloat = 1.5
            let arm = min(22, min(r.width, r.height) / 3)
            for handle in CropHandle.allCases where handle.isCorner || hasSides {
                let h = CGFloat(handle.horizontal), v = CGFloat(handle.vertical)
                let x = h < 0 ? r.minX - out : h > 0 ? r.maxX + out : r.midX
                let y = v < 0 ? r.minY - out : v > 0 ? r.maxY + out : r.midY
                var path = Path()
                if handle.isCorner {
                    path.move(to: CGPoint(x: x - h * arm, y: y))
                    path.addLine(to: CGPoint(x: x, y: y))
                    path.addLine(to: CGPoint(x: x, y: y - v * arm))
                } else {
                    let dx = h == 0 ? arm / 2 : 0, dy = v == 0 ? arm / 2 : 0
                    path.move(to: CGPoint(x: x - dx, y: y - dy))
                    path.addLine(to: CGPoint(x: x + dx, y: y + dy))
                }
                context.stroke(path, with: .color(AurumColor.accent), style: StrokeStyle(lineWidth: handle == held ? 4.5 : 3, lineCap: .round, lineJoin: .round))
            }
        }
        .allowsHitTesting(false)
    }
}
