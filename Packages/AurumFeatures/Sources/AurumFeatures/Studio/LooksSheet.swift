import SwiftUI
import AurumCore
import AurumDesign

extension StudioViewModel {
    /// A slider binding. Pair it with `sliderEditing` so a drag is one undo step.
    func binding(_ get: @escaping () -> Double, _ set: @escaping (Double) -> Void) -> Binding<Double> {
        Binding(get: get, set: set)
    }

    func sliderEditing(_ isEditing: Bool) {
        if isEditing { beginInteraction() } else { endInteraction() }
    }
}

/// The collections as covers of the user's own photo; behind each, a strip of
/// its looks and the intensity of the chosen one. Member looks can be tried
/// freely; they carry a crown, and membership is only asked for at export.
struct LooksSheet: View {
    @ObservedObject var model: StudioViewModel
    @State private var isSearching = false
    /// The collections give their row to what the look is made of, so the photo keeps its size.
    @State private var wantsRefine = false
    @State private var control = LookControl.intensity
    @State private var isNamingPreset = false
    @State private var presetName = ""
    @State private var savedPreset: Preset?
    /// How tall a look's name is, which grows with the text size.
    @ScaledMetric(relativeTo: .caption2) private var nameLine: CGFloat = 13

    /// The place of the cover at the front of the shelf.
    @State private var front = 1
    /// False for the moment in which an opened collection's looks still lie under its cover.
    @State private var isDealt = true
    @State private var dealtFrom: CGFloat = 0

    private enum Level { case covers, looks, search, refine }

    private var level: Level {
        if isSearching { return .search }
        if !model.isCollectionOpen { return .covers }
        return isRefining ? .refine : .looks
    }

    private static let gap: CGFloat = 4

    var body: some View {
        VStack(alignment: .leading, spacing: Self.gap) {
            // One lies over the other while they change, so the photo above holds still.
            ZStack {
                switch level {
                case .covers: coversBar.transition(.opacity)
                case .looks: collectionBar.transition(.opacity)
                case .search: searchBar.transition(.opacity)
                case .refine: if let look = model.activeLook { refineBar(look).transition(.opacity) }
                }
            }
            ZStack(alignment: .top) {
                if level == .covers {
                    // The covers stand where the looks and the dial will be.
                    CoverShelf(model: model, posterHeight: stripHeight + Self.gap + DialMetrics.height - 16, front: $front) { id, from in
                        if id == CollectionCover.six {
                            withAnimation(Motion.velvet) { model.showLookSheet() }
                        } else {
                            open(id, from: from)
                        }
                    }
                    .padding(.top, 4)
                    .padding(.bottom, 12)
                    .transition(.opacity)
                } else {
                    VStack(alignment: .leading, spacing: Self.gap) {
                        thumbnails
                        if let look = model.activeLook {
                            dial(look)
                        } else if !isSearching {
                            tagline
                        }
                    }
                    .transition(.opacity)
                }
            }
        }
        .animation(Motion.respectingReduceMotion(Motion.velvet), value: level)
        // A look that comes from another collection brings its collection along:
        // swiping, undo and the six frames can do that. Opening a collection only to look around must not.
        .onChange(of: model.activeLook?.lookID) { _ in
            guard let look = model.activeLookRecipe, !model.collectionLooks.contains(where: { $0.id == look.id }) else { return }
            model.selectedCollectionID = look.collection
        }
        .onDisappear { model.lookQuery = "" }
        .alert("Save preset", isPresented: $isNamingPreset) {
            TextField("Name", text: $presetName)
            Button("Cancel", role: .cancel) {}
            Button("Save") {
                Task { savedPreset = await model.saveAsPreset(named: presetName.isEmpty ? String(localized: "My preset") : presetName) }
            }
        } message: {
            Text("Saves this edit's looks and adjustments so you can use them on any photo.")
        }
    }

    // MARK: Covers, collections and search

    private func open(_ id: String, from: CGFloat) {
        dealtFrom = from
        isDealt = UIAccessibility.isReduceMotionEnabled
        model.openCollection(id)
        guard !isDealt else { return }
        // Once the looks lie under their cover.
        DispatchQueue.main.async {
            withAnimation(Motion.settle) { isDealt = true }
        }
    }

    private var searchButton: some View {
        IconButton(.search, label: String(localized: "Search looks")) {
            model.lookQuery = ""
            isSearching = true
        }
    }

