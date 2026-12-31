import SwiftUI
import UniformTypeIdentifiers
import AurumCore
import AurumDesign
import AurumServices

/// The app's root: onboarding on first launch, then the Salon and Vault tabs
/// around a centre "+" that opens the photo picker. The picker and the Studio
/// are presented here, so both work from onboarding too.
public struct RootView: View {
    @ObservedObject var app: AppModel
    @State private var showsOpening = OpeningTitle.isWanted

    public init(app: AppModel) {
        self.app = app
    }

    public var body: some View {
        ZStack {
            if app.hasCompletedOnboarding {
                MainTabsView(app: app)
            } else {
                OnboardingView(app: app)
                    .transition(.opacity)
            }
        }
        .animation(Motion.respectingReduceMotion(Motion.settle), value: app.hasCompletedOnboarding)
        .sheet(isPresented: $app.isPickerPresented, onDismiss: { app.pickerDidDismiss() }) {
            PickerView(app: app)
        }
        .fullScreenCover(item: Binding(get: { app.cover }, set: { if $0 == nil { app.coverDismissed() } })) { cover in
            Group {
                switch cover {
                case .studio(let model):
                    StudioView(model: model, onClose: { app.closeStudio() }, app: app)
                case .flow(.video(let model)):
                    VideoEditorView(model: model, app: app, onClose: { app.closeVideoEditor() })
                case .flow(.templates):
                    TemplatesView(app: app)
                case .flow(.camera):
                    CameraView(app: app)
                case .flow(.mediaPicker):
                    MediaPickerView(app: app, required: nil, title: String(localized: "Choose photos and clips")) { picked in
                        app.openVideo(MediaPickerView.project(from: picked), source: "picker")
                    } onCancel: {
                        app.closeFlow()
                    }
                case .flow(.depthMotion(let model)):
                    DepthMotionView(app: app, model: model)
                case .flow(.collage(let model)):
                    CollageView(app: app, model: model)
                case .flow(.carousel(let model)):
                    CarouselView(app: app, model: model)
                }
            }
            .modifier(AppNotices(app: app))
        }
        .modifier(AppNotices(app: app))
        .overlay {
            if showsOpening {
                OpeningTitle(title: app.deps.brand.appName) { showsOpening = false }
            }
        }
        .background(AurumColor.background.ignoresSafeArea())
        .preferredColorScheme(.dark)
        .task { await app.start() }
        .onOpenURL { app.handle(url: $0) }
        .alert(recoveryTitle, isPresented: Binding(
            get: { app.recovery != nil },
            set: { if !$0 { app.recovery = nil } }
        ), presenting: app.recovery) { prompt in
            if prompt.openCopy != nil {
                Button("Open a copy") { Task { await app.acceptRecovery(prompt) } }
            }
            Button("Try again") { Task { await app.retryRecovery(prompt) } }
            Button("Cancel", role: .cancel) {}
        } message: { prompt in
            if prompt.openCopy != nil {
                Text("You can open a copy with the available items. Your original draft will stay unchanged.")
            } else {
                Text("Your draft is unchanged. Try again when the media is available.")
            }
        }
    }

    private var recoveryTitle: String {
        guard let count = app.recovery?.missingCount else { return String(localized: "This draft can't be opened right now") }
        return count == 1 ? String(localized: "1 item is unavailable") : String(localized: "\(count) items are unavailable")
    }
}

struct MainTabsView: View {
    @ObservedObject var app: AppModel
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass
    @State private var isDropTargeted = false

