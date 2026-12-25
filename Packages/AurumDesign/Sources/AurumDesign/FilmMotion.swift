import SwiftUI
import UIKit

// The film vocabulary: an iris that opens the app, strips that coast to a
// stop, pictures that develop, and a sweep of light that carries one look
// into the next. Everything decelerates to rest, and everything has a still
// version for Reduce Motion.

// MARK: - Iris

/// The geometry of a camera iris with straight blades.
enum IrisGeometry {
    static let blades = 8

    /// The opening's corners. `openness` 0 is shut; at 1 the opening clears `rect`.
    static func corners(in rect: CGRect, openness: CGFloat) -> [CGPoint] {
        let step = 2 * CGFloat.pi / CGFloat(blades)
        // The flat sides sit closer to the centre than the corners do.
        let reach = hypot(rect.width, rect.height) / 2 / cos(step / 2) * 1.02
        let radius = max(0, openness) * reach
        let turn = openness * 0.9
        return (0..<blades).map { i in
            let angle = CGFloat(i) * step + turn
            return CGPoint(x: rect.midX + cos(angle) * radius, y: rect.midY + sin(angle) * radius)
        }
    }
}

/// Everything outside the iris opening. Fill with the even-odd rule.
struct IrisCover: Shape {
    var openness: CGFloat
    var animatableData: CGFloat {
        get { openness }
        set { openness = newValue }
    }

    func path(in rect: CGRect) -> Path {
        var path = Path()
        path.addRect(rect)
        path.addLines(IrisGeometry.corners(in: rect, openness: openness))
        path.closeSubpath()
        return path
    }
}

/// The leading edge of each blade, running from the opening out past the frame.
struct IrisBlades: Shape {
    var openness: CGFloat
    var animatableData: CGFloat {
        get { openness }
        set { openness = newValue }
    }

    func path(in rect: CGRect) -> Path {
        let corners = IrisGeometry.corners(in: rect, openness: max(openness, 0.0001))
        let length = hypot(rect.width, rect.height)
        var path = Path()
        for (i, corner) in corners.enumerated() {
            let next = corners[(i + 1) % corners.count]
            let dx = next.x - corner.x, dy = next.y - corner.y
            let distance = max(hypot(dx, dy), 0.000001)
            path.move(to: corner)
            path.addLine(to: CGPoint(x: corner.x + dx / distance * length, y: corner.y + dy / distance * length))
        }
        return path
    }
}

/// The opening title: the wordmark gathers, then a camera iris opens onto the
/// app and slows to a stop. It never takes touches, so the app underneath is
/// usable from the first frame.
public struct OpeningTitle: View {
    let title: String
    let onFinished: () -> Void
    @State private var gathered = false
    @State private var openness: CGFloat = 0
    @State private var isTitleGone = false

    /// False with Reduce Motion and under UI tests, where the app simply appears.
    @MainActor public static var isWanted: Bool { Motion.loopsEnabled && !UIAccessibility.isReduceMotionEnabled }

    public init(title: String, onFinished: @escaping () -> Void) {
        self.title = title
        self.onFinished = onFinished
    }

    public var body: some View {
        ZStack {
            IrisCover(openness: openness)
                .fill(AurumColor.background, style: FillStyle(eoFill: true))
            IrisBlades(openness: openness)
                .stroke(AurumColor.accent.opacity(isTitleGone ? 0.55 : 0.12), lineWidth: 0.75)
            HStack(spacing: gathered ? 9 : 30) {
                ForEach(Array(title.enumerated()), id: \.offset) { _, letter in
                    Text(String(letter)).font(AurumTextStyle.display.font)
                }
            }
            .foregroundColor(AurumColor.textPrimary)
            .opacity(isTitleGone ? 0 : (gathered ? 1 : 0))
            .scaleEffect(isTitleGone ? 1.12 : 1)
        }
        .ignoresSafeArea()
        .allowsHitTesting(false)
        .accessibilityHidden(true)
        .task {
            withAnimation(Motion.settle) { gathered = true }
            try? await Task.sleep(nanoseconds: 700_000_000)
            withAnimation(.easeOut(duration: 0.35)) { isTitleGone = true }
            withAnimation(Motion.coast) { openness = 1 }
            try? await Task.sleep(nanoseconds: 1_550_000_000)
            onFinished()
        }
    }
}

