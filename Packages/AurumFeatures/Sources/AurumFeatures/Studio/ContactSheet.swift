import SwiftUI
import AurumCore
import AurumDesign

/// Six frames of the person's own photo on a strip of film. Tap one to bring
/// it up large, swipe between them there, and keep the one that is right.
/// Holding a frame shows the photo as it was taken.
struct ContactSheet: View {
    @ObservedObject var model: LookSheetModel
    let lookCount: Int
    let onKeep: (LookRecipe) -> Void
    let onShowAll: () -> Void
    let onClose: () -> Void

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    /// The frame that has been picked up, and whether it is up.
    @State private var openIndex: Int?
    @State private var isUp = false
    @State private var cells: [Int: CGRect] = [:]

    private static let space = "contactSheet"
    /// Room for a frame's name: 30 pt with ordinary text. Large text gets a second line.
    private var caption: CGFloat { isLarge ? min(nameLine, 24) * 2 + 8 : max(30, nameLine + 14) }
    private var isLarge: Bool { nameLine > 19 }
    @ScaledMetric(relativeTo: .footnote) private var nameLine: CGFloat = 16
    private static let gapX: CGFloat = 10
    private static let gapY: CGFloat = 6

    var body: some View {
        ZStack {
            AurumColor.background.ignoresSafeArea()
            sheet
                // Beyond this the words would leave no room for the photos.
                .dynamicTypeSize(...DynamicTypeSize.accessibility1)
                .opacity(isUp ? 0 : 1)
                .accessibilityHidden(openIndex != nil)
            if let index = openIndex, model.looks.indices.contains(index) {
                EnlargedFrame(
                    model: model, index: Binding(get: { index }, set: { openIndex = $0 }),
                    cell: cells[index], isUp: isUp, onKeep: onKeep, onBack: putBack
                )
            }
        }
        .coordinateSpace(name: Self.space)
        .onPreferenceChange(FrameBounds.self) { cells = $0 }
        .onChange(of: model.looks.map(\.id)) { _ in
            openIndex = nil
            isUp = false
        }
    }

    private var sheet: some View {
        VStack(spacing: 0) {
            HStack {
                IconButton(.close, label: String(localized: "Close"), action: onClose)
                    .accessibilityIdentifier("sheet.close")
                Spacer()
                Text("Six frames of this photo").aurumText(.body, color: AurumColor.textSecondary).lineLimit(2).multilineTextAlignment(.center)
                Spacer()
                Button(action: onShowAll) {
                    Text("All \(lookCount)").aurumText(.headline, color: AurumColor.accent).frame(minHeight: Size.touch)
                }
                .buttonStyle(.pressable)
                .accessibilityIdentifier("sheet.all")
            }
            .padding(.horizontal, Spacing.s)
            VStack(alignment: .leading, spacing: 4) {
                Text("Which one is yours?").aurumText(.title).accessibilityAddTraits(.isHeader).aurumEntrance(0)
                Text("Tap to enlarge. Keep the one you like.").aurumText(.body, color: AurumColor.textSecondary).aurumEntrance(1)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.horizontal, Spacing.m)
            .padding(.top, Spacing.xs)
            .padding(.bottom, Spacing.m)
            film
            HStack {
                Text("Hold a frame to see the original").aurumText(.body, color: AurumColor.textSecondary)
                Spacer()
                Button {
                    Haptics.detent()
                    model.deal()
                } label: {
                    Text("Six more").aurumText(.headline, color: AurumColor.accent).frame(minHeight: Size.touch)
                }
                .buttonStyle(.pressable)
                .disabled(model.looks.isEmpty)
                .opacity(model.looks.isEmpty ? 0.4 : 1)
            }
            .padding(.horizontal, Spacing.m)
            .padding(.vertical, Spacing.xs)
        }
    }

    private var film: some View {
        GeometryReader { geo in
            let layout = LookPicks.layout(
                aspect: Double(model.aspect), width: Double(geo.size.width - Spacing.m * 2), height: Double(geo.size.height - 44),
                gapX: Double(Self.gapX), gapY: Double(Self.gapY), caption: Double(caption)
            )
            VStack(spacing: Self.gapY) {
                ForEach(0..<layout.rows, id: \.self) { row in
                    HStack(spacing: Self.gapX) {
                        ForEach(0..<layout.columns, id: \.self) { column in
                            cell(row * layout.columns + column, size: CGSize(width: layout.frameWidth, height: layout.frameHeight))
                        }
                    }
                }
            }
            .frame(width: geo.size.width, height: geo.size.height)
        }
        .background { FilmBase(margin: 14) }
    }

