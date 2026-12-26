import SwiftUI
import AurumCore
import AurumDesign
import AurumRender

/// Carousel: one wide photo, cut into panels that swipe as one image.
struct CarouselView: View {
    @ObservedObject var app: AppModel
    @ObservedObject var model: CarouselViewModel
    @State private var isPicking = false
    @Environment(\.scenePhase) private var scenePhase

    var body: some View {
        VStack(spacing: 0) {
            AtelierHeader(title: String(localized: "Carousel"), onClose: { app.closeFlow() }) {
                Button("Save") {
                    Task {
                        await model.export()
                        if case .saved = model.phase { Haptics.success() }
                    }
                }
                .buttonStyle(GoldButtonStyle(compact: true))
                .disabled(!model.canExport)
                .accessibilityIdentifier("carousel.export")
            }
            stage
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .animation(Motion.respectingReduceMotion(Motion.atelier), value: model.phase)
            controls
        }
        .background(
            ZStack {
                AurumColor.background
                AmbientGlow(intensity: 0.4)
            }
            .ignoresSafeArea()
        )
        .preferredColorScheme(.dark)
        .sheet(isPresented: $isPicking) {
            MediaPickerView(app: app, required: 1, accepts: .photos, title: String(localized: "Choose a wide photo")) { picked in
                isPicking = false
                Task { await model.setPhoto(picked) }
            } onCancel: {
                isPicking = false
            }
        }
        // The system may end the app any time after it leaves the screen.
        .onChange(of: scenePhase) { phase in
            if phase == .background { model.keeper.keep(withPicture: true) }
        }
        .onAppear { if model.photo == nil { isPicking = true } }
    }

    /// The panels as they will be posted, and below them where they lie on the photo.
    @ViewBuilder
    private var stage: some View {
        if let preview = model.preview {
            VStack(spacing: Spacing.s) {
                PanelStrip(photo: preview, rects: model.panelRects)
                CutFrame(photo: preview, model: model)
                    .padding(.horizontal, Spacing.m)
            }
            .padding(.vertical, Spacing.s)
            .transition(.opacity)
        } else if model.phase == .loading {
            GoldProgressRing(progress: nil, size: 40)
                .transition(.opacity)
        } else {
            Button { isPicking = true } label: {
                AtelierImage(image: nil, placeholder: String(localized: "Choose a wide photo to begin"))
                    .frame(maxHeight: 220)
            }
            .buttonStyle(.pressable)
            .padding(Spacing.m)
        }
    }

    @ViewBuilder
    private var statusLine: some View {
        switch model.phase {
        case .exporting(let done, let total):
            HStack(spacing: Spacing.s) {
                GoldProgressRing(progress: Double(done) / Double(max(total, 1)), size: 26)
                Text("Saving \(done) of \(total)…").aurumText(.caption, color: AurumColor.textSecondary)
            }
            .transition(.aurumRise)
        case .saved(let n):
            HStack(spacing: Spacing.xs) {
                DrawnCheckmark(size: 20)
                Text("\(n) panels saved to Photos, in order.").aurumText(.caption, color: AurumColor.accent)
            }
            .transition(.aurumPop)
        case .failed(let message):
            Text(message).aurumText(.caption, color: AurumColor.textSecondary)
        default:
            if model.photo != nil {
                Text(model.entitlement == .free
                     ? String(localized: "Post the panels in order and they swipe as one photo. Free exports carry a small mark on the last panel.")
                     : String(localized: "Post the panels in order and they swipe as one photo."))
                    .aurumText(.caption, color: AurumColor.textTertiary)
            }
        }
    }

    private var controls: some View {
        VStack(alignment: .leading, spacing: Spacing.s) {
            statusLine
            HStack {
                Text("Panels").aurumText(.label, color: AurumColor.textTertiary)
                Spacer()
                Stepper(value: Binding(get: { model.count }, set: { model.setCount($0); Haptics.detent() }), in: CarouselViewModel.countRange) {
                    Text(verbatim: "\(model.count)").aurumText(.headline).monospacedDigit()
                }
                .fixedSize()
                .accessibilityLabel(String(localized: "Panels"))
                .accessibilityValue(Text(verbatim: "\(model.count)"))
            }
            HStack(spacing: Spacing.xs) {
                ForEach(CarouselViewModel.aspects, id: \.self) { aspect in
                    Chip(aspect.label, isSelected: model.aspect == aspect) {
                        model.setAspect(aspect)
                        Haptics.detent()
                    }
                }
                Spacer()
                Button("Change photo") { isPicking = true }.buttonStyle(TextActionButtonStyle())
            }
        }
        .padding(Spacing.m)
        .background(
            AurumColor.surface
                .overlay(alignment: .top) { Rectangle().fill(AurumColor.goldHairline).frame(height: 0.5) }
                .ignoresSafeArea(edges: .bottom)
        )
    }
}

