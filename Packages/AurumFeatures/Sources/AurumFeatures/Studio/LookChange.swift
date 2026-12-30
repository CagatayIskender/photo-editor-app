import SwiftUI
import AurumCore
import AurumDesign

/// Follows a look change on the canvas: keeps the picture that is leaving,
/// waits for the new one to render, then sweeps between them. Sliders and
/// other edits re-render without a sweep.
@MainActor
final class LookChange: ObservableObject {
    /// The picture being swept away, or nil at rest.
    @Published private(set) var outgoing: CGImage?
    /// 0 shows the outgoing picture whole; 1 has cleared it.
    @Published private(set) var progress: CGFloat = 1
    @Published private(set) var isForward = true
    /// The look whose name is on the canvas.
    @Published private(set) var announced: LookRecipe?

    private var lastLookID: String?
    private var isWaiting = false
    private var cleanUp: Task<Void, Never>?

    func lookChanged(to look: LookRecipe?, catalog: LookCatalog, showing image: CGImage?, animated: Bool) {
        let previous = lastLookID
        lastLookID = look?.id
        guard let image else { return }
        cleanUp?.cancel()
        withAnimation(.easeOut(duration: 0.2)) { announced = look }
        if animated {
            isForward = Self.isForward(from: previous, to: look?.id, in: catalog)
            outgoing = image
            progress = 0
            isWaiting = true
        }
        scheduleCleanUp()
    }

    /// A new preview arrived. Starts the sweep if a look change was waiting for it.
    func rendered() {
        guard isWaiting else { return }
        isWaiting = false
        withAnimation(Motion.settle) { progress = 1 }
        scheduleCleanUp()
    }

    private func scheduleCleanUp() {
        cleanUp?.cancel()
        cleanUp = Task { [weak self] in
            // Long enough to read the name and its line.
            try? await Task.sleep(nanoseconds: 2_000_000_000)
            guard !Task.isCancelled, let self else { return }
            self.isWaiting = false
            self.outgoing = nil
            withAnimation(.easeOut(duration: 0.5)) { self.announced = nil }
        }
    }

    /// True when `next` comes after `previous` in the catalogue, wrapping
    /// within a collection as swiping does.
    nonisolated static func isForward(from previous: String?, to next: String?, in catalog: LookCatalog) -> Bool {
        guard let previous, let next else { return next != nil }
        if catalog.neighbour(of: previous, offset: 1)?.id == next { return true }
        if catalog.neighbour(of: previous, offset: -1)?.id == next { return false }
        let ids = catalog.looks.map(\.id)
        guard let a = ids.firstIndex(of: previous), let b = ids.firstIndex(of: next) else { return true }
        return b > a
    }
}

/// The outgoing picture, wiped away behind a thin line of light.
///
/// Animatable, so the line's brightness follows the sweep frame by frame.
struct LookSweep: View, Animatable {
    let outgoing: CGImage
    var progress: CGFloat
    let towardsLeading: Bool

    var animatableData: CGFloat {
        get { progress }
        set { progress = newValue }
    }

    var body: some View {
        GeometryReader { geo in
            ZStack(alignment: .leading) {
                Image(decorative: outgoing, scale: 1)
                    .resizable()
                    .mask { SweepMask(progress: progress, towardsLeading: towardsLeading) }
                Rectangle()
                    .fill(LinearGradient(colors: [.clear, AurumColor.accent, .clear], startPoint: .top, endPoint: .bottom))
                    .frame(width: 1.5)
                    .shadow(color: AurumColor.accent, radius: 8)
                    .offset(x: geo.size.width * (towardsLeading ? 1 - progress : progress))
                    .opacity(progress > 0 ? 1 - progress : 0)
            }
        }
        .clipped()
        .allowsHitTesting(false)
        .accessibilityHidden(true)
    }
}

/// The look's name, set large over the photo for a moment after it changes.
struct LookTitleCard: View {
    let look: LookRecipe
    let isFilm: Bool

    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            if isFilm {
                HStack(spacing: 5) {
                    IconView(.film, size: 12, lineWidth: 1.8)
                    Text("Film").font(AurumTextStyle.label.font).tracking(1.5).textCase(.uppercase)
                }
                .foregroundColor(AurumColor.accent)
                .aurumRisingText(0)
            }
            Text(look.name)
                .aurumText(.display)
                .lineLimit(1)
                .minimumScaleFactor(0.6)
                .aurumRisingText(1)
            if let line = look.line {
                Text(Localized.dynamic(line))
                    .aurumText(.body, color: AurumColor.textPrimary)
                    // Clear of the compare button in the corner.
                    .padding(.trailing, Size.touch)
                    .aurumRisingText(2)
            }
        }
        .padding(Spacing.m)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(alignment: .bottom) {
            LinearGradient(colors: [.clear, .black.opacity(0.55)], startPoint: .top, endPoint: .bottom).frame(height: 130)
        }
        .allowsHitTesting(false)
        .accessibilityHidden(true)
    }
}
