import SwiftUI
import AurumCore
import AurumDesign
import AurumRender

/// What this photo could do with, each shown on the photo itself. A tap makes
/// the fix and another takes it off; where a fix has a strength, the dial
/// below turns it. Everything set here is an ordinary edit, found again in
/// its own tool.
struct FixesSheet: View {
    @ObservedObject var model: StudioViewModel
    @ObservedObject var scheduler: PreviewScheduler
    @ObservedObject var app: AppModel
    /// The fix whose setting is out: the one touched last, while it is on.
    @State private var held: Held?
    @State private var isPickingBackground = false

    private enum Held: Equatable {
        case fix(AutoSuggestion.Kind)
        case background
    }

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.xs) {
            if let found = model.analysis {
                tiles(found)
                setting(found)
            } else {
                looking
            }
            if model.didTouchFail {
                Text("That didn't work on this photo. Please try another.")
                    .aurumText(.caption, color: AurumColor.textSecondary)
                    .padding(.horizontal, Spacing.m)
                    .transition(.opacity)
            }
        }
        .padding(.vertical, Spacing.s)
        .frame(maxWidth: .infinity, alignment: .leading)
        .animation(Motion.respectingReduceMotion(Motion.velvet), value: held)
        .animation(Motion.respectingReduceMotion(Motion.velvet), value: model.analysis != nil)
        .animation(Motion.respectingReduceMotion(Motion.velvet), value: model.didTouchFail)
        // The pictures wait while an export has the engine.
        .task(id: [model.analysis != nil, model.isExportPresented]) {
            if model.analysis == nil { await model.analyse() } else { await model.drawFixPictures() }
        }
        .sheet(isPresented: $isPickingBackground) {
            MediaPickerView(app: app, required: 1, accepts: .photos, title: String(localized: "Choose a background")) { picked in
                isPickingBackground = false
                guard let photo = AtelierSupport.photosOnly(picked).first else { return }
                model.setTouch(PhotoTouch(.background, background: PhotoTouch.photoBackground, photo: photo.id))
            } onCancel: {
                isPickingBackground = false
            }
        }
    }

    /// The strip before anything is known, in the shape it will have.
    private var looking: some View {
        VStack(alignment: .leading, spacing: Spacing.s) {
            HStack(spacing: Spacing.s) {
                ForEach(0..<3, id: \.self) { _ in
                    SkeletonBlock(cornerRadius: FixTile.radius).frame(width: FixTile.side, height: FixTile.side)
                }
            }
            Text("Looking at your photo…").aurumText(.caption, color: AurumColor.textSecondary)
        }
        .padding(.horizontal, Spacing.m)
        .accessibilityElement(children: .combine)
        .transition(.opacity)
    }

    // MARK: Fixes

    private func tiles(_ found: SceneAnalysis) -> some View {
        let kinds = model.offeredFixes
        return ScrollView(.horizontal, showsIndicators: false) {
            HStack(alignment: .top, spacing: Spacing.s) {
                ForEach(Array(kinds.enumerated()), id: \.element) { index, kind in
                    let isOn = model.isOn(kind)
                    FixTile(
                        title: Self.title(for: kind, in: found), picture: model.fixPictures[kind], isOn: isOn,
                        isWorking: isOn && scheduler.isTouching && held == .fix(kind), isPremium: kind == .smoothSkin
                    ) {
                        model.turn(kind, on: !isOn)
                        held = isOn ? nil : .fix(kind)
                    }
                    .aurumEntrance(index, distance: 10)
                    .accessibilityIdentifier("fix.\(kind.rawValue)")
                }
                if model.hasPerson {
                    let isOn = model.document.touch(.background) != nil
                    FixTile(
                        title: String(localized: "Background"), picture: nil, icon: .layers, isOn: isOn,
                        isWorking: isOn && scheduler.isTouching && held == .background, isPremium: false
                    ) {
                        if isOn { model.removeTouch(.background) } else { model.setTouch(PhotoTouch(.background, background: Backdrop.ivory.rawValue)) }
                        held = isOn ? nil : .background
                    }
                    .aurumEntrance(kinds.count, distance: 10)
                    .accessibilityIdentifier("fix.background")
                }
            }
            .padding(.horizontal, Spacing.m)
            .padding(.vertical, 2)
        }
    }

    /// What a fix is called, such as "Straighten 2.3°".
    static func title(for kind: AutoSuggestion.Kind, in found: SceneAnalysis) -> String {
        switch kind {
        case .fixRedEye: return String(localized: "Fix red eye")
        case .straighten:
            let degrees = abs(found.horizonDegrees ?? 0).formatted(.number.precision(.fractionLength(1)))
            return String(localized: "Straighten \(degrees)°")
        case .brightenFaces: return String(localized: "Brighten faces")
        case .blurBackground: return String(localized: "Blur background")
        case .balanceColour: return String(localized: "Balance colour")
        case .smoothSkin: return String(localized: "Smooth skin")
        case .enhance: return String(localized: "Enhance")
        }
    }

    // MARK: Settings

    @ViewBuilder
    private func setting(_ found: SceneAnalysis) -> some View {
        if held == .fix(.blurBackground), let blur = model.document.touch(.blur) {
            dial(String(localized: "Blur amount"), blur).id(PhotoTouch.Kind.blur)
        } else if held == .fix(.brightenFaces), let light = model.document.touch(.light) {
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: Spacing.xs) {
                    ForEach(OnDeviceImaging.LightDirection.allCases, id: \.self) { direction in
                        Chip(Self.title(for: direction), isSelected: light.direction == direction.rawValue) {
                            var next = light
                            next.direction = direction.rawValue
                            model.setTouch(next)
                            Haptics.detent()
                        }
                    }
                }
                .padding(.horizontal, Spacing.m)
            }
            dial(String(localized: "Light intensity"), light).id(PhotoTouch.Kind.light)
        } else if held == .background, let backdrop = model.document.touch(.background) {
            backdrops(backdrop)
        } else {
            Text(hint(found)).aurumText(.caption, color: AurumColor.textTertiary)
                .fixedSize(horizontal: false, vertical: true)
                .padding(.horizontal, Spacing.m)
                .padding(.vertical, Spacing.xs)
        }
    }

    /// Turns how strong `touch` is; the photo follows the finger.
    private func dial(_ label: String, _ touch: PhotoTouch) -> some View {
        FilmDial(
            label,
            value: model.binding({ model.document.touch(touch.kind)?.amount ?? touch.amount }, { value in
                guard var next = model.document.touch(touch.kind) else { return }
                next.amount = value
                model.setTouch(next)
            }),
            in: 0.05...1,
            onEditingChanged: model.sliderEditing
        )
    }

    private func hint(_ found: SceneAnalysis) -> String {
        switch held {
        case .fix(.straighten): return String(localized: "Fine-tune it in Crop.")
        case .fix(.enhance), .fix(.balanceColour): return String(localized: "Fine-tune it in Adjust.")
        case .fix(.smoothSkin): return String(localized: "Retouch is for members. Try it freely; you'll be asked only when you export.")
        default:
            return AutoSuggestions.rank(found).count > 1
                ? String(localized: "Tap to make a fix, tap again to undo it. It all happens on your phone.")
                : String(localized: "This photo needs little. Tap to make a fix, tap again to undo it.")
        }
    }

    static func title(for direction: OnDeviceImaging.LightDirection) -> String {
        switch direction {
        case .front: return String(localized: "Front")
        case .left: return String(localized: "Left")
        case .right: return String(localized: "Right")
        case .above: return String(localized: "Above")
        }
    }

    // MARK: Backgrounds

    /// What goes behind the person: a plain colour, or a photo of their own.
    private func backdrops(_ touch: PhotoTouch) -> some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: Spacing.s) {
                ForEach(Backdrop.allCases, id: \.self) { choice in
                    swatch(Self.title(for: choice), choice.swatch, isSelected: touch.background == choice.rawValue) {
                        model.setTouch(PhotoTouch(.background, background: choice.rawValue))
                    }
                }
                swatch(String(localized: "Your photo"), ["#3A3A3C", "#1C1C1E"], icon: .camera, isSelected: touch.background == PhotoTouch.photoBackground) {
                    isPickingBackground = true
                }
            }
            .padding(.horizontal, Spacing.m)
            .padding(.vertical, 2)
        }
    }

    private func swatch(_ title: String, _ colours: [String], icon: AurumIcon? = nil, isSelected: Bool, action: @escaping () -> Void) -> some View {
        Button {
            action()
            Haptics.detent()
        } label: {
            VStack(spacing: 4) {
                ZStack {
                    LinearGradient(colors: colours.map(Color.init(hex:)), startPoint: .top, endPoint: .bottom)
                    if let icon { IconView(icon, size: 18).foregroundColor(AurumColor.textPrimary) }
                }
                .frame(width: 48, height: 48)
                .clipShape(RoundedRectangle(cornerRadius: FixTile.radius))
                .overlay(RoundedRectangle(cornerRadius: FixTile.radius).strokeBorder(isSelected ? AurumColor.accent : AurumColor.hairline, lineWidth: isSelected ? 2 : 1))
                Text(title).aurumText(.caption, color: isSelected ? AurumColor.accent : AurumColor.textSecondary).lineLimit(1)
            }
        }
        .buttonStyle(.pressable)
        .animation(Motion.respectingReduceMotion(Motion.velvet), value: isSelected)
        .accessibilityAddTraits(isSelected ? .isSelected : [])
    }

    static func title(for backdrop: Backdrop) -> String {
        switch backdrop {
        case .ivory: return String(localized: "Ivory")
        case .onyx: return String(localized: "Onyx")
        case .champagne: return String(localized: "Champagne")
        case .blush: return String(localized: "Blush")
        }
    }
}

