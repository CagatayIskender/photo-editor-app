import AVFoundation
import AurumCore
import QuartzCore
import SwiftUI

/// One value on a weighted, notched wheel. The wheel follows the finger,
/// coasts when let go, slows to a stop and always rests on a notch. The
/// neutral point holds the wheel for a moment, so it can be found without
/// looking. The minus and plus buttons move by `fineStep` and repeat while held.
///
/// `onEditingChanged(true)` comes before the first new value of a turn and
/// `onEditingChanged(false)` once the wheel has stopped, so a turn with its
/// coasting is one undo step.
public struct FilmDial<Trailing: View>: View {
    let label: String
    @Binding var value: Double
    let range: ClosedRange<Double>
    let step: Double
    let fineStep: Double
    let format: (Double) -> String
    /// Written over the wheel in place of `label`. It keeps to one line, and is left out where there is no room for it.
    let title: String?
    /// Takes the place of the sound button.
    let leading: AnyView?
    let onEditingChanged: (Bool) -> Void
    let trailing: Trailing

    @StateObject private var wheel = DialWheel()
    @AppStorage("aurum.dialSound") private var hasSound = false
    @State private var samples: [(time: Date, x: CGFloat)] = []

    private static var notch: CGFloat { 10 }

    public init(
        _ label: String, value: Binding<Double>, in range: ClosedRange<Double>, step: Double = 0.01, fineStep: Double? = nil,
        format: @escaping (Double) -> String = { "\(Int(($0 * 100).rounded()))" },
        title: String? = nil, leading: AnyView? = nil,
        onEditingChanged: @escaping (Bool) -> Void, @ViewBuilder trailing: () -> Trailing
    ) {
        self.label = label
        self._value = value
        self.range = range
        self.step = step
        self.fineStep = fineStep ?? step
        self.format = format
        self.title = title
        self.leading = leading
        self.onEditingChanged = onEditingChanged
        self.trailing = trailing()
    }

    private var neutral: Double { range.lowerBound < 0 ? 0 : range.lowerBound }

    public var body: some View {
        configureWheel()
        return VStack(spacing: 0) {
            header
            drum
        }
        .onAppear { wheel.follow(value / step, isNewControl: true) }
        .onChange(of: value) { wheel.follow($0 / step, isNewControl: false) }
        .onDisappear { wheel.letGo() }
    }

    /// The callbacks carry the current label's binding, so they are renewed with every body.
    private func configureWheel() {
        wheel.first = range.lowerBound / step
        wheel.last = range.upperBound / step
        wheel.neutral = neutral / step
        wheel.onStart = { onEditingChanged(true) }
        wheel.onNotch = { notch, isFirm, isFelt in
            if isFirm { Haptics.stop() } else if isFelt { Haptics.roll() }
            if hasSound { DialSound.shared.tick(isFirm: isFirm) }
            value = min(max(Double(notch) * step, range.lowerBound), range.upperBound)
        }
        wheel.onRest = { onEditingChanged(false) }
    }

    /// The name and number between the buttons. Where they don't fit side by
    /// side, as with large text, the name moves to a line of its own.
    private var header: some View {
        ViewThatFits(in: .horizontal) {
            ZStack {
                buttons { inline(format(value)) }
                // Room for the longest number, so the layout holds still while the wheel turns.
                ForEach([range.lowerBound, range.upperBound], id: \.self) { end in
                    inline(format(end)).padding(.horizontal, Size.touch * 2).frame(height: 0).hidden()
                }
            }
            // A piece of a long name says less than the number alone.
            if title != nil { buttons { number(format(value)).frame(minWidth: 48) } }
            VStack(spacing: 0) {
                Text(label).aurumText(.headline, color: AurumColor.textSecondary)
                    .multilineTextAlignment(.center)
                    .accessibilityHidden(true)
                buttons { number(format(value)).frame(minWidth: 56) }
            }
        }
        .padding(.horizontal, Spacing.xs)
    }

    private func inline(_ spoken: String) -> some View {
        HStack(spacing: 6) {
            Text(title ?? label).aurumText(.headline, color: AurumColor.textSecondary)
            number(spoken)
        }
        .lineLimit(1)
        .fixedSize()
    }

    private func number(_ spoken: String) -> some View {
        Text(spoken).aurumText(.headline, color: AurumColor.accent).monospacedDigit().lineLimit(1).fixedSize()
    }