    /// What the cover at the front is about, between search and the saved looks.
    private var coversBar: some View {
        let ids = CoverShelf.ids(model.catalog)
        let id = ids.indices.contains(front) ? ids[front] : nil
        let line = model.catalog.collections.first { $0.id == id }.map { Localized.dynamic($0.tagline) } ?? String(localized: "Six looks picked to suit this photo.")
        return HStack(spacing: 0) {
            searchButton
            ZStack {
                Text(line)
                    .aurumText(.caption, color: AurumColor.textSecondary)
                    .multilineTextAlignment(.center)
                    .lineLimit(2)
                    .minimumScaleFactor(0.8)
                    .id(line)
                    .transition(.opacity)
            }
            .frame(maxWidth: .infinity)
            .animation(Motion.respectingReduceMotion(Motion.velvet), value: line)
            IconButton(.heart, label: String(localized: "Saved")) { open(StudioViewModel.favouritesID, from: 0) }
        }
        .padding(.horizontal, Spacing.xs)
    }

    private var collection: LookCollection? { model.catalog.collections.first { $0.id == model.selectedCollectionID } }

    /// The open collection. Its whole name leads back to the covers, not only the arrow.
    private var collectionBar: some View {
        HStack(spacing: 0) {
            Button {
                Haptics.detent()
                model.closeCollection()
            } label: {
                HStack(spacing: 0) {
                    IconView(.back, size: 20).frame(width: Size.touch, height: Size.touch)
                    Text(collection.map { Localized.dynamic($0.name) } ?? String(localized: "Saved"))
                        .aurumText(.editorial)
                        .lineLimit(1)
                        .minimumScaleFactor(0.7)
                    Spacer(minLength: 0)
                }
                .foregroundColor(AurumColor.textPrimary)
                .contentShape(Rectangle())
            }
            .buttonStyle(.pressable)
            .accessibilityHint("All collections")
            searchButton
        }
        .padding(.horizontal, Spacing.xs)
    }

    private var searchBar: some View {
        HStack(spacing: Spacing.xs) {
            IconButton(.close, label: String(localized: "Close search")) {
                isSearching = false
                model.lookQuery = ""
            }
            TextField("Warm, film, noir…", text: $model.lookQuery)
                .textInputAutocapitalization(.never)
                .disableAutocorrection(true)
                .font(AurumTextStyle.body.font)
                .foregroundColor(AurumColor.textPrimary)
                .padding(.horizontal, Spacing.s)
                .padding(.vertical, 6)
                .frame(minHeight: 36)
                .background(Capsule().fill(AurumColor.surfaceRaised))
                .padding(.trailing, Spacing.m)
        }
        .padding(.leading, Spacing.xs)
    }

    /// Until a look is on there is nothing to turn. The dial's room is kept,
    /// so that choosing one doesn't move the photo.
    private var tagline: some View {
        Text(collection.map { Localized.dynamic($0.tagline) } ?? "")
            .aurumText(.body, color: AurumColor.textSecondary)
            .multilineTextAlignment(.center)
            .lineLimit(3)
            .padding(.horizontal, Spacing.l)
            .frame(maxWidth: .infinity)
            .frame(height: DialMetrics.height)
    }

    /// The looks in the strip. Searching starts from all of them.
    private var looks: [LookRecipe] {
        isSearching && model.lookQuery.trimmingCharacters(in: .whitespaces).isEmpty ? model.catalog.looks : model.visibleLooks
    }

    /// The film collection is laid out on a strip of film.
    private var showsFilm: Bool {
        !isSearching && model.selectedCollectionID == model.catalog.filmCollectionID
    }

    private var isShowingResults: Bool { isSearching }

    private var isSavedEmpty: Bool {
        !isShowingResults && model.selectedCollectionID == StudioViewModel.favouritesID && looks.isEmpty
    }

    private var isShort: Bool { UIScreen.main.bounds.height < 700 }

    /// A little upright; low on a short screen. Big enough to tell looks apart,
    /// and no bigger: the room is the photo's. Search results are wide enough for their line.
    private var frame: CGSize {
        if isShowingResults { return CGSize(width: 112, height: 76) }
        return isShort ? CGSize(width: 84, height: 64) : CGSize(width: 84, height: 92)
    }

    /// Room above and below the frames for the holes in the film.
    private var edge: CGFloat { isShort ? 9 : 15 }

    /// As tall with film as without, so the photo above holds still between collections.
    private var stripHeight: CGFloat {
        let name = nameLine + 4
        return edge + frame.height + 4 + (isShowingResults ? 4 * name + 8 : name) + edge
    }

