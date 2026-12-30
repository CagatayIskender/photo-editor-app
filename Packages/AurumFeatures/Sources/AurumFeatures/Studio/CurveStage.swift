import SwiftUI
import AurumCore
import AurumDesign

/// The curve, drawn on the photo it changes. A finger near one of its five
/// points takes hold of it; anywhere else it reaches the photo below.
struct CurveStage: View {
    @ObservedObject var model: StudioViewModel

    var body: some View {
        GeometryReader { geo in
            // Room around the graph for a finger on its edge.
            let side = min(min(geo.size.width, geo.size.height) - CurveGraph.reach * 2, 296)
            if side > 120 {
                CurveGraph(model: model, side: side)
                    .frame(width: side, height: side)
                    .position(x: geo.size.width / 2, y: geo.size.height / 2)
            }
        }
    }
}

private struct CurveGraph: View {
    static let reach: CGFloat = 24

    @ObservedObject var model: StudioViewModel
    let side: CGFloat
    @GestureState private var isTouched = false
    @State private var hold: Hold?

    /// The point in hand. It keeps its place beside the finger instead of jumping under it.
    private struct Hold {
        let zone: CurveHandles.Zone
        let start: CGPoint
        var isMoving = false
    }

    var body: some View {
        let channel = model.fine.channel
        let curves = model.document.adjustments.curves
        let handles = CurveHandles(saved: curves[channel])
        let places = handles.points.map(place)
        ZStack {
            CurveDrawing(
                values: CurveValues(handles.points.flatMap { [$0.x, $0.y] }), channel: channel, chosen: model.fine.zone.rawValue,
                others: CurveChannel.allCases.filter { $0 != channel && !curves[$0].isEmpty }.map { ($0, curves[$0]) }
            )
            // Under a finger the points are where it is; a ready curve or an undo takes them there.
            .animation(model.isInteracting ? nil : Motion.respectingReduceMotion(Motion.velvet), value: handles.points)
            .padding(-Self.reach)
            .allowsHitTesting(false)
            .accessibilityHidden(true)
            // For VoiceOver: each point can be chosen here and moved up and down.
            ForEach(CurveHandles.Zone.allCases, id: \.self) { zone in
                Color.clear
                    .frame(width: Self.reach * 2, height: Self.reach * 2)
                    .accessibilityElement()
                    .accessibilityLabel(Localized.dynamic(zone.displayName))
                    .accessibilityValue(AdjustSheet.signed(handles.amount(zone)))
                    .accessibilityAddTraits(model.fine.zone == zone ? [.isButton, .isSelected] : .isButton)
                    .accessibilityAction { model.fine.zone = zone }
                    .accessibilityAdjustableAction { direction in
                        model.fine.zone = zone
                        model.setCurve(zone, to: handles.amount(zone) + (direction == .increment ? 0.05 : -0.05))
                    }
                    .position(x: places[zone.rawValue].x, y: places[zone.rawValue].y)
                    .allowsHitTesting(false)
            }
        }
        .contentShape(Grips(places: places))
        .gesture(
            DragGesture(minimumDistance: 0)
                .updating($isTouched) { _, touched, _ in touched = true }
                .onChanged(drag)
        )
        // Also when the system takes the touch away.
        .onChange(of: isTouched) { if !$0 { letGo() } }
        .onDisappear(perform: letGo)
    }

    private func place(_ point: CurvePoint) -> CGPoint {
        CGPoint(x: side * CGFloat(point.x), y: side * CGFloat(1 - point.y))
    }

    private func drag(_ value: DragGesture.Value) {
        if hold == nil {
            let places = CurveHandles(saved: model.document.adjustments.curves[model.fine.channel]).points.map(place)
            func distance(_ i: Int) -> CGFloat { hypot(places[i].x - value.startLocation.x, places[i].y - value.startLocation.y) }
            guard let nearest = places.indices.min(by: { distance($0) < distance($1) }), let zone = CurveHandles.Zone(rawValue: nearest) else { return }
            hold = Hold(zone: zone, start: places[nearest])
            if model.fine.zone != zone {
                model.fine.zone = zone
                Haptics.detent()
            }
        }
        guard var held = hold else { return }
        let moved = value.translation
        if !held.isMoving {
            guard hypot(moved.width, moved.height) > 3 else { return }
            held.isMoving = true
            hold = held
            model.curveEditing(true)
        }
        model.dragCurve(held.zone, x: Double((held.start.x + moved.width) / side), y: Double(1 - (held.start.y + moved.height) / side))
    }