// MARK: - Rising text

/// Moves a view down by a share of its own height.
private struct RiseEffect: GeometryEffect {
    var progress: CGFloat
    var animatableData: CGFloat {
        get { progress }
        set { progress = newValue }
    }

    func effectValue(size: CGSize) -> ProjectionTransform {
        ProjectionTransform(CGAffineTransform(translationX: 0, y: size.height * 1.05 * (1 - progress)))
    }
}

/// A line of type that rises from behind its own baseline and settles.
public struct AurumRisingText: ViewModifier {
    let index: Int
    let delay: Double
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var shown = false

    public func body(content: Content) -> some View {
        content
            .modifier(RiseEffect(progress: shown || reduceMotion ? 1 : 0))
            .clipped()
            .opacity(shown || !reduceMotion ? 1 : 0)
            .onAppear {
                guard !shown else { return }
                guard Motion.loopsEnabled else { shown = true; return }
                withAnimation(reduceMotion ? .easeOut(duration: 0.2) : Motion.settle.delay(delay + Double(index) * 0.09)) {
                    shown = true
                }
            }
    }
}

extension View {
    /// Raises the view from behind its lower edge on first appearance. Change
    /// the view's `id` to play it again.
    public func aurumRisingText(_ index: Int = 0, delay: Double = 0) -> some View {
        modifier(AurumRisingText(index: index, delay: delay))
    }
}

// MARK: - Scroll

/// Calls `action` once, when the view first scrolls into the window.
private struct OnScrollIntoView: ViewModifier {
    let action: () -> Void
    @State private var done = false

    func body(content: Content) -> some View {
        content.background {
            if !done {
                GeometryReader { geo in
                    let top = geo.frame(in: .global).minY
                    Color.clear
                        .onAppear { check(top) }
                        .onChange(of: top) { check($0) }
                }
            }
        }
    }

    private func check(_ top: CGFloat) {
        guard !done, top < UIScreen.main.bounds.height * 0.92 else { return }
        done = true
        action()
    }
}

/// Fades and lifts a section as it scrolls into view.
private struct ScrollReveal: ViewModifier {
    let distance: CGFloat
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    // VoiceOver skips invisible views, so nothing waits off screen for it.
    @State private var shown = !Motion.loopsEnabled || UIAccessibility.isVoiceOverRunning

    func body(content: Content) -> some View {
        content
            .opacity(shown ? 1 : 0)
            .offset(y: shown || reduceMotion ? 0 : distance)
            .aurumOnScrollIntoView {
                withAnimation(reduceMotion ? .easeOut(duration: 0.2) : Motion.settle) { shown = true }
            }
    }
}

extension View {
    /// Runs `action` once, when the view first enters the visible screen.
    public func aurumOnScrollIntoView(perform action: @escaping () -> Void) -> some View {
        modifier(OnScrollIntoView(action: action))
    }

    /// Fades and lifts the view the first time it scrolls into view.
    public func aurumScrollReveal(distance: CGFloat = 36) -> some View {
        modifier(ScrollReveal(distance: distance))
    }
}

// MARK: - Developing pictures

private struct Developing: ViewModifier {
    /// 0 is an unexposed print, 1 the finished picture.
    let amount: Double
    func body(content: Content) -> some View {
        content
            .saturation(amount)
            .brightness(-0.35 * (1 - amount))
            .blur(radius: 10 * (1 - amount))
            .opacity(min(1, 0.2 + amount))
    }
}

extension View {
    /// Shows the view part-way through developing: dark, grey and soft at 0, finished at 1.
    public func aurumDeveloping(_ amount: Double) -> some View {
        modifier(Developing(amount: amount))
    }
}

