import SwiftUI
import AurumCore
import AurumDesign

/// Every film look on one strip of film. The strip runs in from the side the
/// first time it is seen and coasts to a stop; tapping a frame opens the
/// picker with that look queued.
struct FilmStripSection: View {
    let looks: [LookRecipe]
    let gallery: SampleGallery
    let onPick: (LookRecipe) -> Void

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var hasRun = !Motion.loopsEnabled || UIAccessibility.isVoiceOverRunning

    static let picture = CGSize(width: 148, height: 185)
    static let margin: CGFloat = 20

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.m) {
            VStack(alignment: .leading, spacing: Spacing.xxs) {
                Text("The film room").aurumText(.title)
                Text("Grain, soft light and the colour of a real roll. Tap a frame to wear it.")
                    .aurumText(.body, color: AurumColor.textSecondary)
                    .fixedSize(horizontal: false, vertical: true)
            }
            .padding(.horizontal, Spacing.m)
            .accessibilityElement(children: .combine)
            .accessibilityAddTraits(.isHeader)

            ScrollView(.horizontal, showsIndicators: false) {
                LazyHStack(spacing: 0) {
                    ForEach(Array(looks.enumerated()), id: \.element.id) { index, look in
                        Button {
                            Haptics.apply()
                            onPick(look)
                        } label: {
                            StripFrame(look: look, sample: SamplePhoto.at(index), number: index + 1, gallery: gallery)
                        }
                        .buttonStyle(PressableStyle(scale: 0.98))
                        .accessibilityLabel(look.tier == .member ? String(localized: "\(look.name), members only") : look.name)
                        .accessibilityHint("Pick a photo to edit with this look")
                        .accessibilityIdentifier("salon.film.\(index)")
                    }
                }
                .padding(.horizontal, Spacing.m)
                .background(FilmBase(margin: Self.margin))
                .offset(x: hasRun || reduceMotion ? 0 : 640)
            }
            .frame(height: Self.picture.height + Self.margin * 2)
            .aurumOnScrollIntoView {
                withAnimation(reduceMotion ? nil : Motion.coast) { hasRun = true }
            }
        }
    }
}

/// One frame of the strip: the photo, and the look's name and frame number
/// printed along the edge between the sprocket holes.
private struct StripFrame: View {
    let look: LookRecipe
    let sample: SamplePhoto
    let number: Int
    let gallery: SampleGallery
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    private let slack: CGFloat = 28

    var body: some View {
        let size = FilmStripSection.picture
        VStack(spacing: 0) {
            Color.clear.frame(height: FilmStripSection.margin)
            GeometryReader { geo in
                // The picture lags the strip a little as it is pulled along.
                let centre = geo.frame(in: .global).midX - UIScreen.main.bounds.midX
                let shift = reduceMotion ? 0 : max(-1, min(1, centre / UIScreen.main.bounds.width)) * -slack / 2
                SampleFrame(gallery: gallery, sample: sample, look: look, maxPixelSize: 640)
                    .frame(width: size.width + slack, height: size.height)
                    .offset(x: shift - slack / 2)
            }
            .frame(width: size.width, height: size.height)
            .clipShape(RoundedRectangle(cornerRadius: 3))
            .overlay(alignment: .bottomLeading) { caption }
            .overlay(alignment: .topTrailing) {
                if look.tier == .member { CrownBadge(size: 20).padding(6) }
            }
            Color.clear.frame(height: FilmStripSection.margin)
        }
        .padding(.horizontal, 5)
        .contentShape(Rectangle())
    }

    private var caption: some View {
        HStack(alignment: .firstTextBaseline) {
            Text(look.name)
                .font(AurumTextStyle.caption.font.weight(.medium))
                .foregroundColor(AurumColor.textPrimary)
                .lineLimit(1)
            Spacer(minLength: 4)
            Text(verbatim: "\(number)A")
                .font(AurumTextStyle.label.font.monospacedDigit())
                .foregroundColor(FilmStock.edgePrint)
        }
        .padding(.horizontal, 8)
        .padding(.bottom, 7)
        .padding(.top, 26)
        .background(LinearGradient(colors: [.clear, .black.opacity(0.7)], startPoint: .top, endPoint: .bottom))
    }
}