/// The photo in miniature with the fix made, and what the fix is called.
private struct FixTile: View {
    static let side: CGFloat = 92
    static let radius: CGFloat = 10

    let title: String
    let picture: CGImage?
    var icon: AurumIcon?
    let isOn: Bool
    let isWorking: Bool
    let isPremium: Bool
    let action: () -> Void

    var body: some View {
        Button {
            Haptics.apply()
            action()
        } label: {
            VStack(spacing: 6) {
                ZStack {
                    if let picture {
                        Image(decorative: picture, scale: 1).resizable().scaledToFill()
                            .frame(width: Self.side, height: Self.side)
                            .transition(.aurumDevelop)
                    } else {
                        AurumColor.surfaceRaised
                        if let icon { IconView(icon, size: 24).foregroundColor(AurumColor.accent) }
                    }
                    if isWorking {
                        AurumColor.background.opacity(0.45)
                        GoldProgressRing(progress: nil, size: 24)
                    }
                }
                .animation(Motion.settle, value: picture == nil)
                .frame(width: Self.side, height: Self.side)
                .clipShape(RoundedRectangle(cornerRadius: Self.radius))
                .overlay(RoundedRectangle(cornerRadius: Self.radius).strokeBorder(isOn ? AurumColor.accent : AurumColor.hairline, lineWidth: isOn ? 2 : 1))
                .overlay(alignment: .topTrailing) {
                    if isPremium { CrownBadge(size: 18).padding(5) }
                }
                .overlay(alignment: .bottomTrailing) {
                    if isOn, !isWorking {
                        IconView(.check, size: 14).foregroundColor(AurumColor.onAccent)
                            .frame(width: 20, height: 20)
                            .background(Circle().fill(AurumColor.accent))
                            .padding(5)
                            .transition(.aurumPop)
                    }
                }
                Text(title).aurumText(.caption, color: isOn ? AurumColor.accent : AurumColor.textSecondary)
                    .multilineTextAlignment(.center)
                    .lineLimit(2, reservesSpace: true)
                    .frame(width: Self.side)
            }
        }
        .buttonStyle(.pressable)
        .animation(Motion.respectingReduceMotion(Motion.velvet), value: isOn)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(isPremium ? "\(title), \(String(localized: "Members only"))" : title)
        .accessibilityAddTraits(isOn ? [.isButton, .isSelected] : .isButton)
        .accessibilityAction { action() }
    }
}