    private func letGo() {
        guard let held = hold else { return }
        hold = nil
        if held.isMoving { model.curveEditing(false) }
    }
}

/// Where a finger takes hold of a point.
private struct Grips: Shape {
    let places: [CGPoint]

    func path(in rect: CGRect) -> Path {
        var path = Path()
        let r = CurveGraph.reach
        for p in places { path.addEllipse(in: CGRect(x: p.x - r, y: p.y - r, width: r * 2, height: r * 2)) }
        return path
    }
}

/// The points' coordinates one after the other, so that a curve can move into another.
private struct CurveValues: VectorArithmetic {
    var numbers: [Double]

    init(_ numbers: [Double]) { self.numbers = numbers }

    static var zero: CurveValues { CurveValues([]) }

    static func + (a: CurveValues, b: CurveValues) -> CurveValues { combine(a, b, +) }
    static func - (a: CurveValues, b: CurveValues) -> CurveValues { combine(a, b, -) }

    mutating func scale(by rhs: Double) { numbers = numbers.map { $0 * rhs } }

    var magnitudeSquared: Double { numbers.reduce(0) { $0 + $1 * $1 } }

    private static func combine(_ a: CurveValues, _ b: CurveValues, _ f: (Double, Double) -> Double) -> CurveValues {
        CurveValues((0..<max(a.numbers.count, b.numbers.count)).map { i in
            f(i < a.numbers.count ? a.numbers[i] : 0, i < b.numbers.count ? b.numbers[i] : 0)
        })
    }
}

/// The graph itself, with `CurveGraph.reach` of room on every side.
private struct CurveDrawing: View, Animatable {
    var values: CurveValues
    let channel: CurveChannel
    let chosen: Int
    let others: [(channel: CurveChannel, points: [CurvePoint])]

    var animatableData: CurveValues {
        get { values }
        set { values = newValue }
    }

    var body: some View {
        Canvas { context, size in
            let inset = CurveGraph.reach
            let length = size.width - inset * 2
            func at(_ x: Double, _ y: Double) -> CGPoint { CGPoint(x: inset + length * CGFloat(x), y: inset + length * CGFloat(1 - y)) }
            func line(_ a: CGPoint, _ b: CGPoint) -> Path {
                var path = Path()
                path.move(to: a)
                path.addLine(to: b)
                return path
            }
            func curve(_ points: [CurvePoint]) -> Path {
                let sampler = ToneCurveSampler(points)
                var path = Path()
                path.move(to: at(0, sampler.value(0)))
                for i in 1...96 { path.addLine(to: at(Double(i) / 96, sampler.value(Double(i) / 96))) }
                return path
            }
            // Every line has a dark one under it, to be seen on any photo.
            let shade = Color.black
            let grid = AurumColor.textPrimary.opacity(0.24)
            for i in 1...3 {
                let t = Double(i) / 4
                for path in [line(at(t, 0), at(t, 1)), line(at(0, t), at(1, t))] {
                    context.stroke(path, with: .color(shade.opacity(0.14)), lineWidth: 2)
                    context.stroke(path, with: .color(grid), lineWidth: 1)
                }
            }
            let frame = Path(CGRect(x: inset, y: inset, width: length, height: length))
            context.stroke(frame, with: .color(shade.opacity(0.3)), lineWidth: 2.5)
            context.stroke(frame, with: .color(AurumColor.textPrimary.opacity(0.5)), lineWidth: 1)
            context.stroke(line(at(0, 0), at(1, 1)), with: .color(grid), style: StrokeStyle(lineWidth: 1, dash: [4, 4]))
            for other in others {
                context.stroke(curve(other.points), with: .color(Self.ink(other.channel).opacity(0.55)), style: StrokeStyle(lineWidth: 1.25, lineCap: .round))
            }

            let points = stride(from: 0, to: values.numbers.count - 1, by: 2).map { CurvePoint(x: values.numbers[$0], y: values.numbers[$0 + 1]) }
            let ink = Self.ink(channel)
            let path = curve(points)
            context.stroke(path, with: .color(shade.opacity(0.6)), style: StrokeStyle(lineWidth: 5, lineCap: .round))
            context.stroke(path, with: .color(ink), style: StrokeStyle(lineWidth: 2.25, lineCap: .round))
            for (i, point) in points.enumerated() {
                let c = at(point.x, point.y)
                let r: CGFloat = i == chosen ? 8 : 5.5
                func disc(_ r: CGFloat) -> Path { Path(ellipseIn: CGRect(x: c.x - r, y: c.y - r, width: r * 2, height: r * 2)) }
                context.fill(disc(r + 2), with: .color(shade.opacity(0.55)))
                context.fill(disc(r), with: .color(i == chosen ? AurumColor.accent : ink))
            }
        }
    }

