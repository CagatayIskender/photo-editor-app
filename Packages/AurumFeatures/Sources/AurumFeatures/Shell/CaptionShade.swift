import SwiftUI
import AurumDesign

extension View {
    /// Darkens the foot of a picture under the words on it. The shade is as
    /// tall as the words and fades out `lead` above them, so it still covers
    /// them when large text makes them taller. At their first line it is dark
    /// enough for ivory text on a white photo.
    func captionShade(lead: CGFloat = 72) -> some View {
        padding(.top, lead)
            .background {
                GeometryReader { geo in
                    let top = lead / max(geo.size.height, lead)
                    LinearGradient(
                        stops: [
                            .init(color: AurumColor.background.opacity(0), location: 0),
                            .init(color: AurumColor.background.opacity(0.62), location: top),
                            .init(color: AurumColor.background.opacity(0.74), location: top + (1 - top) * 0.45),
                            .init(color: AurumColor.background.opacity(0.95), location: 1)
                        ],
                        startPoint: .top, endPoint: .bottom
                    )
                }
                .allowsHitTesting(false)
            }
    }
}