/// The panels, each as large as the space allows with a glimpse of the next.
private struct PanelStrip: View {
    let photo: CGImage
    let rects: [NormalizedRect]
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        GeometryReader { geo in
            if let first = rects.first, first.width > 0, first.height > 0 {
                let shape = CGFloat(first.width * Double(photo.width) / (first.height * Double(photo.height)))
                let width = min(geo.size.height * shape, geo.size.width * 0.82)
                let size = CGSize(width: width, height: width / shape)
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 2) {
                        ForEach(Array(rects.enumerated()), id: \.offset) { index, rect in
                            panel(rect, index: index, size: size)
                        }
                    }
                    .padding(.horizontal, Spacing.m)
                    .frame(minWidth: geo.size.width, minHeight: geo.size.height)
                }
            }
        }
        .animation(Motion.respectingReduceMotion(Motion.velvet), value: rects.count)
    }

    private func panel(_ rect: NormalizedRect, index: Int, size: CGSize) -> some View {
        let whole = CGSize(width: size.width / CGFloat(rect.width), height: size.height / CGFloat(rect.height))
        let isNarrow = size.width < (typeSize.isAccessibilitySize ? 110 : 60)
        return Image(decorative: photo, scale: 1)
            .resizable()
            .frame(width: whole.width, height: whole.height)
            .offset(x: -CGFloat(rect.x) * whole.width, y: -CGFloat(rect.y) * whole.height)
            .frame(width: size.width, height: size.height, alignment: .topLeading)
            .clipped()
            .overlay(alignment: .bottomLeading) {
                Text(verbatim: isNarrow ? "\(index + 1)" : "\(index + 1)/\(rects.count)")
                    .aurumText(.label, color: AurumColor.textPrimary)
                    .lineLimit(1)
                    .fixedSize()
                    .padding(.horizontal, 8).padding(.vertical, 3)
                    .background(Capsule().fill(.black.opacity(0.55)))
                    .padding(8)
            }
            .aurumEntrance(index, distance: 10)
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(String(localized: "Panel \(index + 1) of \(rects.count)"))
            .accessibilityAddTraits(.isImage)
    }
}

/// The whole photo with the cut in a gold frame, which slides along the side
/// the photo has to spare.
private struct CutFrame: View {
    let photo: CGImage
    @ObservedObject var model: CarouselViewModel
    @State private var start: Double?

    var body: some View {
        let rects = model.panelRects
        if let first = rects.first, let last = rects.last {
            let cut = CGRect(x: first.x, y: first.y, width: last.x + last.width - first.x, height: first.height)
            let isSideways = 1 - cut.width > 1 - cut.height
            let spare = max(1 - cut.width, 1 - cut.height)
            let canSlide = spare > 0.002
            let ratio = CGFloat(photo.width) / CGFloat(photo.height)
            VStack(spacing: 6) {
                GeometryReader { geo in
                    let size = geo.size
                    let frame = CGRect(x: cut.minX * size.width, y: cut.minY * size.height, width: cut.width * size.width, height: cut.height * size.height)
                    ZStack(alignment: .topLeading) {
                        Image(decorative: photo, scale: 1).resizable()
                        Path { path in
                            path.addRect(CGRect(origin: .zero, size: size))
                            path.addRect(frame)
                        }
                        .fill(AurumColor.background.opacity(0.72), style: FillStyle(eoFill: true))
                        Path { path in
                            for rect in rects.dropFirst() {
                                path.move(to: CGPoint(x: CGFloat(rect.x) * size.width, y: frame.minY))
                                path.addLine(to: CGPoint(x: CGFloat(rect.x) * size.width, y: frame.maxY))
                            }
                        }
                        .stroke(AurumColor.accent.opacity(0.8), lineWidth: 1)
                        Path(frame.insetBy(dx: 0.75, dy: 0.75)).stroke(AurumColor.accent, lineWidth: 1.5)
                    }
                    .contentShape(Rectangle())
                    .gesture(
                        DragGesture(minimumDistance: 2)
                            .onChanged { drag in
                                if start == nil { Haptics.detent() }
                                let from = start ?? model.position
                                start = from
                                let moved = isSideways ? drag.translation.width / size.width : drag.translation.height / size.height
                                model.slide(to: from + Double(moved / spare))
                            }
                            .onEnded { _ in
                                start = nil
                                model.endSliding()
                            },
                        including: canSlide ? .all : .none
                    )
                }
                .aspectRatio(ratio, contentMode: .fit)
                // At most 132 points high, and no more room than the photo fills.
                .frame(maxWidth: 132 * ratio)
                .accessibilityElement()
                .accessibilityLabel(String(localized: "Part of the photo to cut"))
                .accessibilityValue(canSlide ? Text(model.position, format: .percent.precision(.fractionLength(0))) : Text(verbatim: ""))
                .accessibilityAdjustableAction { direction in
                    guard canSlide else { return }
                    switch direction {
                    case .increment: model.slide(to: model.position + 0.1)
                    case .decrement: model.slide(to: model.position - 0.1)
                    @unknown default: return
                    }
                    model.endSliding()
                }
                if canSlide {
                    Text("Slide the gold frame to choose the part to cut.")
                        .aurumText(.caption, color: AurumColor.textTertiary)
                        .multilineTextAlignment(.center)
                }
            }
        }
    }
}
