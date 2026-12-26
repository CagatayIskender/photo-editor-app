import SwiftUI
import AurumCore
import AurumDesign
import AurumRender

/// The collage editor: a layout picker, the canvas (tap to select or swap,
/// drag and pinch to frame), and spacing, corners and background below.
struct CollageView: View {
    @ObservedObject var app: AppModel
    @ObservedObject var model: CollageViewModel
    @State private var picker: PickerRequest?
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass
    @Environment(\.scenePhase) private var scenePhase

    private var isRegular: Bool { horizontalSizeClass == .regular }

    /// What the media picker is filling.
    enum PickerRequest: Identifiable {
        case fill
        case replace(Int)
        var id: String {
            switch self {
            case .fill: return "fill"
            case .replace(let i): return "replace-\(i)"
            }
        }
    }

    var body: some View {
        VStack(spacing: 0) {
            AtelierHeader(title: String(localized: "Collage"), onClose: { app.closeFlow() }) {
                Button("Save") {
                    Task {
                        await model.export()
                        if model.phase == .saved { Haptics.success() }
                    }
                }
                .buttonStyle(GoldButtonStyle(compact: true))
                .disabled(!model.canExport)
                .accessibilityIdentifier("collage.export")
            }
            if isRegular {
                // iPad: the collage in the centre, its controls in a trailing inspector.
                HStack(spacing: 0) {
                    VStack(spacing: 0) {
                        CollageCanvas(model: model, onEmptyCell: { picker = .fill })
                            .frame(maxWidth: .infinity, maxHeight: .infinity)
                            .padding(Spacing.l)
                        statusLine
                    }
                    InspectorColumn(title: String(localized: "Layout")) {
                        controlsContent
                            .padding(.horizontal, Spacing.m)
                    }
                }
            } else {
                CollageCanvas(model: model, onEmptyCell: { picker = .fill })
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .padding(Spacing.m)
                statusLine
                controls
            }
        }
        .background(
            ZStack {
                AurumColor.background
                AmbientGlow(intensity: 0.4)
            }
            .ignoresSafeArea()
        )
        .preferredColorScheme(.dark)
        .sheet(item: $picker) { request in
            switch request {
            case .fill:
                MediaPickerView(app: app, required: max(1, model.emptyCellCount), accepts: .photos, title: String(localized: "Choose photos")) { picked in
                    picker = nil
                    model.add(picked)
                } onCancel: { picker = nil }
            case .replace(let index):
                MediaPickerView(app: app, required: 1, accepts: .photos, title: String(localized: "Choose a photo")) { picked in
                    picker = nil
                    model.replace(cell: index, with: picked)
                } onCancel: { picker = nil }
            }
        }
        .sheet(isPresented: $model.isPaywallPresented) {
            PaywallView(app: app, trigger: "collage") {
                model.isPaywallPresented = false
            }
        }
        // The system may end the app any time after it leaves the screen.
        .onChange(of: scenePhase) { phase in
            if phase == .background { model.keeper.keep(withPicture: true) }
        }
        .onAppear { if model.project.filledCount == 0 { picker = .fill } }
    }

