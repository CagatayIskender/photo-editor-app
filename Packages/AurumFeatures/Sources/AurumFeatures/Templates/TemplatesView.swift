import SwiftUI
import AurumCore
import AurumDesign

/// One-tap video templates. Pick one, pick its photos and clips, and the
/// edit is built on the beat and opened in the video editor.
struct TemplatesView: View {
    @ObservedObject var app: AppModel
    @StateObject private var model: TemplatesViewModel
    @State private var path: [String] = []
    @State private var hasAppeared = false
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    @Environment(\.horizontalSizeClass) private var horizontalSizeClass

    /// Fixed columns on a phone; on iPad as many as the width allows.
    private var columns: [GridItem] {
        if horizontalSizeClass == .regular {
            return [GridItem(.adaptive(minimum: 220), spacing: Spacing.s)]
        }
        return [GridItem(.flexible(), spacing: Spacing.s), GridItem(.flexible(), spacing: Spacing.s)]
    }

    init(app: AppModel) {
        self.app = app
        _model = StateObject(wrappedValue: TemplatesViewModel(deps: app.deps))
    }

    var body: some View {
        NavigationStack(path: $path) {
            ScrollView {
                VStack(alignment: .leading, spacing: Spacing.m) {
                    Text("Choose a template, add your photos and clips, and AURUM cuts them to the beat.")
                        .aurumText(.body, color: AurumColor.textSecondary)
                        .padding(.horizontal, Spacing.m)
                        .aurumEntrance(0, distance: 8)
                    if model.templates.isEmpty {
                        VStack(spacing: Spacing.s) {
                            IconView(.sparkle, size: 28).foregroundColor(AurumColor.textTertiary)
                            Text("No templates yet.")
                                .aurumText(.body, color: AurumColor.textTertiary)
                        }
                        .padding(Spacing.xl)
                        .frame(maxWidth: .infinity)
                    }
                    LazyVGrid(columns: columns, spacing: Spacing.s) {
                        ForEach(Array(model.templates.enumerated()), id: \.element.id) { index, template in
                            NavigationLink(value: template.id) {
                                TemplateCard(template: template) {
                                    TemplatePreviewPicture(
                                        template: template, gallery: app.gallery,
                                        photos: TemplatePreviewPicture.photos(forCard: index),
                                        swatch: model.swatch(for: template).map(Color.init(hex:)),
                                        isPlaying: path.isEmpty
                                    )
                                }
                            }
                            .buttonStyle(.pressable)
                            .opacity(hasAppeared || reduceMotion ? 1 : 0)
                            .offset(y: hasAppeared || reduceMotion ? 0 : 16)
                            .animation(Motion.respectingReduceMotion(Motion.atelier.delay(Double(index) * 0.05)), value: hasAppeared)
                            .accessibilityIdentifier("templates.card.\(index)")
                        }
                    }
                    .padding(.horizontal, Spacing.m)
                }
                .padding(.vertical, Spacing.m)
            }
            .background(AurumColor.background.ignoresSafeArea())
            .navigationTitle("Templates")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Close") { app.closeFlow() }
                        .foregroundColor(AurumColor.textSecondary)
                }
            }
            .toolbarBackground(AurumColor.background, for: .navigationBar)
            .navigationDestination(for: String.self) { id in
                if let template = model.templates.first(where: { $0.id == id }) {
                    MediaPickerView(app: app, required: template.mediaCount, title: Localized.dynamic(template.name), embedded: true) { picked in
                        if let project = model.build(template, media: picked) {
                            app.openVideo(project, source: "template")
                        }
                    }
                }
            }
            .alert("Couldn't build the video", isPresented: Binding(get: { model.failure != nil }, set: { if !$0 { model.failure = nil } })) {
                Button("Done", role: .cancel) {}
            } message: {
                Text(model.failure ?? "")
            }
        }
        .preferredColorScheme(.dark)
        .onAppear { hasAppeared = true }
    }
}

/// A template's card: the template itself playing, its name, tagline, how many
/// photos or clips it takes, its length, and the crown if it's for members.
struct TemplateCard<Preview: View>: View {
    let template: TemplateDefinition
    @ViewBuilder let preview: () -> Preview

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.xxs) {
            Spacer(minLength: 0)
            Text(Localized.dynamic(template.name)).aurumText(.editorial).lineLimit(2)
            Text(Localized.dynamic(template.tagline)).aurumText(.caption, color: AurumColor.textPrimary.opacity(0.86)).lineLimit(2)
            HStack(spacing: Spacing.xs) {
                Text(TemplatesViewModel.mediaCountText(template.mediaCount))
                Text(verbatim: "·")
                Text(verbatim: VideoEditorView.timecode(TemplatesViewModel.length(of: template)))
            }
            .aurumText(.label, color: AurumColor.textSecondary)
            .padding(.top, Spacing.xxs)
        }
        .padding(Spacing.s)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
        .background {
            // Dark enough under the words on any photo.
            LinearGradient(
                stops: [
                    .init(color: .clear, location: 0.36),
                    .init(color: AurumColor.background.opacity(0.7), location: 0.7),
                    .init(color: AurumColor.background.opacity(0.92), location: 1)
                ],
                startPoint: .top, endPoint: .bottom
            )
        }
        .background(preview())
        .aspectRatio(0.62, contentMode: .fit)
        .clipShape(RoundedRectangle(cornerRadius: Radius.card))
        .overlay(RoundedRectangle(cornerRadius: Radius.card).stroke(
            LinearGradient(colors: [AurumColor.goldHairline, AurumColor.hairline], startPoint: .topLeading, endPoint: .bottomTrailing),
            lineWidth: 1
        ))
        .shadow(color: .black.opacity(0.28), radius: 10, y: 6)
        .overlay(alignment: .topTrailing) {
            if template.tier == .member { CrownBadge(size: 22).padding(Spacing.xs) }
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(accessibilityText)
        .accessibilityAddTraits(.isButton)
    }

    private var accessibilityText: String {
        let base = "\(Localized.dynamic(template.name)), \(Localized.dynamic(template.tagline)), \(TemplatesViewModel.mediaCountText(template.mediaCount))"
        return template.tier == .member ? String(localized: "\(base), members only") : base
    }
}
