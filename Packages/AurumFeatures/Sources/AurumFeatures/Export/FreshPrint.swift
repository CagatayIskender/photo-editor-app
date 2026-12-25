import SwiftUI
import AurumDesign

/// The finished photo as a print: it slides out of a slot, slows to a stop
/// and develops.
struct FreshPrint: View {
    let picture: CGImage
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var isOut = false
    @State private var developed: Double = 0

    var body: some View {
        GeometryReader { geo in
            let border: CGFloat = 7
            let height = geo.size.height - 10
            let ratio = CGFloat(picture.width) / CGFloat(max(picture.height, 1))
            let width = min((height - border * 2) * ratio + border * 2, geo.size.width)
            ZStack(alignment: .top) {
                Image(decorative: picture, scale: 1)
                    .resizable()
                    .scaledToFill()
                    .frame(width: width - border * 2, height: height - border * 2)
                    .clipped()
                    .aurumDeveloping(developed)
                    .clipped()
                    .padding(border)
                    .background(AurumColor.textPrimary)
                    .clipShape(RoundedRectangle(cornerRadius: 3))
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
}