    private static func ink(_ channel: CurveChannel) -> Color {
        switch channel {
        case .all: return AurumColor.textPrimary
        case .red: return Color(hex: "#E5877C")
        case .green: return Color(hex: "#8FC59A")
        case .blue: return Color(hex: "#87AEEA")
        }
    }
}

// MARK: - Picking a colour

/// Where the photo was touched for its colour: a ring that closes on the
/// spot, in the colour that was found. A new touch is a new view.
struct PickedColour: View {
    let pick: FineColour.Pick
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var isClosed = false
    @State private var isGone = false

    var body: some View {
        ZStack {
            Circle().stroke(Color.black.opacity(0.4), lineWidth: 5)
            Circle().stroke(AurumColor.textPrimary, lineWidth: 2)
            if let band = pick.band {
                Circle().fill(Color(cube: ColorCube.sample(of: band))).frame(width: 18, height: 18).scaleEffect(isClosed ? 1 : 0.01)
            }
        }
        .frame(width: 36, height: 36)
        .scaleEffect(isClosed || reduceMotion ? 1 : 1.66)
        .opacity(isGone ? 0 : 1)
        .allowsHitTesting(false)
        .accessibilityHidden(true)
        .task {
            withAnimation(Motion.respectingReduceMotion(Motion.velvet)) { isClosed = true }
            try? await Task.sleep(nanoseconds: 920_000_000)
            withAnimation(Motion.respectingReduceMotion(Motion.velvet)) { isGone = true }
        }
    }
}

/// Says that the photo can be touched for its colour, or that there was none where it was.
struct PickHint: View {
    let pick: FineColour.Pick?
    @State private var isShown = false

    var body: some View {
        ZStack {
            if isShown {
                Group {
                    if isMissed { Text("There's hardly any colour there. Try another spot.") } else { Text("Tap the photo to pick its colour") }
                }
                .aurumText(.caption, color: AurumColor.textPrimary)
                .multilineTextAlignment(.center)
                .padding(.horizontal, Spacing.s).padding(.vertical, Spacing.xs)
                .background(Capsule().fill(AurumColor.background.opacity(0.72)))
                .padding(.horizontal, 60).padding(.vertical, Spacing.s)
                .transition(.opacity)
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottom)
        .allowsHitTesting(false)
        .animation(Motion.respectingReduceMotion(Motion.velvet), value: isShown)
        .task(id: pick?.id) {
            // Once a colour has been found this way, the hint has done its work.
            isShown = pick == nil || isMissed
            guard isShown else { return }
            try? await Task.sleep(nanoseconds: isMissed ? 2_600_000_000 : 4_200_000_000)
            guard !Task.isCancelled else { return }
            isShown = false
        }
    }

    private var isMissed: Bool { pick.map { $0.band == nil } ?? false }
}