    private func buttons<Middle: View>(@ViewBuilder middle: () -> Middle) -> some View {
        HStack(spacing: 0) {
            Group {
                if let leading { leading } else { soundButton }
            }
            .frame(maxWidth: .infinity, alignment: .leading)

            StepButton(icon: .minus, label: String(localized: "Decrease \(label)"), isEnabled: value > range.lowerBound, onEnd: { onEditingChanged(false) }) { nudge(-fineStep) }
            middle().accessibilityHidden(true)
            StepButton(icon: .plus, label: String(localized: "Increase \(label)"), isEnabled: value < range.upperBound, onEnd: { onEditingChanged(false) }) { nudge(fineStep) }

            trailing.frame(maxWidth: .infinity, alignment: .trailing)
        }
    }

    private var soundButton: some View {
        Button {
            hasSound.toggle()
            if hasSound { DialSound.shared.tick(isFirm: true) }
        } label: {
            IconView(hasSound ? .sound : .soundOff, size: 18)
                .foregroundColor(hasSound ? AurumColor.accent : AurumColor.textTertiary)
                .frame(width: Size.touch, height: Size.touch)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(hasSound ? String(localized: "Turn dial sound off") : String(localized: "Turn dial sound on"))
    }

    private func nudge(_ by: Double) {
        wheel.letGo()
        let next = min(max(value + by, range.lowerBound), range.upperBound)
        guard next != value else { return Haptics.stop() }
        onEditingChanged(true)
        // Lands on the grid the numbers show, also from a value set by a suggestion.
        value = min(max((next / fineStep).rounded() * fineStep, range.lowerBound), range.upperBound)
        Haptics.detent()
        if hasSound { DialSound.shared.tick(isFirm: false) }
    }

    private var drum: some View {
        Canvas { context, size in draw(in: &context, size: size) }
            .frame(height: DialMetrics.ring)
            .contentShape(Rectangle())
            .gesture(
                DragGesture(minimumDistance: 0)
                    .onChanged { g in
                        if let last = samples.last {
                            wheel.turn(by: Double(-(g.location.x - last.x) / Self.notch))
                        } else {
                            // A finger on a coasting wheel stops it.
                            wheel.grab()
                        }
                        samples.append((g.time, g.location.x))
                        samples.removeAll { g.time.timeIntervalSince($0.time) > 0.09 && $0.time != samples.last?.time }
                    }
                    .onEnded { g in
                        var velocity: CGFloat = 0
                        // A finger that rested before lifting leaves the wheel where it is.
                        if let from = samples.first, let to = samples.last, g.time.timeIntervalSince(to.time) < 0.05 {
                            let dt = to.time.timeIntervalSince(from.time)
                            if dt > 0.004 { velocity = (to.x - from.x) / dt }
                        }
                        samples = []
                        wheel.release(velocity: Double(-velocity / Self.notch))
                    }
            )
            .accessibilityElement()
            .accessibilityLabel(label)
            .accessibilityValue(format(value))
            .accessibilityAdjustableAction { direction in
                // Ten turns of the wheel's notches would be a long way by swipe.
                let by = max(step * 5, fineStep)
                switch direction {
                case .increment: nudge(by)
                case .decrement: nudge(-by)
                @unknown default: return
                }
                onEditingChanged(false)
            }
    }

    /// The ring of a lens: dark metal lit from the front, with a fine line
    /// engraved for every step and a number at the tens. The same drawing as on Android.
    private func draw(in context: inout GraphicsContext, size: CGSize) {
        let middle = size.width / 2
        let perNotch = Double(Self.notch / max(middle, 1))
        let at = wheel.position
        let half = Double.pi / 2
        let top: CGFloat = 2
        let bottom = size.height - 6
        let ring = CGRect(x: 0, y: top, width: size.width, height: bottom - top)
        let from = CGPoint(x: 0, y: 0), to = CGPoint(x: size.width, y: 0)
        let metal = Gradient(stops: [
            .init(color: AurumColor.background, location: 0), .init(color: AurumColor.surface, location: 0.24),
            .init(color: AurumColor.surfaceRaised, location: 0.5),
            .init(color: AurumColor.surface, location: 0.76), .init(color: AurumColor.background, location: 1)
        ])
        context.fill(Path(ring), with: .linearGradient(metal, startPoint: from, endPoint: to))
        let rim = Gradient(colors: [.clear, AurumColor.textPrimary.opacity(0.22), .clear])
        for y in [top, bottom - 0.5] {
            context.fill(Path(CGRect(x: 0, y: y, width: size.width, height: 0.5)), with: .linearGradient(rim, startPoint: from, endPoint: to))
        }

        func angle(_ i: Double) -> Double { min(max((i - at) * perNotch, -half), half) }
        func place(_ i: Double) -> CGFloat { middle + middle * CGFloat(sin(angle(i))) }
        let foot = bottom - 7
        let low = min(at, wheel.neutral), high = max(at, wheel.neutral)
        let reach = half / perNotch + 1
        let first = max(Int((at - reach).rounded(.down)), Int(wheel.first.rounded(.up)))
        let last = min(Int((at + reach).rounded(.up)), Int(wheel.last.rounded(.down)))
        let engraving = Font.custom(Brand.current.fonts.textMedium, fixedSize: 10).monospacedDigit()
        for i in stride(from: first, through: last, by: 1) {
            let step = Double(i)
            let light = cos(angle(step))
            guard light >= 0.12 else { continue }
            let x = place(step)
            let isTen = i % 10 == 0
            let isTurned = at != wheel.neutral && step >= low - 0.5 && step <= high + 0.5
            let tall: CGFloat = isTen ? 20 : i % 5 == 0 ? 15 : 10
            let ink = isTurned ? AurumColor.accent : AurumColor.textPrimary
            let strength = light * light * (isTen ? 1 : isTurned ? 0.85 : 0.55)
            let wide = (isTen ? 1.5 : 1) * CGFloat(0.5 + light / 2)
            context.fill(Path(CGRect(x: x - wide / 2, y: foot - tall, width: wide, height: tall)), with: .color(ink.opacity(strength)))
            if isTen {
                // The number under the pointer is the one written large above.
                let near = min(max((abs(step - at) - 1.2) / 2.4, 0), 1)
                let alpha = light * light * near * 0.8
                if alpha > 0.04 {
                    let number = Text(verbatim: format(step * self.step)).font(engraving).foregroundColor(ink.opacity(alpha))
                    context.draw(number, at: CGPoint(x: x, y: top + 5), anchor: .top)
                }
            }
            if step == wheel.neutral {
                context.fill(Path(ellipseIn: CGRect(x: x - 2, y: foot + 1.5, width: 4, height: 4)), with: .color(AurumColor.accent.opacity(light)))
            }
        }
        // How far it has been turned.
        if at != wheel.neutral {
            context.fill(Path(CGRect(x: place(low), y: bottom - 2, width: place(high) - place(low), height: 2)), with: .color(AurumColor.accent.opacity(0.9)))
        }
        // The fixed pointer on the barrel.
        var head = Path()
        head.move(to: CGPoint(x: middle - 5, y: top - 1))
        head.addLine(to: CGPoint(x: middle + 5, y: top - 1))
        head.addLine(to: CGPoint(x: middle, y: top + 6.5))
        head.closeSubpath()
        context.fill(head, with: .color(AurumColor.accent))
        context.fill(Path(CGRect(x: middle - 0.875, y: top + 5, width: 1.75, height: bottom - top - 5)), with: .color(AurumColor.accent))
    }
}

/// The dial's own measures, for whoever has to keep its room free.
public enum DialMetrics {
    /// Lower on a small phone, where the photo needs the room.
    @MainActor static var ring: CGFloat { UIScreen.main.bounds.height < 700 ? 56 : 68 }
    /// A dial with a one-line title.
    @MainActor public static var height: CGFloat { Size.touch + ring }
}

extension FilmDial where Trailing == EmptyView {
    public init(
        _ label: String, value: Binding<Double>, in range: ClosedRange<Double>, step: Double = 0.01, fineStep: Double? = nil,
        format: @escaping (Double) -> String = { "\(Int(($0 * 100).rounded()))" },
        onEditingChanged: @escaping (Bool) -> Void
    ) {
        self.init(label, value: value, in: range, step: step, fineStep: fineStep, format: format, onEditingChanged: onEditingChanged) { EmptyView() }
    }
}

/// The wheel itself, counted in notches. The same motion as `DialState` on Android.
@MainActor
private final class DialWheel: NSObject, ObservableObject {
    /// Where the wheel is, between notches while it moves.
    @Published private(set) var position: Double = 0
    var first: Double = 0
    var last: Double = 0
    var neutral: Double = 0
    var onStart: () -> Void = {}
    /// The notch, whether it is a firm one, and whether it should be felt: a
    /// fast turn passes more notches than a hand can tell apart.
    var onNotch: (Int, Bool, Bool) -> Void = { _, _, _ in }
    private var ticker: ScrollTicker = {
        var ticker = ScrollTicker()
        ticker.start(at: .min)
        return ticker
    }()
    var onRest: () -> Void = {}

