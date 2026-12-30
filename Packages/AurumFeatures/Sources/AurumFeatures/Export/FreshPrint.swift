import SwiftUI
import AurumCore
import AurumDesign

/// The finished photo as a print: it slides out of a slot, slows to a stop
/// and develops.
struct FreshPrint: View {
    let picture: CGImage
    /// Where the photo is, when `picture` already has its own paper or film. Only the photo develops then.
    var window: NormalizedRect?
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var isOut = false
    @State private var developed: Double = 0

    var body: some View {
        GeometryReader { geo in
            let border: CGFloat = window == nil ? 7 : 0
            let height = geo.size.height - 10
            let ratio = CGFloat(picture.width) / CGFloat(max(picture.height, 1))
            let width = min((height - border * 2) * ratio + border * 2, geo.size.width)
            ZStack(alignment: .top) {
                print(width: width - border * 2, height: height - border * 2)
                    .padding(border)
                    .background(AurumColor.textPrimary)
                    .clipShape(RoundedRectangle(cornerRadius: window == nil ? 3 : 0))
                    .offset(y: isOut ? 6 : -height)
                    .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
                    .clipped()
                Capsule()
                    .fill(AurumColor.goldHairline)
                    .frame(width: width + 28, height: 2)
            }
        }
        .onAppear {
            guard Motion.loopsEnabled, !reduceMotion else {
                isOut = true
                developed = 1
                return
            }
            withAnimation(Motion.coast) { isOut = true }
            withAnimation(.timingCurve(0.3, 0, 0.2, 1, duration: 1.9).delay(0.35)) { developed = 1 }
        }
        .accessibilityHidden(true)
    }

    private func print(width: CGFloat, height: CGFloat) -> some View {
        let whole = Image(decorative: picture, scale: 1).resizable().scaledToFill().frame(width: width, height: height).clipped()
        return ZStack {
            if let window {
                whole
                // Black under the photo, so it comes up out of the dark and not out of the finished picture.
                Color.black.mask { WindowShape(window: window) }
                whole.aurumDeveloping(developed).mask { WindowShape(window: window) }
            } else {
                whole.aurumDeveloping(developed).clipped()
            }
        }
        .frame(width: width, height: height)
    }
}

/// The photo's place inside its paper or film.
private struct WindowShape: Shape {
    let window: NormalizedRect

    func path(in rect: CGRect) -> Path {
        Path(CGRect(x: rect.minX + rect.width * window.x, y: rect.minY + rect.height * window.y, width: rect.width * window.width, height: rect.height * window.height))
    }
}
