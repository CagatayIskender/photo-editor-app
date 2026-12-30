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

/// Collections, a strip of live thumbnails rendered from the user's own
/// photo, and the intensity of the chosen look. Member looks can be tried
/// freely; they carry a crown, and membership is only asked for at export.
struct LooksSheet: View {
    @ObservedObject var model: StudioViewModel
    @State private var isSearching = false
    @State private var control = LookControl.intensity
    @State private var isNamingPreset = false
    @State private var presetName = ""
    @State private var savedPreset: Preset?
    /// How tall a look's name is, which grows with the text size.
    @ScaledMetric(relativeTo: .caption2) private var nameLine: CGFloat = 13

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.s) {
            collectionBar
            thumbnails
            if let look = model.activeLook {
                dial(look)
            }
        }
        .padding(.bottom, Spacing.s)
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

    // MARK: Collections and search

    private var collectionBar: some View {
        HStack(spacing: Spacing.xs) {
            Button {
                isSearching.toggle()
                if !isSearching { model.lookQuery = "" }
            } label: {
                IconView(isSearching ? .close : .search, size: 20)
                    .foregroundColor(AurumColor.textSecondary)
                    .reachable()
            }
            .buttonStyle(.plain)
            .accessibilityLabel(isSearching ? String(localized: "Close search") : String(localized: "Search looks"))

            if isSearching {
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
            } else {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: Spacing.xs) {
                        Chip(String(localized: "Six frames"), isSelected: false, leadingIcon: .layers) {
                            Haptics.detent()
                            withAnimation(Motion.velvet) { model.showLookSheet() }
                        }
                        Chip(String(localized: "Saved"), isSelected: model.selectedCollectionID == StudioViewModel.favouritesID) {
                            withAnimation(Motion.respectingReduceMotion(Motion.atelier)) {
                                model.selectedCollectionID = StudioViewModel.favouritesID
                            }
                            Haptics.detent()
                        }
                        ForEach(model.catalog.collections) { collection in
                            Chip(Localized.dynamic(collection.name), isSelected: model.selectedCollectionID == collection.id, leadingIcon: collection.id == model.catalog.filmCollectionID ? .film : nil) {
                                withAnimation(Motion.respectingReduceMotion(Motion.atelier)) {
                                    model.selectedCollectionID = collection.id
                                }
                                Haptics.detent()
                            }
                        }
                    }
                    .padding(.trailing, Spacing.m)
                }
            }
        }
        .padding(.leading, Spacing.xs)
    }

    /// The film collection is laid out on a strip of film.
    private var showsFilm: Bool {
        model.lookQuery.isEmpty && model.selectedCollectionID == model.catalog.filmCollectionID
    }

    private var isShowingResults: Bool { !model.lookQuery.trimmingCharacters(in: .whitespaces).isEmpty }

    private var isSavedEmpty: Bool {
        !isShowingResults && model.selectedCollectionID == StudioViewModel.favouritesID && model.visibleLooks.isEmpty
    }

    /// Upright like a frame of film; square on a short screen, where the photo
    /// and the dial need the room. Search results are wide enough for their line.
    private var frame: CGSize {
        if isShowingResults { return CGSize(width: 112, height: 76) }
        return UIScreen.main.bounds.height < 700 ? CGSize(width: 76, height: 76) : CGSize(width: 84, height: 112)
    }

    /// As tall with film as without, so the photo above holds still between collections.
    private var stripHeight: CGFloat {
        let name = nameLine + 4
        return 15 + frame.height + 4 + (isShowingResults ? 4 * name + 8 : name) + 15
    }

    private var thumbnails: some View {
        ScrollViewReader { proxy in
            ScrollView(.horizontal, showsIndicators: false) {
                LazyHStack(spacing: Spacing.s) {
                    ForEach(Array(model.visibleLooks.enumerated()), id: \.element.id) { index, look in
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
                        .aurumEntrance(index, distance: 10)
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
                }
                .padding(.horizontal, Spacing.m)
                .padding(.vertical, 15)
                .frame(height: stripHeight, alignment: .top)
                .background {
                    if showsFilm {
                        FilmBase(margin: 11).transition(.opacity)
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
            .onChange(of: model.activeLook?.lookID) { id in
                guard let id else { return }
                withAnimation(Motion.respectingReduceMotion(Motion.velvet)) { proxy.scrollTo(id, anchor: .center) }
            }
        }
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

    private func dial(_ look: LookApplication) -> some View {
        let shown = controls.contains(control) ? control : .intensity
        return VStack(spacing: 0) {
            HStack(spacing: 0) {
                if let recipe = model.activeLookRecipe {
                    SaveLookButton(look: recipe, isSaved: model.favouriteLookIDs.contains(recipe.id)) { model.toggleFavourite(recipe.id) }
                    Rectangle().fill(AurumColor.hairline).frame(width: 1, height: 16).accessibilityHidden(true)
                }
                ControlNames(
                    items: controls.map { c in
                        ControlNames.Item(id: c, name: c.name, isChanged: c.refineKey.map { look.refine[keyPath: $0] != nil } ?? false)
                    },
                    selection: $control
                )
            }
            FilmDial(
                shown.name,
                value: model.binding({ value(of: shown) }, { set($0, for: shown) }),
                in: 0...1,
                onEditingChanged: model.sliderEditing
            ) {
                presetMenu
            }
            .id(shown)
        }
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

/// The look on the photo by name, and the heart that keeps it.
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
            HStack(spacing: Spacing.xs) {
                IconView(.heart, size: 22, isFilled: isSaved)
                    .foregroundColor(isSaved ? AurumColor.accent : AurumColor.textPrimary)
                    .scaleEffect(beat)
                Text(look.name).aurumText(.caption, color: AurumColor.textPrimary).lineLimit(1).frame(maxWidth: 112, alignment: .leading).fixedSize(horizontal: true, vertical: false)
            }
            .padding(.leading, Spacing.m)
            .padding(.trailing, Spacing.s)
            .frame(minHeight: Size.touch)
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
            ScrollView(.horizontal, showsIndicators: false) {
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