    /// Notches of extra pull it takes to leave the neutral point.
    private let catchPull = 0.8
    /// How quickly the wheel loses speed, per second; more is heavier.
    private let weight = 5.0

    /// The finger's own position: ahead of `position` while the neutral point holds the wheel.
    private var pulled: Double = 0
    private var notch: Int?
    /// Notches reported in this turn. Their values come back through `follow` a moment later and are no news.
    private var reported: Set<Int> = []
    private var isTurning = false
    private var hasBegun = false
    private var isPlaced = false

    private var link: CADisplayLink?
    private var glide: (from: Double, to: Double, rate: Double, start: CFTimeInterval, isTurn: Bool)?

    private var holdsNeutral: Bool { neutral > first && neutral < last }

    /// Follows a value set elsewhere: another control, undo, a button.
    func follow(_ value: Double, isNewControl: Bool) {
        guard isPlaced else {
            isPlaced = true
            position = value
            return
        }
        if !isNewControl, isTurning, reported.contains(Int(value.rounded())) { return }
        halt()
        rest()
        guard abs(value - position) > 0.01 else { return }
        if UIAccessibility.isReduceMotionEnabled {
            position = value
        } else {
            run(to: value, rate: abs(value - position) < 3 ? 16 : 9, isTurn: false)
        }
    }