    @ViewBuilder
    private var statusLine: some View {
        Group {
            switch model.phase {
            case .exporting:
                HStack(spacing: Spacing.s) {
                    GoldProgressRing(progress: nil, size: 22)
                    Text("Finishing your collage…").aurumText(.caption, color: AurumColor.textSecondary)
                }
                .transition(.aurumRise)
            case .saved:
                HStack(spacing: Spacing.xs) {
                    DrawnCheckmark(size: 20)
                    Text("Saved to Photos").aurumText(.caption, color: AurumColor.accent)
                }
                .transition(.aurumPop)
            case .failed(let message):
                Text(message).aurumText(.caption, color: AurumColor.textSecondary)
            case .editing:
                if let selected = model.selectedCell {
                    HStack(spacing: Spacing.s) {
                        Text("Tap another photo to swap, or drag and pinch to frame.")
                            .aurumText(.caption, color: AurumColor.textTertiary)
                        Spacer()
                        Button("Replace") { picker = .replace(selected) }.buttonStyle(TextActionButtonStyle())
                        Button("Remove") { model.clear(cell: selected) }.buttonStyle(TextActionButtonStyle())
                    }
                } else if case .requiresMembership = model.decision {
                    HStack(spacing: Spacing.xs) {
                        CrownBadge(size: 14)
                        Text("A member layout. Membership is asked for when you save.")
                            .aurumText(.caption, color: AurumColor.textTertiary)
                        addButton
                    }
                } else {
                    HStack(spacing: Spacing.s) {
                        Text("Tap a photo to select it.").aurumText(.caption, color: AurumColor.textTertiary)
                        addButton
                    }
                }
            }
        }
        .padding(.horizontal, Spacing.m)
        .frame(minHeight: Size.touch)
        .animation(Motion.respectingReduceMotion(Motion.atelier), value: model.phase)
        .animation(Motion.respectingReduceMotion(Motion.atelier), value: model.selectedCell)
    }

    @ViewBuilder
    private var addButton: some View {
        if model.emptyCellCount > 0 {
            Spacer(minLength: 0)
            Button("Add photos") { picker = .fill }.buttonStyle(TextActionButtonStyle())
        }
    }

    private var controls: some View {
        controlsContent
            .padding(Spacing.m)
            .background(
                AurumColor.surface
                    .overlay(alignment: .top) { Rectangle().fill(AurumColor.goldHairline).frame(height: 0.5) }
                    .ignoresSafeArea(edges: .bottom)
            )
    }

    /// A sideways strip of layouts on a phone; a grid that fills the inspector on iPad.
    @ViewBuilder
    private var layoutPicker: some View {
        if isRegular {
            LazyVGrid(columns: [GridItem(.adaptive(minimum: 92), spacing: Spacing.xs)], alignment: .leading, spacing: Spacing.xs) {
                layoutButtons
            }
        } else {
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: Spacing.s) {
                    layoutButtons
                }
                .padding(.vertical, 2)
            }
        }
    }

    private var layoutButtons: some View {
        ForEach(model.layouts) { layout in
            Button { model.setLayout(layout); Haptics.detent() } label: {
                CollageLayoutThumbnail(layout: layout, isSelected: model.project.layout.id == layout.id)
            }
            .buttonStyle(.pressable)
            .hoverEffect(.highlight)
            .accessibilityLabel(String(localized: "\(Localized.dynamic(layout.name)) layout, \(layout.photoCount) photos"))
            .accessibilityAddTraits(model.project.layout.id == layout.id ? .isSelected : [])
        }
    }

    private var controlsContent: some View {
        VStack(alignment: .leading, spacing: Spacing.s) {
            layoutPicker
            FinishControls(model: model)
        }
    }
}

/// What the collage is finished with, one at a time: the gap, the corners, the background.
private struct FinishControls: View {
    @ObservedObject var model: CollageViewModel
    @State private var chosen = Finish.spacing

    private enum Finish { case spacing, corners, background }

    var body: some View {
        VStack(spacing: 0) {
            ControlNames(
                items: [
                    .init(id: Finish.spacing, name: String(localized: "Spacing"), isChanged: model.spacing != CollageProject.defaultSpacing),
                    .init(id: .corners, name: String(localized: "Corners"), isChanged: model.cornerRadius > 0),
                    .init(id: .background, name: String(localized: "Background"), isChanged: model.project.backgroundHex != CollageProject.defaultBackground)
                ],
                selection: $chosen
            )
            // The dial gives all three their height, so the canvas above does not jump.
            ZStack {
                dial.opacity(chosen == .background ? 0 : 1)
                    .allowsHitTesting(chosen != .background)
                    .accessibilityHidden(chosen == .background)
                if chosen == .background { swatches }
            }
        }
    }