    private var thumbnails: some View {
        ScrollViewReader { proxy in
            TickingRow(every: frame.width + Spacing.s) {
                LazyHStack(spacing: Spacing.s) {
                    ForEach(Array(looks.enumerated()), id: \.element.id) { index, look in
                        Button { model.selectLook(look.id); Haptics.apply() } label: {
                            LookThumbnail(
                                name: look.name,
                                image: model.thumbnails[look.id].map { Image(decorative: $0, scale: 1) },
                                swatch: look.swatch.map(Color.init(hex:)),
                                isSelected: model.activeLook?.lookID == look.id,
                                isPremium: look.tier == .member,
                                isFavourite: model.favouriteLookIDs.contains(look.id),
                                size: frame,
                                nameSpacing: 4,
                                nameColor: showsFilm ? AurumDesign.FilmStock.edgePrint : nil,
                                line: isShowingResults ? look.line.map(Localized.dynamic) : nil
                            )
                        }
                        .buttonStyle(.pressable)
                        .modifier(Dealt(isDealt: isDealt, from: distanceToCover(of: index)))
                        .id(look.id)
                        .onAppear { model.requestThumbnail(for: look.id) }
                        .contextMenu {
                            Button { model.toggleFavourite(look.id) } label: {
                                Label(model.favouriteLookIDs.contains(look.id) ? String(localized: "Remove from Saved") : String(localized: "Save look"), systemImage: "heart")
                            }
                        }
                        .accessibilityAction(named: model.favouriteLookIDs.contains(look.id) ? String(localized: "Remove from Saved") : String(localized: "Save look")) {
                            model.toggleFavourite(look.id)
                        }
                    }
                    if let next { nextTile(next) }
                }
                .padding(.horizontal, Spacing.m)
                .padding(.vertical, edge)
                .frame(height: stripHeight, alignment: .top)
                .background {
                    if showsFilm {
                        FilmBase(margin: isShort ? 8 : 11).transition(.opacity)
                    }
                }
            }
            .frame(height: stripHeight)
            .overlay(alignment: .leading) {
                if isSavedEmpty {
                    HStack(spacing: Spacing.xs) {
                        IconView(.heart, size: 22).foregroundColor(AurumColor.accent)
                        Text("Tap the heart on a look you like").aurumText(.body, color: AurumColor.textSecondary)
                    }
                    .padding(.horizontal, Spacing.m)
                    .transition(.opacity)
                }
            }
            .animation(Motion.respectingReduceMotion(Motion.atelier), value: model.selectedCollectionID)
            .onAppear { proxy.scrollTo(restingLook, anchor: .center) }
            .onChange(of: model.selectedCollectionID) { _ in proxy.scrollTo(restingLook, anchor: .center) }
            .onChange(of: model.activeLook?.lookID) { id in
                guard let id else { return }
                withAnimation(Motion.respectingReduceMotion(Motion.velvet)) { proxy.scrollTo(id, anchor: .center) }
            }
        }
    }

    /// The look a collection opens at: the one the photo wears, or the first.
    private var restingLook: String? {
        looks.first { $0.id == model.activeLook?.lookID }?.id ?? looks.first?.id
    }

    /// How far a look lies from the cover it is dealt from, once the row rests at `restingLook`.
    private func distanceToCover(of index: Int) -> CGFloat {
        let half = UIScreen.main.bounds.width / 2
        func middle(_ i: Int) -> CGFloat { Spacing.m + CGFloat(i) * (frame.width + Spacing.s) + frame.width / 2 }
        let scrolled = max(middle(looks.firstIndex { $0.id == restingLook } ?? 0) - half, 0)
        return half + dealtFrom - (middle(index) - scrolled)
    }

    /// The next collection waits at the end of this one.
    private var next: LookCollection? {
        guard !isSearching, let index = model.catalog.collections.firstIndex(where: { $0.id == model.selectedCollectionID }) else { return nil }
        return model.catalog.collections.dropFirst(index + 1).first
    }

    private func nextTile(_ next: LookCollection) -> some View {
        let cover = LookCovers.looks(for: next.id, catalog: model.catalog).first
        return Button {
            Haptics.detent()
            open(next.id, from: UIScreen.main.bounds.width / 2)
        } label: {
            LookThumbnail(
                name: Localized.dynamic(next.name),
                image: cover.flatMap { model.covers[$0.id] }.map { Image(decorative: $0, scale: 1) },
                swatch: (cover?.swatch ?? []).map(Color.init(hex:)),
                isSelected: false,
                isPremium: false,
                size: frame,
                nameSpacing: 4,
                nameColor: showsFilm ? AurumDesign.FilmStock.edgePrint : nil
            )
            .overlay(alignment: .top) {
                RoundedRectangle(cornerRadius: 12).fill(Color.black.opacity(0.45))
                    .frame(width: frame.width, height: frame.height)
                    .overlay(IconView(.back, size: 22).foregroundColor(.white).rotationEffect(.degrees(180)))
            }
        }
        .buttonStyle(.pressable)
        .padding(.leading, Spacing.xs)
    }