    /// Stops the wheel under a finger.
    func grab() {
        let wasMoving = glide != nil
        halt()
        pulled = pulledPosition(for: position)
        if wasMoving { isTurning = true }
    }

    func turn(by notches: Double) {
        guard notches != 0 else { return }
        if !isTurning {
            isTurning = true
            let near = position.rounded()
            notch = abs(position - near) < 0.01 ? Int(near) : nil
        }
        pulled = min(max(pulled + notches, pulledPosition(for: first)), pulledPosition(for: last))
        let next = heldPosition(for: pulled)
        if next != position { position = next }
        report()
    }

    /// Lets the wheel run on at `velocity` notches a second and come to rest on a notch.
    func release(velocity: Double) {
        guard isTurning else { return }
        let isThrown = abs(velocity) >= 4 && !UIAccessibility.isReduceMotionEnabled
        var target = min(max((position + (isThrown ? velocity / weight : 0)).rounded(), first), last)
        if holdsNeutral, isThrown, abs(target - neutral) <= 1 { target = neutral }
        guard abs(target - position) > 0.01, !UIAccessibility.isReduceMotionEnabled else {
            position = target
            return stop()
        }
        // Leaves at the finger's speed and loses it evenly: the last notches pass one by one.
        let rate = velocity / (target - position)
        run(to: target, rate: rate > 0 ? min(max(rate, 3.5), 18) : 14, isTurn: true)
    }

    /// Ends a turn at the last notch reported, for a change that cannot wait.
    func letGo() {
        halt()
        guard isTurning else { return }
        finish()
    }

    private func stop() {
        report()
        finish()
    }

    private func finish() {
        let begun = hasBegun
        rest()
        if begun { onRest() }
    }

    private func rest() {
        isTurning = false
        hasBegun = false
        notch = nil
        reported.removeAll()
    }

    private func report() {
        let now = Int(position.rounded())
        guard now != notch else { return }
        notch = now
        reported.insert(now)
        if !hasBegun {
            hasBegun = true
            onStart()
        }
        let place = Double(now)
        onNotch(now, place == neutral || place <= first || place >= last, ticker.moved(to: now, time: CACurrentMediaTime()))
    }

    // MARK: Motion

