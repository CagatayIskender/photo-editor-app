import SwiftUI
import AurumCore
import AurumDesign

/// The collections as film posters of the person's own photo, one at the front
/// and its neighbours a step behind. A tap opens the collection.
struct CoverShelf: View {
    @ObservedObject var model: StudioViewModel
    let posterHeight: CGFloat
    /// The place of the cover at the front.
    @Binding var front: Int
    /// The collection, and where its poster stood, from the middle of the shelf.
    let onOpen: (String, CGFloat) -> Void

    private static let gap: CGFloat = 10
    private static let space = "covers"

    static func ids(_ catalog: LookCatalog) -> [String] { [CollectionCover.six] + catalog.collections.map(\.id) }

    var body: some View {
        let posterWidth = posterHeight / 1.5
        let step = posterWidth + Self.gap
        let ids = Self.ids(model.catalog)
        GeometryReader { geo in
            let width = geo.size.width
            ScrollViewReader { proxy in
                TickingRow(every: step, snaps: true) {
                    HStack(spacing: Self.gap) {
                        ForEach(Array(ids.enumerated()), id: \.element) { index, id in
                            poster(id, width: posterWidth) { onOpen(id, CGFloat(index - front) * step) }
                                .modifier(Standing(step: step, middle: width / 2, space: Self.space))
                                .frame(width: posterWidth, height: posterHeight)
                                .id(id)
                        }
                    }
                    .padding(.horizontal, max((width - posterWidth) / 2, 0))
                    .background(GeometryReader { row in
                        Color.clear.preference(key: ShelfPlace.self, value: Int((-row.frame(in: .named(Self.space)).minX / step).rounded()))
                    })
                }
                .coordinateSpace(name: Self.space)
                .onPreferenceChange(ShelfPlace.self) { place in
                    let shown = min(max(place, 0), ids.count - 1)
                    if shown != front { front = shown }
                }
                // The collection last open, or the one a new look belongs to, comes to the front.
                .onAppear { proxy.scrollTo(model.selectedCollectionID, anchor: .center) }
                .onChange(of: model.selectedCollectionID) { id in
                    withAnimation(Motion.respectingReduceMotion(Motion.velvet)) { proxy.scrollTo(id, anchor: .center) }
                }
            }
        }
        .frame(height: posterHeight)
        .onAppear { model.developCovers() }
        // Cropping or retouching the photo changes what the covers should show.
        .onChange(of: model.document.crop) { _ in model.developCovers() }
        .onChange(of: model.document.photoTouches) { _ in model.developCovers() }
    }

    private func poster(_ id: String, width: CGFloat, open: @escaping () -> Void) -> some View {
        let collection = model.catalog.collections.first { $0.id == id }
        let worn = model.activeLookRecipe.flatMap { $0.collection == id ? $0 : nil }
        let title = collection.map { Localized.dynamic($0.name) } ?? String(localized: "Six frames")
        let count = collection.map { String(localized: "\(model.catalog.looks(in: $0.id).count) looks") }
        return Button {
            Haptics.detent()
            open()
        } label: {
            CollectionCover(id: id, title: title, credit: worn?.name ?? count ?? String(localized: "For this photo"), isWorn: worn != nil, pictures: pictures(id), width: width)
        }
        .buttonStyle(PressableStyle(scale: 0.97))
        .accessibilityElement(children: .ignore)
        .accessibilityLabel([title, count, worn?.name].compactMap { $0 }.joined(separator: ", "))
        .accessibilityAddTraits(worn != nil ? [.isButton, .isSelected] : .isButton)
        .accessibilityAction { open() }
        .accessibilityIdentifier("cover.\(id)")
    }

    private func pictures(_ id: String) -> [CGImage?] {
        guard id == CollectionCover.six else { return LookCovers.looks(for: id, catalog: model.catalog).map { model.covers[$0.id] } }
        // The very frames chosen for this photo, when there are any.
        if let sheet = model.lookSheet {
            let frames = sheet.looks.compactMap { sheet.frame($0.id) }
            if frames.count == 6 { return frames }
        }
        return LookCovers.sixLooks(catalog: model.catalog).map { model.covers[$0.id] }
    }
}

/// A poster's place on the shelf: full size at the front, smaller and dimmer to the sides.
private struct Standing: ViewModifier {
    let step: CGFloat
    let middle: CGFloat
    let space: String
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    func body(content: Content) -> some View {
        GeometryReader { geo in
            let away: CGFloat = (geo.frame(in: .named(space)).midX - middle) / step
            let back: CGFloat = min(abs(away), 1)
            let scale: CGFloat = 1 - 0.09 * back
            let dim = 1 - 0.28 * Double(back)
            // Those behind close up, so the gaps stay even.
            let closer: CGFloat = min(max(away, -1), 1) * geo.size.width * 0.045
            content
                .scaleEffect(reduceMotion ? 1 : scale)
                .offset(x: reduceMotion ? 0 : -closer)
                .opacity(dim)
        }
    }
}

private struct ShelfPlace: PreferenceKey {
    static let defaultValue = 0
    static func reduce(value: inout Int, nextValue: () -> Int) { value = nextValue() }
}

/// Slides a look out from under its cover to its own place in the row.
struct Dealt: ViewModifier {
    let isDealt: Bool
    let from: CGFloat

    func body(content: Content) -> some View {
        content
            .offset(x: isDealt ? 0 : from)
            .opacity(isDealt ? 1 : 0)
    }
}