    // MARK: Intensity and refine

    /// What the dial turns: how strong the look is, or one of the things it is made of.
    enum LookControl: String, CaseIterable {
        case intensity, grain, fade, vignette, lightLeak, halation, dust

        var name: String {
            switch self {
            case .intensity: return String(localized: "Intensity")
            case .grain: return String(localized: "Grain")
            case .fade: return String(localized: "Fade")
            case .vignette: return String(localized: "Vignette")
            case .lightLeak: return String(localized: "Light leak")
            case .halation: return String(localized: "Halation")
            case .dust: return String(localized: "Dust")
            }
        }

        var isFilmOnly: Bool { self == .halation || self == .dust }

        var refineKey: WritableKeyPath<RefineOverrides, Double?>? {
            switch self {
            case .intensity: return nil
            case .grain: return \.grain
            case .fade: return \.fade
            case .vignette: return \.vignette
            case .lightLeak: return \.lightLeak
            case .halation: return \.halation
            case .dust: return \.dust
            }
        }

        /// The look's own amount, before anything was refined.
        func recipeValue(in look: LookRecipe?) -> Double {
            guard let params = look?.params else { return 0 }
            switch self {
            case .intensity: return 1
            case .grain: return params.grain
            case .fade: return params.fade
            case .vignette: return params.vignette
            case .lightLeak: return params.lightLeak
            case .halation: return params.film?.halation ?? 0
            case .dust: return params.film?.dust ?? 0
            }
        }
    }

    private var controls: [LookControl] {
        let isFilm = model.activeLookRecipe?.params.film != nil
        return LookControl.allCases.filter { isFilm || !$0.isFilmOnly }
    }

    private var isRefining: Bool { wantsRefine && model.activeLookRecipe != nil }

    private var shownControl: LookControl { isRefining && controls.contains(control) ? control : .intensity }

    private func isChanged(_ control: LookControl, in look: LookApplication) -> Bool {
        control.refineKey.map { look.refine[keyPath: $0] != nil } ?? false
    }

    /// What the look is made of, by name, with the way back to the collections.
    private func refineBar(_ look: LookApplication) -> some View {
        HStack(spacing: 0) {
            Button {
                wantsRefine = false
                Haptics.detent()
            } label: {
                IconView(.back, size: 20).foregroundColor(AurumColor.textPrimary).reachable()
            }
            .buttonStyle(.plain)
            .accessibilityLabel(String(localized: "Back to the looks"))
            ControlNames(
                items: controls.map { ControlNames.Item(id: $0, name: $0.name, isChanged: isChanged($0, in: look)) },
                selection: $control
            )
            presetMenu
        }
        .padding(.horizontal, Spacing.xs)
    }

    private func dial(_ look: LookApplication) -> some View {
        let shown = shownControl
        // How strong the look is needs no word but its name.
        let title = isRefining ? shown.name : model.activeLookRecipe?.name ?? shown.name
        let saveButton = model.activeLookRecipe.map { recipe in
            AnyView(SaveLookButton(look: recipe, isSaved: model.favouriteLookIDs.contains(recipe.id)) { model.toggleFavourite(recipe.id) })
        }
        return FilmDial(
            shown.name,
            value: model.binding({ value(of: shown) }, { set($0, for: shown) }),
            in: 0...1,
            title: title,
            leading: saveButton,
            onEditingChanged: model.sliderEditing
        ) {
            refineButton(hasChanges: controls.contains { isChanged($0, in: look) })
        }
        .id(shown)
    }