    @ViewBuilder
    private var dial: some View {
        if chosen == .corners {
            shareDial(String(localized: "Corners"), value: $model.cornerRadius, most: CollageProject.cornerRadiusRange.upperBound)
        } else {
            shareDial(String(localized: "Spacing"), value: $model.spacing, most: CollageProject.spacingRange.upperBound)
        }
    }

    /// A dial from 0 to 100 for a value that ends at `most`.
    private func shareDial(_ label: String, value: Binding<Double>, most: Double) -> some View {
        FilmDial(
            label, value: Binding(get: { value.wrappedValue / most }, set: { value.wrappedValue = $0 * most }), in: 0...1,
            onEditingChanged: { isTurning in if !isTurning { model.keeper.keep() } }
        )
        .id(label)
    }

    private var swatches: some View {
        HStack(spacing: Spacing.s) {
            ForEach(CollageViewModel.backgrounds, id: \.self) { hex in
                let isSelected = model.project.backgroundHex == hex
                Button { model.setBackground(hex); Haptics.detent() } label: {
                    Circle().fill(Color(hex: hex))
                        .frame(width: 28, height: 28)
                        .overlay(Circle().stroke(isSelected ? AurumColor.accent : AurumColor.hairline, lineWidth: isSelected ? 2 : 1))
                        .scaleEffect(isSelected ? 1.12 : 1)
                        .frame(width: Size.touch, height: Size.touch)
                        .animation(Motion.respectingReduceMotion(Motion.atelier), value: isSelected)
                }
                .buttonStyle(.pressable)
                .accessibilityLabel(String(localized: "Background colour"))
                .accessibilityAddTraits(isSelected ? .isSelected : [])
            }
        }
    }
}

/// The collage as the user frames it. Matches `CollageRenderer` exactly.
struct CollageCanvas: View {
    @ObservedObject var model: CollageViewModel
    let onEmptyCell: () -> Void

    var body: some View {
        GeometryReader { geo in
            let ratio = CGFloat(model.project.layout.canvasRatio)
            let fit = StudioCanvas.fittedRect(imageSize: CGSize(width: ratio, height: 1), in: geo.frame(in: .local))
            let radius = CGFloat(model.project.cornerRadius) * min(fit.width, fit.height)
            ZStack(alignment: .topLeading) {
                Color(hex: model.project.backgroundHex)
                ForEach(Array(model.project.frames.enumerated()), id: \.offset) { index, frame in
                    let rect = CGRect(x: CGFloat(frame.x) * fit.width, y: CGFloat(frame.y) * fit.height, width: CGFloat(frame.width) * fit.width, height: CGFloat(frame.height) * fit.height)
                    CollageCellView(model: model, index: index, size: rect.size, radius: min(radius, min(rect.width, rect.height) / 2), onEmpty: onEmptyCell)
                        .frame(width: rect.width, height: rect.height)
                        .offset(x: rect.minX, y: rect.minY)
                        .aurumEntrance(index, distance: 8)
                }
            }
            .frame(width: fit.width, height: fit.height)
            .clipped()
            .position(x: fit.midX, y: fit.midY)
            .animation(Motion.respectingReduceMotion(Motion.atelier), value: model.project.layout.id)
        }
    }
}

struct CollageCellView: View {
    @ObservedObject var model: CollageViewModel
    let index: Int
    let size: CGSize
    let radius: CGFloat
    let onEmpty: () -> Void

    @State private var translation: CGSize = .zero
    @State private var magnification: CGFloat = 1

