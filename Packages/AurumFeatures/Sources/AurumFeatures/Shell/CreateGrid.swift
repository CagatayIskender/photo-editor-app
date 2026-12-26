import SwiftUI
import AurumDesign

/// Every other way to create, next to photo editing: video, templates, the
/// camera, 3D Motion, collage and carousel.
struct CreateGrid: View {
    @ObservedObject var app: AppModel
    let isRegular: Bool
    @Environment(\.dynamicTypeSize) private var typeSize

    private struct Entry: Identifiable {
        let id: String
        let icon: AurumIcon
        let title: String
        let subtitle: String
        let open: () -> Void
    }

    private var entries: [Entry] {
        [
            Entry(id: "video", icon: .video, title: String(localized: "Video"), subtitle: String(localized: "Clips and photos")) { app.startVideo() },
            Entry(id: "templates", icon: .clapper, title: String(localized: "Templates"), subtitle: String(localized: "Cut to the beat")) { app.openTemplates() },
            Entry(id: "camera", icon: .camera, title: String(localized: "Camera"), subtitle: String(localized: "Shoot in a look")) { app.openCamera() },
            Entry(id: "depthMotion", icon: .threeD, title: String(localized: "3D Motion"), subtitle: String(localized: "Depth for a still")) { app.openDepthMotion() },
            Entry(id: "collage", icon: .collage, title: String(localized: "Collage"), subtitle: String(localized: "Photos, composed")) { app.openCollage() },
            Entry(id: "carousel", icon: .panels, title: String(localized: "Carousel"), subtitle: String(localized: "One photo, many panels")) { app.openCarousel() }
        ]
    }

    /// Fewer beside each other when large text would break a name in the middle of a word.
    private var columns: Int {
        if typeSize >= .accessibility3 { return 1 }
        return typeSize >= .xxxLarge ? 2 : 3
    }

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.s) {
            Text("Create").aurumText(.headline).accessibilityAddTraits(.isHeader)
            if isRegular {
                // On iPad they sit in one grid that fills the width.
                LazyVGrid(columns: [GridItem(.adaptive(minimum: typeSize.isAccessibilitySize ? 280 : 168), spacing: Spacing.s)], spacing: Spacing.s) {
                    ForEach(entries) { tile($0) }
                }
            } else {
                let entries = entries
                ForEach(Array(stride(from: 0, to: entries.count, by: columns)), id: \.self) { start in
                    HStack(spacing: Spacing.s) {
                        ForEach(Array(entries[start..<min(start + columns, entries.count)])) { tile($0) }
                    }
                    // Every tile in a row is as tall as the tallest one.
                    .fixedSize(horizontal: false, vertical: true)
                }
            }
        }
        .padding(.horizontal, Spacing.m)
    }

    private func tile(_ entry: Entry) -> some View {
        CreateTile(icon: entry.icon, title: entry.title, subtitle: entry.subtitle, action: entry.open)
            .accessibilityIdentifier("salon.\(entry.id)")
    }
}

/// A Salon entry into a create flow: icon, name and a short line.
struct CreateTile: View {
    let icon: AurumIcon
    let title: String
    let subtitle: String
    let action: () -> Void

    var body: some View {
        Button {
            Haptics.detent()
            action()
        } label: {
            VStack(alignment: .leading, spacing: Spacing.xxs) {
                IconView(icon, size: 22)
                    .foregroundColor(AurumColor.accent)
                    .padding(.bottom, Spacing.xs)
                Text(title).aurumText(.headline).minimumScaleFactor(0.75)
                Text(subtitle).aurumText(.caption, color: AurumColor.textTertiary)
            }
            .multilineTextAlignment(.leading)
            .padding(Spacing.s)
            .frame(maxWidth: .infinity, minHeight: 116, maxHeight: .infinity, alignment: .topLeading)
            .background(
                RoundedRectangle(cornerRadius: Radius.thumbnail)
                    .fill(LinearGradient(colors: [AurumColor.surfaceRaised, AurumColor.surface], startPoint: .topLeading, endPoint: .bottomTrailing))
            )
            .overlay(RoundedRectangle(cornerRadius: Radius.thumbnail).stroke(AurumColor.hairline, lineWidth: 1))
            .contentShape(RoundedRectangle(cornerRadius: Radius.thumbnail))
        }
        .buttonStyle(CreateTileButtonStyle())
        .contentShape(.hoverEffect, RoundedRectangle(cornerRadius: Radius.thumbnail))
        .hoverEffect(.lift)
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(.isButton)
    }
}

/// A gentle press: the tile settles slightly, without motion when reduced.
struct CreateTileButtonStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        TileBody(configuration: configuration)
    }

    private struct TileBody: View {
        let configuration: Configuration
        @Environment(\.accessibilityReduceMotion) private var reduceMotion

        var body: some View {
            configuration.label
                .scaleEffect(configuration.isPressed && !reduceMotion ? 0.965 : 1)
                .opacity(configuration.isPressed ? 0.85 : 1)
                .animation(.spring(response: 0.28, dampingFraction: 0.72), value: configuration.isPressed)
        }
    }
}
