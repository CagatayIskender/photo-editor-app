import SwiftUI
import AurumCore
import AurumDesign

/// The welcome picture: a plain photo that turns into film as a line of light
/// crosses it and slows to a stop. The line can then be dragged.
struct BeforeAfterStage: View {
    let gallery: SampleGallery
    let sample: SamplePhoto
    let look: LookRecipe?

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    /// How far across the untouched photo reaches, 0...1.
    @State private var split: CGFloat = 1
    @State private var isHeld = false

    private static let rest: CGFloat = 0.4

    var body: some View {
        GeometryReader { geo in
            let x = geo.size.width * split
            ZStack(alignment: .topLeading) {
                SampleFrame(gallery: gallery, sample: sample, look: look, maxPixelSize: 1000)
                SampleFrame(gallery: gallery, sample: sample, look: nil, maxPixelSize: 1000)
                    .mask(alignment: .leading) { Rectangle().frame(width: x) }
                handle(height: geo.size.height)
                    .offset(x: x - 30)
                    .highPriorityGesture(drag(width: geo.size.width))
            }
            .coordinateSpace(name: "stage")
            // The picture dissolves into the page instead of ending at an edge.
            .mask {
                LinearGradient(
                    stops: [.init(color: .black, location: 0), .init(color: .black, location: 0.7), .init(color: .clear, location: 1)],
                    startPoint: .top, endPoint: .bottom
                )
            }
        }
        .ignoresSafeArea(edges: .top)
        .onAppear {
            guard Motion.loopsEnabled, !reduceMotion else { split = Self.rest; return }
            withAnimation(.timingCurve(0.16, 1, 0.3, 1, duration: 2.6).delay(1.3)) { split = Self.rest }
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("Before and after")
        .accessibilityAdjustableAction { direction in
            switch direction {
            case .increment: split = max(split - 0.2, 0)
            case .decrement: split = min(split + 0.2, 1)
            @unknown default: break
            }
        }
    }

    private func handle(height: CGFloat) -> some View {
        ZStack {
            Rectangle()
                .fill(AurumColor.accent)
                .frame(width: 1.5)
                .shadow(color: AurumColor.accent.opacity(0.9), radius: 10)
            Circle()
                .fill(AurumColor.background.opacity(0.7))
                .frame(width: 40, height: 40)
                .overlay(Circle().stroke(AurumColor.accent, lineWidth: 1))
                .overlay(IconView(.compare, size: 18).foregroundColor(AurumColor.accent))
                .scaleEffect(isHeld ? 1.12 : 1)
                .animation(Motion.respectingReduceMotion(Motion.atelier), value: isHeld)
        }
        .frame(width: 60, height: height)
        .contentShape(Rectangle())
    }

    private func drag(width: CGFloat) -> some Gesture {
        DragGesture(minimumDistance: 1, coordinateSpace: .named("stage"))
            .onChanged { value in
                if !isHeld { isHeld = true; Haptics.detent() }
                split = min(max(value.location.x / max(width, 1), 0.04), 0.96)
            }
            .onEnded { value in
                isHeld = false
                // Let go with speed and the line glides on, then slows to a stop.
                let landing = min(max(value.predictedEndLocation.x / max(width, 1), 0.04), 0.96)
                withAnimation(Motion.respectingReduceMotion(Motion.settle)) { split = landing }
            }
    }
}
