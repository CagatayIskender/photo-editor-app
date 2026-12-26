import SwiftUI
import AurumDesign

/// The Salon's second row of create tiles: 3D Motion, collage and carousel.
struct AtelierCreateRow: View {
    @ObservedObject var app: AppModel

    var body: some View {
        HStack(spacing: Spacing.s) {
            CreateTile(icon: .threeD, title: String(localized: "3D Motion"), subtitle: String(localized: "Depth for a still")) {
                app.openDepthMotion()
            }
            .aurumEntrance(0, distance: 10)
            .accessibilityIdentifier("salon.depthMotion")
            CreateTile(icon: .collage, title: String(localized: "Collage"), subtitle: String(localized: "Photos, composed")) {
                app.openCollage()
            }
            .aurumEntrance(1, distance: 10)
            .accessibilityIdentifier("salon.collage")
            CreateTile(icon: .panels, title: String(localized: "Carousel"), subtitle: String(localized: "One photo, many panels")) {
                app.openCarousel()
            }
            .aurumEntrance(2, distance: 10)
            .accessibilityIdentifier("salon.carousel")
        }
        .padding(.horizontal, Spacing.m)
    }
}
