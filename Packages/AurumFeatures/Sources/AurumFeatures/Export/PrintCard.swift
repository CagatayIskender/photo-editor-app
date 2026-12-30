import SwiftUI
import AurumDesign

/// A picture as a paper print with an ivory border, as large as fits. Any
/// shape of photo keeps its proportions.
struct PrintCard: View {
    let picture: CGImage
    var border: CGFloat = 5
    /// False when the picture already has its own paper or film.
    var hasBorder = true

    /// The size of the whole print, border included, that fits in the given space.
    static func size(of picture: CGImage, maxWidth: CGFloat, maxHeight: CGFloat, border: CGFloat = 5) -> CGSize {
        let ratio = CGFloat(picture.width) / CGFloat(max(picture.height, 1))
        let width = min(maxWidth - border * 2, (maxHeight - border * 2) * ratio)
        return CGSize(width: width + border * 2, height: width / ratio + border * 2)
    }

    var body: some View {
        Image(decorative: picture, scale: 1)
            .resizable()
            .scaledToFit()
            .padding(hasBorder ? border : 0)
            .background(AurumColor.textPrimary)
            .clipShape(RoundedRectangle(cornerRadius: hasBorder ? 3 : 0))
    }
}