    private func cell(_ index: Int, size: CGSize) -> some View {
        let look = model.looks.indices.contains(index) ? model.looks[index] : nil
        return VStack(spacing: 0) {
            if let look {
                SheetFrame(picture: model.frame(look.id), original: model.original, size: size) { pickUp(index) }
                    .opacity(openIndex == index ? 0 : 1)
                    .background {
                        GeometryReader { g in
                            Color.clear.preference(key: FrameBounds.self, value: [index: g.frame(in: .named(Self.space))])
                        }
                    }
                    .accessibilityLabel(look.tier == .member ? String(localized: "\(look.name), members only") : look.name)
                    .accessibilityIdentifier("sheet.frame.\(index)")
            } else {
                SkeletonBlock(cornerRadius: 3).frame(width: size.width, height: size.height)
            }
            HStack(spacing: 4) {
                if let look {
                    Text(look.name).aurumText(.caption, color: AurumColor.textPrimary).lineLimit(isLarge ? 2 : 1)
                    Spacer(minLength: 0)
                    if look.tier == .member { CrownBadge(size: 16) }
                }
            }
            .frame(width: size.width, height: caption, alignment: .leading)
            .accessibilityHidden(true)
        }
    }

    private func pickUp(_ index: Int) {
        guard openIndex == nil else { return }
        Haptics.detent()
        openIndex = index
        // The enlarged frame is laid out over its cell first, then travels.
        DispatchQueue.main.async {
            withAnimation(reduceMotion ? .easeOut(duration: 0.16) : .timingCurve(0.16, 1, 0.3, 1, duration: 0.62)) { isUp = true }
        }
    }

    private func putBack() {
        let duration = reduceMotion ? 0.14 : 0.46
        withAnimation(.timingCurve(0.22, 1, 0.36, 1, duration: duration)) { isUp = false }
        Task {
            try? await Task.sleep(nanoseconds: UInt64(duration * 1_000_000_000))
            if !isUp { openIndex = nil }
        }
    }
}

/// Where each frame lies on the sheet, so an enlarged one can grow out of its place.
private struct FrameBounds: PreferenceKey {
    static let defaultValue: [Int: CGRect] = [:]
    static func reduce(value: inout [Int: CGRect], nextValue: () -> [Int: CGRect]) {
        value.merge(nextValue()) { $1 }
    }
}

private struct SheetFrame: View {
    let picture: CGImage?
    let original: CGImage?
    let size: CGSize
    let onOpen: () -> Void
    @GestureState private var isHolding = false

    var body: some View {
        ZStack {
            if let picture {
                Image(decorative: isHolding ? original ?? picture : picture, scale: 1)
                    .resizable()
                    .scaledToFill()
                    .transition(.aurumDevelop)
            } else {
                SkeletonBlock(cornerRadius: 3)
            }
        }
        .animation(Motion.settle, value: picture == nil)
        .frame(width: size.width, height: size.height)
        .clipShape(RoundedRectangle(cornerRadius: 3))
        .contentShape(Rectangle())
        .onTapGesture(perform: onOpen)
        .simultaneousGesture(holdToCompare($isHolding))
        .accessibilityElement(children: .ignore)
        .accessibilityAddTraits(.isButton)
        .accessibilityAction(.default, onOpen)
    }
}

/// True from a quarter of a second into a press until the finger lifts.
@MainActor
func holdToCompare(_ state: GestureState<Bool>) -> some Gesture {
    LongPressGesture(minimumDuration: 0.25, maximumDistance: 12)
        .sequenced(before: DragGesture(minimumDistance: 0))
        .updating(state) { value, holding, _ in
            if case .second(true, _) = value { holding = true }
        }
}

/// One frame grown to the width of the screen, with the other five a swipe away.
private struct EnlargedFrame: View {
    @ObservedObject var model: LookSheetModel
    @Binding var index: Int
    /// Where the frame lies on the sheet, in the sheet's coordinates.
    let cell: CGRect?
    let isUp: Bool
    let onKeep: (LookRecipe) -> Void
    let onBack: () -> Void

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var drag: CGFloat = 0
    @GestureState private var isHolding = false

    private var look: LookRecipe { model.looks[index] }