    private func run(to target: Double, rate: Double, isTurn: Bool) {
        halt()
        glide = (position, target, rate, CACurrentMediaTime(), isTurn)
        let link = CADisplayLink(target: self, selector: #selector(tick(_:)))
        link.add(to: .main, forMode: .common)
        self.link = link
    }

    private func halt() {
        // The display link keeps the wheel alive, so it must always be let go.
        link?.invalidate()
        link = nil
        glide = nil
    }

    @objc private func tick(_ link: CADisplayLink) {
        guard let glide else { return halt() }
        let left = (glide.to - glide.from) * exp(-glide.rate * (link.targetTimestamp - glide.start))
        let isDone = abs(left) < 0.03
        position = isDone ? glide.to : glide.to - left
        if isDone { halt() }
        guard glide.isTurn else { return }
        if isDone { stop() } else { report() }
    }

    private func heldPosition(for pulled: Double) -> Double {
        guard holdsNeutral else { return pulled }
        let d = pulled - neutral
        return neutral + (d < 0 ? -1 : 1) * max(0, abs(d) - catchPull)
    }

    private func pulledPosition(for position: Double) -> Double {
        guard holdsNeutral, position != neutral else { return position }
        return position + (position < neutral ? -catchPull : catchPull)
    }
}

/// A button that steps once, then keeps stepping while held.
private struct StepButton: View {
    let icon: AurumIcon
    let label: String
    let isEnabled: Bool
    let onEnd: () -> Void
    let onStep: () -> Void

    @State private var repeating: Task<Void, Never>?
    @State private var latest = Latest()

    /// The newest `onStep`: a long hold outlives the view value it began with.
    private final class Latest { var step: () -> Void = {} }

    var body: some View {
        latest.step = onStep
        return IconView(icon, size: 20)
            .foregroundColor(AurumColor.textPrimary)
            .opacity(isEnabled ? 1 : 0.35)
            .frame(width: Size.touch, height: Size.touch)
            .contentShape(Rectangle())
            .gesture(
                DragGesture(minimumDistance: 0)
                    .onChanged { _ in
                        guard repeating == nil else { return }
                        latest.step()
                        repeating = Task { @MainActor in
                            try? await Task.sleep(nanoseconds: 420_000_000)
                            while !Task.isCancelled {
                                latest.step()
                                try? await Task.sleep(nanoseconds: 80_000_000)
                            }
                        }
                    }
                    .onEnded { _ in
                        repeating?.cancel()
                        repeating = nil
                        // However long it was held, one step back undoes it.
                        onEnd()
                    }
            )
            .onDisappear { repeating?.cancel() }
            .accessibilityElement()
            .accessibilityLabel(label)
            .accessibilityAddTraits(.isButton)
            .accessibilityAction {
                onStep()
                onEnd()
            }
            .disabled(!isEnabled && repeating == nil)
    }
}

/// A short mechanical tick for each notch, made here from a decaying tone and
/// a little noise. Silent when the phone is, and never interrupts music.
@MainActor
private final class DialSound {
    static let shared = DialSound()
    private lazy var soft = Self.player(hertz: 2600, volume: 0.28)
    private lazy var firm = Self.player(hertz: 1500, volume: 0.5)
    private var last: CFTimeInterval = 0
    private var isReady = false

    func tick(isFirm: Bool) {
        let now = CACurrentMediaTime()
        // A fast wheel purrs instead of piling clicks on one another.
        guard isFirm || now - last > 0.024 else { return }
        last = now
        if !isReady {
            isReady = true
            try? AVAudioSession.sharedInstance().setCategory(.ambient, options: .mixWithOthers)
        }
        let player = isFirm ? firm : soft
        player?.currentTime = 0
        player?.play()
    }

    private static func player(hertz: Double, volume: Double) -> AVAudioPlayer? {
        let rate = 44_100
        let count = rate / 70
        var noise: UInt32 = 7
        var samples = Data(capacity: count * 2)
        for i in 0..<count {
            let t = Double(i) / Double(rate)
            noise = noise &* 1_664_525 &+ 1_013_904_223
            let hiss = Double(noise) / Double(UInt32.max) * 2 - 1
            let body = sin(2 * .pi * hertz * t) * exp(-t * 520)
            let sample = Int16((body * 0.7 + hiss * exp(-t * 1800) * 0.3) * volume * Double(Int16.max))
            withUnsafeBytes(of: sample.littleEndian) { samples.append(contentsOf: $0) }
        }
        var wav = Data()
        func text(_ s: String) { wav.append(contentsOf: Array(s.utf8)) }
        func number<T: FixedWidthInteger>(_ n: T) { withUnsafeBytes(of: n.littleEndian) { wav.append(contentsOf: $0) } }
        text("RIFF"); number(UInt32(36 + samples.count)); text("WAVEfmt ")
        number(UInt32(16)); number(UInt16(1)); number(UInt16(1))
        number(UInt32(rate)); number(UInt32(rate * 2)); number(UInt16(2)); number(UInt16(16))
        text("data"); number(UInt32(samples.count))
        wav.append(samples)
        let player = try? AVAudioPlayer(data: wav)
        player?.prepareToPlay()
        return player
    }
}
