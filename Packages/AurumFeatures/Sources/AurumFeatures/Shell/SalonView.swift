import SwiftUI
import AurumCore
import AurumDesign
import AurumServices

/// The home tab. For someone with work it opens on that work: the edit they
/// left, then their latest prints. A first visit opens on the film reel.
/// Below come the film looks, the other ways to create, and one shelf that
/// shows a collection at a time. Tapping a look opens the picker with that
/// look queued, so the photo opens already wearing it.
struct SalonView: View {
    @ObservedObject var app: AppModel
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass
    @State private var collectionID: String?

    private var isRegular: Bool { horizontalSizeClass == .regular }

    var body: some View {
        let unfinished = app.unfinished
        ScrollView {
            VStack(alignment: .leading, spacing: Spacing.xl) {
                header.aurumEntrance(0, distance: 8)
                opening(unfinished).aurumEntrance(1, distance: 28)
                ownShelf(unfinished)
                if let sheet = offeredSheet {
                    MonthCard(app: app, sheet: sheet).padding(.horizontal, Spacing.m).aurumEntrance(2)
                }
                if !app.catalog.filmLooks.isEmpty {
                    FilmStripSection(looks: app.catalog.filmLooks, gallery: app.gallery) { look in
                        app.startCreating(withLook: look.id)
                    }
                }
                if isRegular {
                    regularCreateGrid.aurumScrollReveal()
                } else {
                    createRow.aurumScrollReveal()
                    AtelierCreateRow(app: app).aurumScrollReveal()
                }
                DropsSection(app: app).aurumScrollReveal()
                collectionShelf.aurumScrollReveal()
            }
            .padding(.bottom, Spacing.xl)
            .animation(Motion.respectingReduceMotion(Motion.atelier), value: unfinished.first?.id)
        }
        .background(
            ZStack {
                AurumColor.background
                AmbientGlow(intensity: 0.6)
            }
            .ignoresSafeArea()
        )
    }

    /// The user's chosen aesthetics first, then the rest in catalogue order.
    /// The film looks are left out: the film strip above shows them all.
    private var orderedCollections: [LookCollection] {
        let vibes = app.deps.preferences.vibes
        let chosen = vibes.compactMap { id in app.catalog.collections.first { $0.id == id } }
        let filmID = app.catalog.filmCollectionID
        return (chosen + app.catalog.collections.filter { !vibes.contains($0.id) }).filter { $0.id != filmID }
    }

    private var header: some View {
        HStack {
            Text("Salon").aurumText(.title).accessibilityAddTraits(.isHeader)
            if app.entitlement == .member {
                HStack(spacing: 4) {
                    CrownBadge(size: 16)
                    Text("Member").aurumText(.label, color: AurumColor.accent)
                }
                .padding(.leading, 6)
                .accessibilityElement(children: .combine)
            }
            Spacer()
            let month = MonthStamp(date: Date(), calendar: .current)
            let count = app.prints.filter { MonthStamp(date: $0.record.createdAt, calendar: .current) == month }.count
            if count > 0 {
                Button { app.showVault(.prints) } label: {
                    Text(verbatim: month.name + " · " + printCount(count))
                        .aurumText(.body, color: AurumColor.textSecondary)
                        .frame(minHeight: Size.touch)
                }
                .buttonStyle(.pressable)
            }
        }
        .padding(.horizontal, Spacing.m)
        .padding(.top, Spacing.m)
    }

    /// The first picture: the edit the user left, else their newest print, else the film reel.
    @ViewBuilder
    private func opening(_ unfinished: [UnfinishedWork]) -> some View {
        if let work = unfinished.first {
            ContinueHero(app: app, work: work, height: isRegular ? 480 : 360).padding(.horizontal, Spacing.m)
        } else if let print = app.prints.first {
            LatestPrint(app: app, print: print)
                .frame(maxWidth: RegularLayout.sheetMaxWidth)
                .padding(.horizontal, Spacing.m)
        } else {
            hero
        }
    }

    /// Recent prints, or the rest of the unfinished edits for someone who has not printed yet.
    @ViewBuilder
    private func ownShelf(_ unfinished: [UnfinishedWork]) -> some View {
        // The opening already shows the newest print when nothing is unfinished.
        let recent = unfinished.isEmpty ? app.prints.dropFirst() : app.prints[...]
        if !recent.isEmpty {
            OwnShelf(title: "Recent prints", onVault: { app.showVault(.prints) }) {
                ForEach(recent.prefix(10)) { PrintTile(app: app, print: $0).frame(width: 82) }
            }
        } else if unfinished.count > 1 {
            OwnShelf(title: "Also waiting", onVault: { app.showVault(.drafts) }) {
                ForEach(unfinished.dropFirst().prefix(10)) { work in
                    Button { app.open(work) } label: { DraftTile(work: work) }
                        .buttonStyle(.pressable)
                        .frame(width: 104)
                }
            }
        }
    }

    private var offeredSheet: MonthlySheet? {
        guard let month = MonthlySheet.offered(today: DayStamp(date: Date(), calendar: .current)),
              app.seenMonth.map({ month > $0 }) ?? true else { return nil }
        return MonthlySheet(prints: app.prints.map(\.record), month: month, calendar: .current)
    }

    /// The film looks, running. The featured collection stands in if a
    /// catalogue ever ships without them.
    @ViewBuilder
    private var hero: some View {
        let looks = heroLooks
        if !looks.isEmpty {
            FilmReelHero(looks: looks, gallery: app.gallery, height: isRegular ? 560 : 468) { look in
                app.startCreating(withLook: look.id)
            }
            .padding(.horizontal, Spacing.m)
        }
    }