extension AnyTransition {
    /// A picture coming up in the developer. A plain fade with Reduce Motion.
    @MainActor public static var aurumDevelop: AnyTransition {
        UIAccessibility.isReduceMotionEnabled
            ? .opacity
            : .asymmetric(
                insertion: .modifier(active: Developing(amount: 0), identity: Developing(amount: 1)),
                removal: .opacity
            )
    }
}

// MARK: - Light sweep

/// A mask that uncovers a view with one soft moving edge. At `progress` 0 the
/// masked view is whole; at 1 it is gone.
public struct SweepMask: View, Animatable {
    private var progress: CGFloat
    /// True when the edge travels right to left.
    let towardsLeading: Bool
    private static let softness: CGFloat = 0.16

    public init(progress: CGFloat, towardsLeading: Bool) {
        self.progress = progress
        self.towardsLeading = towardsLeading
    }

    public var animatableData: CGFloat {
        get { progress }
        set { progress = newValue }
    }

    public var body: some View {
        let edges = Self.edges(progress: progress, softness: Self.softness)
        LinearGradient(
            stops: [
                .init(color: .black, location: 0),
                .init(color: .black, location: edges.solid),
                .init(color: .clear, location: edges.clear),
                .init(color: .clear, location: 1)
            ],
            startPoint: towardsLeading ? .leading : .trailing,
            endPoint: towardsLeading ? .trailing : .leading
        )
    }

    /// Where the solid part ends and the clear part begins, both in 0...1.
    nonisolated static func edges(progress: CGFloat, softness: CGFloat) -> (solid: CGFloat, clear: CGFloat) {
        let front = (1 - progress) * (1 + softness)
        return (min(max(front - softness, 0), 1), min(max(front, 0), 1))
    }
}

// MARK: - Film strip

/// The colours of the strip itself.
public enum FilmStock {
    /// The dark amber of processed film base.
    public static let base = Color(hex: "#21180F")
    /// Edge markings, exposed into the stock.
    public static let edgePrint = Color(hex: "#D8A24A")
}

/// One row of sprocket holes across the full width.
public struct SprocketHoles: Shape {
    let pitch: CGFloat
    public init(pitch: CGFloat = 15) { self.pitch = pitch }

    public func path(in rect: CGRect) -> Path {
        var path = Path()
        let hole = CGSize(width: pitch * 0.52, height: min(rect.height, pitch * 0.4))
        var x = rect.minX + (pitch - hole.width) / 2
        while x + hole.width <= rect.maxX + 0.5 {
            path.addRoundedRect(
                in: CGRect(x: x, y: rect.midY - hole.height / 2, width: hole.width, height: hole.height),
                cornerSize: CGSize(width: 1.6, height: 1.6)
            )
            x += pitch
        }
        return path
    }
}

/// Film base with a row of sprocket holes along the top and bottom edges.
public struct FilmBase: View {
    let margin: CGFloat
    public init(margin: CGFloat = 16) { self.margin = margin }

    public var body: some View {
        FilmStock.base
            .overlay(alignment: .top) { holes }
            .overlay(alignment: .bottom) { holes }
            .accessibilityHidden(true)
    }

    private var holes: some View {
        SprocketHoles().fill(AurumColor.background).frame(height: margin)
    }
}

// MARK: - The create button

/// The round "+": a quarter turn under the finger, like a lens ring, that
/// eases back when released.
public struct LensRingButtonStyle: ButtonStyle {
    public init() {}
    public func makeBody(configuration: Configuration) -> some View {
        RingBody(configuration: configuration)
    }

    private struct RingBody: View {
        let configuration: Configuration
        @Environment(\.accessibilityReduceMotion) private var reduceMotion

        var body: some View {
            configuration.label
                .rotationEffect(.degrees(configuration.isPressed && !reduceMotion ? 90 : 0))
                .scaleEffect(configuration.isPressed && !reduceMotion ? 0.92 : 1)
                .brightness(configuration.isPressed ? -0.05 : 0)
                .animation(Motion.atelier, value: configuration.isPressed)
        }
    }
}