    /// Opens what the look is made of. A dot says that something in there has been changed.
    private func refineButton(hasChanges: Bool) -> some View {
        Button {
            wantsRefine.toggle()
            Haptics.detent()
        } label: {
            IconView(.adjust, size: 20)
                .foregroundColor(isRefining ? AurumColor.accent : AurumColor.textPrimary)
                .frame(width: Size.touch, height: Size.touch)
                .overlay(alignment: .top) {
                    if hasChanges { Circle().fill(AurumColor.accent).frame(width: 4, height: 4).padding(.top, 4) }
                }
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(String(localized: "Refine"))
        .accessibilityValue(hasChanges ? String(localized: "Changed") : "")
        .accessibilityAddTraits(isRefining ? .isSelected : [])
    }

    private func value(of control: LookControl) -> Double {
        guard let look = model.activeLook else { return 0 }
        guard let key = control.refineKey else { return look.intensity }
        return look.refine[keyPath: key] ?? control.recipeValue(in: model.activeLookRecipe)
    }

    private func set(_ value: Double, for control: LookControl) {
        guard let key = control.refineKey else { return model.setLookIntensity(value) }
        var refine = model.activeLook?.refine ?? RefineOverrides()
        refine[keyPath: key] = value
        model.setRefine(refine)
    }

    private var presetMenu: some View {
        Menu {
            Button("Save as preset") {
                presetName = model.activeLookRecipe?.name ?? ""
                isNamingPreset = true
            }
            if let savedPreset, let url = model.shareLink(for: savedPreset) {
                ShareLink("Share “\(savedPreset.name)”", item: url)
            }
        } label: {
            IconView(.bookmark, size: 20).foregroundColor(AurumColor.textSecondary).frame(width: Size.touch, height: Size.touch)
        }
        .accessibilityLabel("Preset options")
    }
}

/// The heart that keeps the look on the photo.
private struct SaveLookButton: View {
    let look: LookRecipe
    let isSaved: Bool
    let onToggle: () -> Void
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var beat: CGFloat = 1

    var body: some View {
        Button {
            onToggle()
            Haptics.detent()
            guard !isSaved, !reduceMotion else { return }
            beat = 0.7
            withAnimation(.spring(response: 0.36, dampingFraction: 0.45)) { beat = 1 }
        } label: {
            IconView(.heart, size: 22, isFilled: isSaved)
                .foregroundColor(isSaved ? AurumColor.accent : AurumColor.textPrimary)
                .scaleEffect(beat)
                .frame(width: Size.touch, height: Size.touch)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(look.name)
        .accessibilityHint(isSaved ? Text("Remove from Saved") : Text("Save look"))
        .accessibilityAddTraits(isSaved ? .isSelected : [])
    }
}

/// What the dial below turns: a row of names with the chosen one in gold and
/// a dot over each that has been changed.
struct ControlNames<ID: Hashable>: View {
    struct Item: Identifiable {
        let id: ID
        let name: String
        let isChanged: Bool
        /// Set before the name, where a group begins.
        var heading: String?
        /// False dims the name, which then can't be chosen.
        var isEnabled = true
        /// Drawn before a name that opens something of its own instead of being chosen.
        var icon: AurumIcon?
    }

    let items: [Item]
    @Binding var selection: ID

    var body: some View {
        ScrollViewReader { proxy in
            TickingRow {
                HStack(spacing: 0) {
                    ForEach(items) { item in
                        if let heading = item.heading {
                            Text(heading).aurumText(.label, color: AurumColor.textTertiary)
                                .padding(.leading, Spacing.xs)
                                .opacity(item.isEnabled ? 1 : 0.4)
                                .accessibilityAddTraits(.isHeader)
                        }
                        Button {
                            guard item.id != selection else { return }
                            selection = item.id
                            Haptics.detent()
                        } label: {
                            HStack(spacing: 6) {
                                if let icon = item.icon { IconView(icon, size: 16).foregroundColor(AurumColor.textPrimary) }
                                Text(item.name)
                                    .aurumText(.caption, color: item.id == selection ? AurumColor.accent : item.icon != nil ? AurumColor.textPrimary : AurumColor.textSecondary)
                            }
                            .padding(.horizontal, 10)
                            .frame(minHeight: Size.touch)
                            .overlay(alignment: .top) {
                                if item.isChanged {
                                    Circle().fill(AurumColor.accent).frame(width: 4, height: 4).padding(.top, 5)
                                        .accessibilityHidden(true)
                                }
                            }
                            .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                        .disabled(!item.isEnabled)
                        .opacity(item.isEnabled ? 1 : 0.4)
                        .id(item.id)
                        .accessibilityAddTraits(item.id == selection ? .isSelected : [])
                        .accessibilityValue(item.isChanged ? String(localized: "Changed") : "")
                    }
                }
                .padding(.horizontal, Spacing.xs)
            }
            .onChange(of: selection) { id in
                withAnimation(Motion.respectingReduceMotion(Motion.velvet)) { proxy.scrollTo(id, anchor: .center) }
            }
        }
    }
}
