import SwiftUI
import AurumCore
import AurumDesign
import AurumRender

/// The photo as it will be saved, what it is printed on, then Save or Share. If the edit uses a member look, the sheet shows
/// it beside the closest free look and offers two equal choices. After a save
/// it becomes the print and the rest of the roll.
struct ExportSheet: View {
    @StateObject private var model: ExportViewModel
    @ObservedObject var app: AppModel
    /// The edit as last shown in the Studio, until the print itself is ready.
    let picture: CGImage?
    @State private var isRollPaywall = false
    @Environment(\.dismiss) private var dismiss

    init(model: ExportViewModel, app: AppModel, picture: CGImage? = nil) {
        _model = StateObject(wrappedValue: model)
        self.app = app
        self.picture = picture
    }

    private var isGate: Bool {
        guard model.phase == .ready, case .requiresMembership = model.decision else { return false }
        return true
    }

    private var detents: Set<PresentationDetent> {
        if case .failed = model.phase { return [.medium] }
        return [.large]
    }

    var body: some View {
        Group {
            if model.phase == .saved {
                SavedView(app: app, model: model, roll: model.roll, picture: model.savedPicture ?? picture, showPaywall: {
                    isRollPaywall = true
                    model.showPaywall()
                }, onDone: { dismiss() })
            } else {
                VStack(alignment: .leading, spacing: Spacing.m) {
                    HStack {
                        Text("Export").aurumText(.title)
                        Spacer()
                        IconButton(.close, label: String(localized: "Close")) { dismiss() }
                    }
                    content
                        .transition(.aurumRise)
                    Spacer(minLength: 0)
                }
                .padding(Spacing.m)
            }
        }
        .animation(Motion.respectingReduceMotion(Motion.atelier), value: model.phase)
        .formSheetWidth()
        .background((model.phase == .saved ? AurumColor.background : AurumColor.surface).ignoresSafeArea())
        .presentationDetents(detents)
        .preferredColorScheme(.dark)
        .sheet(isPresented: $model.isPaywallPresented, onDismiss: { isRollPaywall = false }) {
            PaywallView(app: app, trigger: "export", subject: subject) {
                model.isPaywallPresented = false
                model.membershipChanged(to: app.entitlement)
            }
        }
        .onChange(of: app.entitlement) { model.membershipChanged(to: $0) }
        .onChange(of: model.isPaywallPresented) { shown in
            if shown { Task { await model.loadPictures() } }
        }
        .interactiveDismissDisabled(model.phase == .rendering)
    }

    private var subject: PaywallSubject {
        if isRollPaywall {
            let headline = model.roll?.look.map { String(localized: "The whole roll in \($0.name).") } ?? String(localized: "The whole roll at once.")
            return PaywallSubject(picture: model.proof ?? model.savedPicture ?? picture, headline: headline)
        }
        guard let alternative = model.alternative else {
            return PaywallSubject(picture: model.picture ?? picture, headline: String(localized: "Keep this photo exactly as you made it."))
        }
        return PaywallSubject(
            picture: model.picture ?? picture,
            headline: String(localized: "Keep \(alternative.replaced.name) on this photo."),
            freeWay: .init(picture: model.alternativePicture, lookName: alternative.look.name) { Task { await model.saveFreeVersion() } }
        )
    }

    @ViewBuilder
    private var content: some View {
        switch model.phase {
        case .saved:
            EmptyView() // its own page, above
        case .failed(let message):
            VStack(alignment: .leading, spacing: Spacing.s) {
                Text(message).aurumText(.body, color: AurumColor.textSecondary)
                Button("Try again") { model.reset() }.buttonStyle(GoldButtonStyle())
            }
        case .ready, .rendering, .shareReady:
            if isGate, case .requiresMembership(let items) = model.decision {
                // Scrolls when the text is large or the phone small.
                ScrollView { membershipChoice(items) }.scrollIndicators(.hidden)
            } else {
                exportControls
            }
        }
    }

    /// The picture on the stage: at the gate's free way out it is already there as the free version.
    private var stagePhoto: CGImage? {
        model.version == .closestFree ? model.alternativePicture ?? model.proof : model.proof
    }

    private var exportControls: some View {
        VStack(spacing: Spacing.s) {
            // The print takes the room that is left; with very large text the page scrolls instead.
            ViewThatFits(in: .vertical) {
                VStack(spacing: Spacing.s) {
                    FinishStage(model: model, photo: stagePhoto).frame(minHeight: 180, idealHeight: 180, maxHeight: .infinity)
                    finishChoices
                }
                ScrollView {
                    VStack(spacing: Spacing.s) {
                        FinishStage(model: model, photo: stagePhoto).frame(height: 220)
                        finishChoices
                    }
                }
                .scrollIndicators(.hidden)
            }
            saveArea
        }
        .task(id: "\(model.entitlement)|\(model.version)") {
            // A save already under way does not need a second render beside it.
            if model.phase == .ready { await model.loadProof() }
        }
    }

    private var finishChoices: some View {
        VStack(spacing: Spacing.xs) {
            FinishPicker(model: model, photo: stagePhoto, document: model.document, isMarked: model.isMarked)
            DateRow(model: model)
        }
        .opacity(model.phase == .ready ? 1 : 0.35)
        .disabled(model.phase != .ready)
    }