    private var heroLooks: [LookRecipe] {
        let film = Array(app.catalog.filmLooks.prefix(8))
        return film.isEmpty ? Array(app.catalog.looks(in: app.config.salonHeroCollection).prefix(8)) : film
    }

    /// Video, templates and the camera, next to photo editing.
    private var createRow: some View {
        VStack(alignment: .leading, spacing: Spacing.s) {
            Text("Create").aurumText(.headline).padding(.horizontal, Spacing.m)
            HStack(spacing: Spacing.s) {
                CreateTile(icon: .layers, title: String(localized: "Video"), subtitle: String(localized: "Clips and photos")) {
                    app.startVideo()
                }
                .accessibilityIdentifier("salon.video")
                CreateTile(icon: .sparkle, title: String(localized: "Templates"), subtitle: String(localized: "Cut to the beat")) {
                    app.openTemplates()
                }
                .accessibilityIdentifier("salon.templates")
                CreateTile(icon: .camera, title: String(localized: "Camera"), subtitle: String(localized: "Shoot in a look")) {
                    app.openCamera()
                }
                .accessibilityIdentifier("salon.camera")
            }
            .padding(.horizontal, Spacing.m)
        }
    }

    /// On iPad every create flow sits in one grid that fills the width.
    private var regularCreateGrid: some View {
        VStack(alignment: .leading, spacing: Spacing.s) {
            Text("Create").aurumText(.headline)
            LazyVGrid(columns: [GridItem(.adaptive(minimum: 168), spacing: Spacing.s)], spacing: Spacing.s) {
                CreateTile(icon: .layers, title: String(localized: "Video"), subtitle: String(localized: "Clips and photos")) {
                    app.startVideo()
                }
                .accessibilityIdentifier("salon.video")
                CreateTile(icon: .sparkle, title: String(localized: "Templates"), subtitle: String(localized: "Cut to the beat")) {
                    app.openTemplates()
                }
                .accessibilityIdentifier("salon.templates")
                CreateTile(icon: .camera, title: String(localized: "Camera"), subtitle: String(localized: "Shoot in a look")) {
                    app.openCamera()
                }
                .accessibilityIdentifier("salon.camera")
                CreateTile(icon: .wand, title: String(localized: "Auto Studio"), subtitle: String(localized: "Enhance, retouch, remove")) {
                    app.openAutoStudio()
                }
                .accessibilityIdentifier("salon.autoStudio")
                CreateTile(icon: .threeD, title: String(localized: "3D Motion"), subtitle: String(localized: "Depth for a still")) {
                    app.openDepthMotion()
                }
                .accessibilityIdentifier("salon.depthMotion")
                CreateTile(icon: .compare, title: String(localized: "Collage"), subtitle: String(localized: "Photos, composed")) {
                    app.openCollage()
                }
                .accessibilityIdentifier("salon.collage")
                CreateTile(icon: .crop, title: String(localized: "Carousel"), subtitle: String(localized: "One photo, many panels")) {
                    app.openCarousel()
                }
                .accessibilityIdentifier("salon.carousel")
            }
        }
        .padding(.horizontal, Spacing.m)
    }

    /// One shelf for every collection: the names on top, the chosen one's looks below.
    @ViewBuilder
    private var collectionShelf: some View {
        let collections = orderedCollections
        if let selected = collections.first(where: { $0.id == collectionID }) ?? collections.first {
            let sample = SamplePhoto.at(collections.firstIndex { $0.id == selected.id } ?? 0)
            VStack(alignment: .leading, spacing: Spacing.s) {
                Text("Collections").aurumText(.headline).padding(.horizontal, Spacing.m).accessibilityAddTraits(.isHeader)
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: Spacing.xs) {
                        ForEach(collections) { collection in
                            Chip(Localized.dynamic(collection.name), isSelected: collection.id == selected.id) {
                                withAnimation(Motion.respectingReduceMotion(Motion.velvet)) { collectionID = collection.id }
                            }
                        }
                    }
                    .padding(.horizontal, Spacing.m)
                }
                Text(Localized.dynamic(selected.tagline))
                    .aurumText(.caption, color: AurumColor.textTertiary)
                    .padding(.horizontal, Spacing.m)
                looks(of: selected, sample: sample).id(selected.id).transition(.opacity)
            }
        }
    }

    @ViewBuilder
    private func looks(of collection: LookCollection, sample: SamplePhoto) -> some View {
        if isRegular {
            // On iPad the looks wrap into a grid instead of a long sideways row.
            LazyVGrid(columns: [GridItem(.adaptive(minimum: 76), spacing: Spacing.s)], alignment: .leading, spacing: Spacing.m) {
                ForEach(app.catalog.looks(in: collection.id)) { lookButton($0, sample: sample) }
            }
            .padding(.horizontal, Spacing.m)
            .padding(.vertical, 3)
        } else {
            ScrollView(.horizontal, showsIndicators: false) {
                LazyHStack(spacing: Spacing.s) {
                    ForEach(app.catalog.looks(in: collection.id)) { lookButton($0, sample: sample) }
                }
                .padding(.horizontal, Spacing.m)
                .padding(.vertical, 3)
            }
        }
    }

    private func lookButton(_ look: LookRecipe, sample: SamplePhoto) -> some View {
        Button { app.startCreating(withLook: look.id) } label: {
            SampleLookTile(gallery: app.gallery, sample: sample, look: look)
        }
        .buttonStyle(.pressable)
        .hoverEffect(.lift)
        .accessibilityHint("Pick a photo to edit with this look")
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
                Text(title).aurumText(.headline)
                Text(subtitle).aurumText(.caption, color: AurumColor.textTertiary).lineLimit(2)
            }
            .padding(Spacing.s)
            .frame(maxWidth: .infinity, minHeight: 116, alignment: .topLeading)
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
