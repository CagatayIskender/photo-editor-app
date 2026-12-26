import SwiftUI
import AurumCore
import AurumDesign
import AurumRender

// The ways text can look, offered the same way on a photo and on a video.

/// The fonts, each written in itself.
struct FontChoices: View {
    let text: TextOverlay
    let choose: (String) -> Void

    var body: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: Spacing.xs) {
                ForEach(OverlayFont.all) { font in
                    FontTile(font: font, isSelected: text.fontID == font.id) { choose(font.id) }
                }
            }
            .padding(.horizontal, Spacing.m)
        }
    }
}

private struct FontTile: View {
    let font: OverlayFont
    let isSelected: Bool
    let action: () -> Void
    @ScaledMetric(relativeTo: .body) private var size: CGFloat = 17

    var body: some View {
        Button(action: action) {
            Text(verbatim: font.displayName)
                .font(Font(OverlayRasterizer.uiFont(for: font.id, size: size) as CTFont))
                .lineLimit(1)
                .foregroundColor(isSelected ? AurumColor.onAccent : AurumColor.textPrimary)
                .padding(.horizontal, Spacing.s)
                .frame(minHeight: 36)
                .background(RoundedRectangle(cornerRadius: Radius.chip).fill(isSelected ? AurumColor.accent : AurumColor.surfaceRaised))
                .reachable()
        }
        .buttonStyle(.pressable)
        .accessibilityLabel("Font \(font.displayName)")
        .accessibilityAddTraits(isSelected ? .isSelected : [])
    }
}

/// The colours, as dots with a full-size touch area.
struct ColourChoices: View {
    let text: TextOverlay
    let choose: (String) -> Void

    var body: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 0) {
                ForEach(TextSheet.palette, id: \.self) { hex in
                    let isSelected = text.colorHex.caseInsensitiveCompare(hex) == .orderedSame
                    Button { choose(hex) } label: {
                        Circle().fill(Color(hex: hex))
                            .frame(width: 30, height: 30)
                            .overlay(Circle().stroke(isSelected ? AurumColor.accent : AurumColor.hairline, lineWidth: isSelected ? 2 : 1))
                            .reachable()
                    }
                    .buttonStyle(.pressable)
                    .accessibilityLabel("Colour \(hex)")
                    .accessibilityAddTraits(isSelected ? .isSelected : [])
                }
            }
            .padding(.horizontal, Spacing.xs)
        }
    }
}

/// The treatments: shadow, outline, label…
struct StyleChoices: View {
    let text: TextOverlay
    let choose: (TextStyle) -> Void

    var body: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: Spacing.xs) {
                ForEach(TextStyle.allCases, id: \.self) { style in
                    Chip(TextSheet.name(of: style), isSelected: text.style == style) { choose(style) }
                }
            }
            .padding(.horizontal, Spacing.m)
        }
    }
}