    @ViewBuilder
    private var saveArea: some View {
        switch model.phase {
        case .rendering:
            HStack(spacing: Spacing.s) {
                GoldProgressRing(progress: nil, size: 28)
                Text("Finishing your photo…").aurumText(.body, color: AurumColor.textSecondary)
            }
            .frame(maxWidth: .infinity, minHeight: 96)
        case .shareReady(let url):
            VStack(spacing: Spacing.s) {
                ShareLink(item: url) {
                    Label { Text("Share") } icon: { IconView(.share, size: 18) }
                }
                .buttonStyle(GoldButtonStyle())
                Button("Done") { dismiss() }.buttonStyle(TextActionButtonStyle())
            }
        default:
            VStack(spacing: Spacing.s) {
                HStack(spacing: Spacing.s) {
                    Button {
                        Task { await model.export(toPhotos: true); if model.phase == .saved { Haptics.success() } }
                    } label: {
                        Label { Text("Save") } icon: { IconView(.download, size: 18) }
                    }
                    .buttonStyle(GoldSheenButtonStyle())
                    .accessibilityIdentifier("export.save")
                    Button {
                        Task { await model.export(toPhotos: false) }
                    } label: {
                        Label { Text("Share") } icon: { IconView(.share, size: 18) }
                    }
                    .buttonStyle(GlassButtonStyle())
                }
                HStack(spacing: Spacing.xs) {
                    ForEach(RenderEngine.ExportFormat.allCases, id: \.self) { f in
                        Chip(f.fileExtension.uppercased(), isSelected: model.format == f) {
                            withAnimation(Motion.respectingReduceMotion(Motion.atelier)) { model.format = f }
                            Haptics.detent()
                        }
                    }
                    Spacer(minLength: 0)
                }
                HStack(spacing: Spacing.xs) {
                    Text(model.summary).aurumText(.caption, color: AurumColor.textTertiary)
                    Spacer(minLength: 0)
                    if model.entitlement == .free {
                        Button("Remove mark") { model.showPaywall() }
                            .buttonStyle(TextActionButtonStyle())
                    }
                }
            }
        }
    }

    /// Both ways to finish, side by side on the user's own photo when a free look can stand in.
    private func membershipChoice(_ items: [PremiumItem]) -> some View {
        VStack(alignment: .leading, spacing: Spacing.m) {
            if let alternative = model.alternative {
                Text("\(alternative.replaced.name) is a member look").aurumText(.headline)
                HStack(alignment: .bottom, spacing: Spacing.m) {
                    GatePrint(model: model, picture: model.picture, document: model.original, isMarked: false, name: alternative.replaced.name, caption: String(localized: "For members"), index: 0)
                    GatePrint(model: model, picture: model.alternativePicture, document: alternative.document, isMarked: true, name: alternative.look.name, caption: String(localized: "Closest free look"), index: 2)
                }
                if !alternative.leftOut.isEmpty {
                    let names = alternative.leftOut.map(\.localizedName).joined(separator: ", ")
                    Text("Saving for free also leaves out: \(names)").aurumText(.caption, color: AurumColor.textSecondary)
                }
            } else {
                Text("This edit uses member items").aurumText(.headline)
                VStack(alignment: .leading, spacing: 6) {
                    ForEach(items, id: \.self) { item in
                        HStack(spacing: Spacing.xs) {
                            CrownBadge(size: 16)
                            Text(item.localizedName).aurumText(.body)
                        }
                    }
                }
            }
            // Whichever way it is saved, it is saved in this finish.
            FinishPicker(model: model, photo: model.picture, document: model.original, isMarked: false, height: 48)
            DateRow(model: model)
            Button("Join \(app.deps.brand.membershipName)") { model.showPaywall() }
                .buttonStyle(GoldButtonStyle())
                .accessibilityIdentifier("export.join")
            Button {
                Task { await model.saveFreeVersion(); if model.phase == .saved { Haptics.success() } }
            } label: {
                if model.alternative != nil { Text("Save with the closest free look") } else { Text("Export without them") }
            }
            .buttonStyle(GlassButtonStyle())
            .accessibilityIdentifier("export.free")
        }
        .task {
            await model.loadPictures()
            await model.readDay()
        }
    }
}

/// One of the two ways to save, in the chosen finish.
private struct GatePrint: View {
    @ObservedObject var model: ExportViewModel
    let picture: CGImage?
    let document: EditDocument
    let isMarked: Bool
    let name: String
    let caption: String
    let index: Int
    @State private var proof: FinishProof?

    var body: some View {
        VStack(spacing: 2) {
            Group {
                if let proof {
                    PrintCard(picture: proof.picture, hasBorder: proof.finish == .plain).aurumEntrance(index, distance: 24)
                } else {
                    SkeletonBlock(cornerRadius: 3)
                }
            }
            .frame(maxWidth: .infinity, minHeight: 120, maxHeight: 200)
            Text(name).aurumText(.headline).padding(.top, Spacing.xxs)
            Text(caption).aurumText(.caption, color: AurumColor.textTertiary)
        }
        .multilineTextAlignment(.center)
        .accessibilityElement(children: .combine)
        .modifier(Proofing(model: model, photo: picture, document: document, finish: model.finish, isMarked: isMarked, proof: $proof))
    }
}