    var body: some View {
        layout
        .accessibilityHidden(app.openPrint != nil || app.openMonth != nil)
        .overlay {
            if let print = app.openPrint {
                PrintView(app: app, print: print).transition(.opacity)
            }
        }
        .overlay {
            if let sheet = openSheet {
                MonthlySheetView(app: app, sheet: sheet).transition(.opacity)
            }
        }
        .animation(Motion.respectingReduceMotion(Motion.velvet), value: app.openPrint)
        .animation(Motion.respectingReduceMotion(Motion.velvet), value: app.openMonth)
        .onDrop(of: ImageDrop.types, isTargeted: $isDropTargeted) { providers in
            ImageDrop.handle(providers, app: app)
        }
        .overlay {
            if isDropTargeted { DropTargetHighlight().transition(.opacity) }
        }
        .animation(Motion.respectingReduceMotion(Motion.velvet), value: isDropTargeted)
        .onChange(of: app.hidesSamples) { covered in
            Task { await app.gallery.setPaused(covered) }
        }
    }

    private var openSheet: MonthlySheet? {
        app.openMonth.flatMap { MonthlySheet(prints: app.prints.map(\.record), month: $0, calendar: .current) }
    }

    /// The phone's bottom tab bar on compact width; a leading sidebar on iPad.
    @ViewBuilder
    private var layout: some View {
        if horizontalSizeClass == .regular {
            HStack(spacing: 0) {
                AurumSidebar(app: app)
                tabContent.overlay(alignment: .bottom) { UndoLine(app: app).padding(.bottom, Spacing.m) }
            }
        } else {
            ZStack(alignment: .bottom) {
                tabContent
                    .safeAreaInset(edge: .bottom) { Color.clear.frame(height: 72) }

                VStack(spacing: Spacing.s) {
                    UndoLine(app: app)
                    AurumTabBar(selected: $app.selectedTab, onCreate: { app.startCreating() })
                }
            }
        }
    }