    var body: some View {
        VStack(spacing: 0) {
            HStack {
                IconButton(.back, label: String(localized: "Back to the six frames"), action: onBack)
                Spacer()
                Text(verbatim: "\(index + 1) / \(model.looks.count)").aurumText(.body, color: AurumColor.textSecondary)
                Spacer()
                Color.clear.frame(width: Size.touch, height: Size.touch)
            }
            .padding(.horizontal, Spacing.s)
            .opacity(isUp ? 1 : 0)

            GeometryReader { geo in
                pages(in: geo)
            }
            .padding(.vertical, Spacing.xs)

            VStack(spacing: 4) {
                Text(look.name).aurumText(.title).lineLimit(2).minimumScaleFactor(0.7).multilineTextAlignment(.center).accessibilityAddTraits(.isHeader)
                HStack(spacing: 6) {
                    if look.tier == .member { CrownBadge(size: 16) }
                    Text(look.tier == .member ? String(localized: "Members only") : String(localized: "Swipe to compare"))
                        .aurumText(.caption, color: AurumColor.textSecondary)
                }
                .frame(minHeight: 24)
                Button("Keep this frame") {
                    Haptics.apply()
                    onKeep(look)
                }
                .buttonStyle(GoldButtonStyle())
                .padding(.top, Spacing.xs)
                .accessibilityIdentifier("sheet.keep")
            }
            .padding(.horizontal, Spacing.l)
            .padding(.vertical, Spacing.m)
            .opacity(isUp ? 1 : 0)
        }
        .onAppear { model.enlarge(look.id) }
        .onChange(of: index) { _ in model.enlarge(look.id) }
        .accessibilityAction(.escape, onBack)
    }

    private func pages(in geo: GeometryProxy) -> some View {
        let area = CGRect(origin: .zero, size: geo.size).insetBy(dx: Spacing.m, dy: 0)
        let fitted = StudioCanvas.fittedRect(imageSize: CGSize(width: model.aspect * 1000, height: 1000), in: area)
        let origin = geo.frame(in: .named("contactSheet")).origin
        let start = reduceMotion ? fitted : (cell?.offsetBy(dx: -origin.x, dy: -origin.y) ?? fitted)
        return ZStack {
            ForEach(Array(model.looks.enumerated()), id: \.element.id) { i, look in
                if abs(i - index) <= 1, let picture = isHolding && i == index ? model.original : model.print(look.id) {
                    let rect = i == index && !isUp ? start : fitted
                    Image(decorative: picture, scale: 1)
                        .resizable()
                        .scaledToFill()
                        .frame(width: rect.width, height: rect.height)
                        .clipShape(RoundedRectangle(cornerRadius: 3))
                        .position(x: rect.midX + CGFloat(i - index) * geo.size.width + drag, y: rect.midY)
                        .opacity(i == index ? (reduceMotion && !isUp ? 0 : 1) : (isUp ? 1 : 0))
                }
            }
        }
        .frame(width: geo.size.width, height: geo.size.height)
        .contentShape(Rectangle())
        .onTapGesture(perform: onBack)
        .simultaneousGesture(holdToCompare($isHolding))
        .gesture(swipe(width: geo.size.width))
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(String(localized: "Your photo, with the \(look.name) look"))
        .accessibilityAddTraits(.isImage)
        .accessibilityAdjustableAction { direction in turn(by: direction == .increment ? 1 : -1, width: geo.size.width) }
    }

    private func swipe(width: CGFloat) -> some Gesture {
        DragGesture(minimumDistance: 12)
            .onChanged { value in
                let atEnd = (index == 0 && value.translation.width > 0) || (index == model.looks.count - 1 && value.translation.width < 0)
                drag = value.translation.width * (atEnd ? 0.3 : 1)
            }
            .onEnded { value in
                let thrown = value.predictedEndTranslation.width
                turn(by: thrown < -width / 3 ? 1 : thrown > width / 3 ? -1 : 0, width: width)
            }
    }

    /// Moves to a neighbour. The pages are re-centred on it at once and the
    /// distance left to travel is animated away.
    private func turn(by step: Int, width: CGFloat) {
        let next = min(max(index + step, 0), model.looks.count - 1)
        if next != index {
            drag += CGFloat(next - index) * width
            index = next
            Haptics.detent()
        }
        withAnimation(Motion.respectingReduceMotion(Motion.atelier)) { drag = 0 }
    }
}