    var body: some View {
        let cell = model.project.cells.indices.contains(index) ? model.project.cells[index] : nil
        let isSelected = model.selectedCell == index
        ZStack {
            if let cell {
                let imageSize = CGSize(width: cell.source.pixelSize.width, height: cell.source.pixelSize.height)
                let frame = CollageCellGeometry.imageFrame(cell: size, image: imageSize, zoom: cell.zoom, center: cell.center)
                Group {
                    if let thumb = model.thumbnails[cell.source.localIdentifier] {
                        Image(uiImage: thumb).resizable().transition(.opacity)
                    } else {
                        AurumColor.surfaceRaised
                    }
                }
                .animation(Motion.respectingReduceMotion(Motion.atelier), value: model.thumbnails[cell.source.localIdentifier] != nil)
                .frame(width: frame.width, height: frame.height)
                .position(x: frame.midX, y: frame.midY)
            } else {
                AurumColor.surface
                IconView(.plus, size: 22).foregroundColor(AurumColor.textTertiary)
            }
        }
        .frame(width: size.width, height: size.height)
        .clipShape(RoundedRectangle(cornerRadius: radius))
        .overlay(RoundedRectangle(cornerRadius: radius).stroke(AurumColor.accent, lineWidth: isSelected ? 2 : 0))
        .scaleEffect(isSelected ? 0.985 : 1)
        .animation(Motion.respectingReduceMotion(Motion.atelier), value: isSelected)
        .contentShape(Rectangle())
        .onTapGesture {
            if cell == nil {
                onEmpty()
            } else if model.tap(cell: index) {
                Haptics.apply()
            } else {
                Haptics.detent()
            }
        }
        .gesture(framingGesture, including: isSelected && cell != nil ? .all : .subviews)
        .accessibilityElement()
        .accessibilityLabel(cell == nil ? String(localized: "Empty cell \(index + 1)") : String(localized: "Photo \(index + 1)"))
        .accessibilityHint(cell == nil ? String(localized: "Add a photo") : String(localized: "Select, then select another photo to swap"))
        .accessibilityAddTraits(isSelected ? [.isButton, .isSelected] : .isButton)
    }

    private var framingGesture: some Gesture {
        SimultaneousGesture(
            DragGesture(minimumDistance: 4)
                .onChanged { value in
                    model.beginAdjusting(cell: index)
                    translation = value.translation
                    model.adjust(cell: index, translation: translation, magnification: magnification, cellSize: size)
                }
                .onEnded { _ in finish() },
            MagnificationGesture()
                .onChanged { value in
                    model.beginAdjusting(cell: index)
                    magnification = value
                    model.adjust(cell: index, translation: translation, magnification: magnification, cellSize: size)
                }
                .onEnded { _ in finish() }
        )
    }

    private func finish() {
        translation = .zero
        magnification = 1
        model.endAdjusting()
    }
}

/// A small drawing of a layout's cells.
struct CollageLayoutThumbnail: View {
    let layout: CollageLayout
    let isSelected: Bool

    var body: some View {
        VStack(spacing: 6) {
            let height: CGFloat = 56
            let width = height * CGFloat(layout.canvasRatio)
            ZStack(alignment: .topLeading) {
                ForEach(Array(layout.frames(spacing: 0.04).enumerated()), id: \.offset) { _, r in
                    RoundedRectangle(cornerRadius: 2)
                        .fill(isSelected ? AurumColor.accent.opacity(0.85) : AurumColor.textTertiary.opacity(0.6))
                        .frame(width: CGFloat(r.width) * width, height: CGFloat(r.height) * height)
                        .offset(x: CGFloat(r.x) * width, y: CGFloat(r.y) * height)
                }
            }
            .frame(width: width, height: height, alignment: .topLeading)
            .overlay(alignment: .topTrailing) {
                if layout.tier == .member { CrownBadge(size: 12).offset(x: 6, y: -6) }
            }
            Text(Localized.dynamic(layout.name)).aurumText(.caption, color: isSelected ? AurumColor.textPrimary : AurumColor.textTertiary)
        }
        .padding(Spacing.xs)
        .background(RoundedRectangle(cornerRadius: Radius.chip).fill(isSelected ? AurumColor.surfaceRaised : Color.clear))
        .overlay(RoundedRectangle(cornerRadius: Radius.chip).stroke(isSelected ? AurumColor.goldHairline : Color.clear, lineWidth: 1))
        .animation(Motion.respectingReduceMotion(Motion.velvet), value: isSelected)
    }
}