    private var tabContent: some View {
        Group {
            switch app.selectedTab {
            case .salon: SalonView(app: app).transition(.opacity)
            case .vault: VaultView(app: app).transition(.opacity)
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .animation(Motion.respectingReduceMotion(Motion.velvet), value: app.selectedTab)
    }
}

/// Salon, a gold "+", Vault. The "+" is the fastest way into an edit.
struct AurumTabBar: View {
    @Binding var selected: AppTab
    let onCreate: () -> Void

    var body: some View {
        HStack {
            tab(.salon, icon: .salon, id: "salon", title: String(localized: "Salon"))
            Spacer()
            Button(action: onCreate) {
                IconView(.plus, size: 26, lineWidth: 1.6)
                    .foregroundColor(AurumColor.onAccent)
                    .frame(width: 58, height: 58)
                    .background(Circle().fill(AurumColor.accent))
                    .shadow(color: AurumColor.accent.opacity(0.35), radius: 14, y: 4)
            }
            .buttonStyle(LensRingButtonStyle())
            .accessibilityLabel("Create")
            .accessibilityHint("Pick a photo to edit")
            .accessibilityIdentifier("tab.create")
            Spacer()
            tab(.vault, icon: .vault, id: "vault", title: String(localized: "Vault"))
        }
        .padding(.horizontal, Spacing.xxl)
        .padding(.top, Spacing.xs)
        .background(
            AurumColor.background.opacity(0.94)
                .overlay(alignment: .top) { Rectangle().fill(AurumColor.hairline).frame(height: 0.5) }
                .ignoresSafeArea(edges: .bottom)
        )
    }

    private func tab(_ tab: AppTab, icon: AurumIcon, id: String, title: String) -> some View {
        let isSelected = selected == tab
        return Button {
            guard selected != tab else { return }
            withAnimation(Motion.respectingReduceMotion(Motion.atelier)) { selected = tab }
            Haptics.detent()
        } label: {
            VStack(spacing: 4) {
                IconView(icon, size: 24)
                    .scaleEffect(isSelected ? 1.08 : 1)
                Text(title).font(.caption2)
                Circle()
                    .fill(AurumColor.accent)
                    .frame(width: 4, height: 4)
                    .opacity(isSelected ? 1 : 0)
                    .scaleEffect(isSelected ? 1 : 0.3)
            }
            .foregroundColor(isSelected ? AurumColor.accent : AurumColor.textTertiary)
            .frame(minWidth: Size.touch, minHeight: Size.touch)
            .animation(Motion.respectingReduceMotion(Motion.atelier), value: isSelected)
        }
        .buttonStyle(.pressable)
        .accessibilityAddTraits(isSelected ? [.isSelected] : [])
        .accessibilityIdentifier("tab.\(id)")
    }
}

/// The app's passing messages, over the tabs and over whatever covers them.
private struct AppNotices: ViewModifier {
    @ObservedObject var app: AppModel

    func body(content: Content) -> some View {
        content
            .overlay(alignment: .top) {
                if let notice = app.notice {
                    NoticeBanner(text: notice) { app.notice = nil }
                        .padding(.top, Spacing.xs)
                        .transition(.move(edge: .top).combined(with: .opacity))
                }
            }
            .animation(Motion.respectingReduceMotion(Motion.atelier), value: app.notice)
    }
}

struct NoticeBanner: View {
    let text: String
    let onDismiss: () -> Void

    var body: some View {
        Text(text)
            .aurumText(.caption)
            .multilineTextAlignment(.center)
            .padding(.horizontal, Spacing.m)
            .padding(.vertical, Spacing.s)
            .background(Capsule().fill(AurumColor.surfaceRaised))
            .overlay(Capsule().stroke(AurumColor.goldHairline, lineWidth: 1))
            .padding(.horizontal, Spacing.m)
            .onTapGesture(perform: onDismiss)
            .task {
                try? await Task.sleep(nanoseconds: 4_000_000_000)
                onDismiss()
            }
            .accessibilityAddTraits(.isStaticText)
    }
}

/// What was just deleted, with the way back. Its time stands still while the
/// app is in the background or something lies over the tabs.
private struct UndoLine: View {
    @ObservedObject var app: AppModel
    @Environment(\.scenePhase) private var scenePhase
    @Environment(\.accessibilityVoiceOverEnabled) private var voiceOver
    @Environment(\.accessibilitySwitchControlEnabled) private var switchControl

    private struct Turn: Equatable {
        var removals: [Removal]
        var waits: Bool
    }

    private var waits: Bool { scenePhase != .active || app.recovery != nil || app.isShellCovered || app.openPrint != nil || app.openMonth != nil }

    var body: some View {
        ZStack {
            if !app.undoable.isEmpty {
                HStack(spacing: Spacing.xs) {
                    Text(verbatim: app.undoText).aurumText(.body)
                        .fixedSize(horizontal: false, vertical: true)
                        .padding(.vertical, Spacing.s)
                    Button { Task { await app.undoRemoving() } } label: {
                        Text("Undo").aurumText(.headline, color: AurumColor.accent)
                            .lineLimit(1)
                            .fixedSize()
                            .padding(.horizontal, Spacing.s)
                            .frame(minHeight: Size.touch)
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.pressable)
                    .accessibilityIdentifier("vault.undo")
                }
                .padding(.leading, Spacing.m)
                .padding(.trailing, Spacing.xxs)
                .background(RoundedRectangle(cornerRadius: Radius.thumbnail).fill(AurumColor.surfaceRaised))
                .padding(.horizontal, Spacing.m)
                .transition(.aurumRise)
                .onAppear { UIAccessibility.post(notification: .announcement, argument: app.undoText) }
            }
        }
        .animation(Motion.respectingReduceMotion(Motion.atelier), value: app.undoable)
        .task(id: Turn(removals: app.undoable, waits: waits)) {
            guard !app.undoable.isEmpty, !waits else { return }
            try? await Task.sleep(nanoseconds: (voiceOver || switchControl ? 30 : 8) * 1_000_000_000)
            // Cancelled when something else was deleted, or the app was left.
            guard !Task.isCancelled else { return }
            Task { await app.finishRemoving() }
        }
    }
}
