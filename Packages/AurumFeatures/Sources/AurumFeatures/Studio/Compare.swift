import SwiftUI
import AurumDesign

/// Tap for the divider, touch and hold for the whole original. On the photo,
/// within the thumb's reach. The photo itself answers to the same press; this
/// is the one that can be seen.
struct CompareButton: View {
    @ObservedObject var model: StudioViewModel
    @GestureState private var isPressed = false
    @State private var holding: Task<Void, Never>?
    @State private var wasHeld = false

    var body: some View {
        IconView(.compare, size: 20)
            .foregroundColor(model.isDivided || model.isComparing ? AurumColor.accent : AurumColor.textPrimary)
            .frame(width: 40, height: 40)
            .background(Circle().fill(AurumColor.background.opacity(0.72)))
            .reachable()
            .gesture(
                DragGesture(minimumDistance: 0)
                    .updating($isPressed) { _, pressed, _ in pressed = true }
                    .onEnded { value in
                        guard !wasHeld, abs(value.translation.width) < 20, abs(value.translation.height) < 20 else { return }
                        toggle()
                    }
            )
            .onChange(of: isPressed) { pressed in
                holding?.cancel()
                guard pressed else {
                    if wasHeld { model.isComparing = false }
                    return
                }
                wasHeld = false
                holding = Task { @MainActor in
                    // Longer than a tap, shorter than a long press: the original should be there at once.
                    try? await Task.sleep(nanoseconds: 180_000_000)
                    guard !Task.isCancelled else { return }
                    wasHeld = true
                    model.isComparing = true
                    Haptics.detent()
                }
            }
            .hoverEffect(.highlight)
            .accessibilityElement()
            .accessibilityLabel("Compare with the original")
            .accessibilityAddTraits(model.isDivided ? [.isButton, .isSelected] : .isButton)
            .accessibilityAction { toggle() }
            // A press can't be held with VoiceOver, so there the original stays until the next one.
            .accessibilityAction(named: Text("Show the original")) { model.isComparing.toggle() }
            .accessibilityIdentifier("studio.compare")
    }

    private func toggle() {
        model.toggleDivider()
        Haptics.detent()
    }
}

/// The line between the original and the edit, over `view`, the part of the
/// photo on screen.
struct CompareDivider: View {
    @Binding var split: CGFloat
    let view: CGRect
    /// Where the line was when the finger landed.
    @State private var start: CGFloat?

    var body: some View {
        let x = view.minX + view.width * split
        ZStack {
            Rectangle()
                .fill(AurumColor.accent)
                .frame(width: 1.5, height: view.height)
                .position(x: x, y: view.midY)
                .allowsHitTesting(false)
            handle
                // Low on the photo, where the thumb is, and clear of the buttons in its corners.
                .position(x: x, y: max(view.minY + 30, view.maxY - 82))
        }
    }

    private var handle: some View {
        IconView(.compare, size: 18)
            .foregroundColor(AurumColor.accent)
            .frame(width: 40, height: 40)
            .background(Circle().fill(AurumColor.background.opacity(0.72)))
            .overlay(Circle().stroke(AurumColor.accent, lineWidth: 1))
            .overlay(alignment: .leading) { side(Text("Before")).alignmentGuide(.leading) { $0.width + 6 } }
            .overlay(alignment: .trailing) { side(Text("After")).alignmentGuide(.trailing) { _ in -6 } }
            .frame(width: 60, height: 60)
            .contentShape(Rectangle())
            .highPriorityGesture(drag)
            .accessibilityElement(children: .ignore)
            .accessibilityLabel("Before and after")
            .accessibilityValue(Text(verbatim: Double(split).formatted(.percent.precision(.fractionLength(0)))))
            .accessibilityAdjustableAction { direction in
                switch direction {
                case .increment: split = min(split + 0.1, 1)
                case .decrement: split = max(split - 0.1, 0)
                @unknown default: break
                }
            }
    }

    private func side(_ text: Text) -> some View {
        text.aurumText(.caption, color: AurumColor.textPrimary)
            .padding(.horizontal, 8).padding(.vertical, 3)
            .background(Capsule().fill(AurumColor.background.opacity(0.6)))
            .fixedSize()
            .allowsHitTesting(false)
    }

    private var drag: some Gesture {
        DragGesture(minimumDistance: 1, coordinateSpace: .global)
            .onChanged { value in
                if start == nil { start = split; Haptics.detent() }
                split = min(max((start ?? split) + value.translation.width / max(view.width, 1), 0), 1)
            }
            .onEnded { value in
                // Let go with speed and the line glides on, then slows to a stop.
                let landing = min(max((start ?? split) + value.predictedEndTranslation.width / max(view.width, 1), 0.04), 0.96)
                start = nil
                withAnimation(Motion.respectingReduceMotion(Motion.settle)) { split = landing }
            }
    }
}
