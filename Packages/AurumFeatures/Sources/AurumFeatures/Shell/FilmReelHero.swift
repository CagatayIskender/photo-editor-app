import SwiftUI
import AurumCore
import AurumDesign

/// The Salon's opening picture: film looks running through the gate one frame
/// at a time. Each frame is pulled up from below, slows to a stop, then keeps
/// drifting closer until the next. A pause button holds the reel.
struct FilmReelHero: View {
    let looks: [LookRecipe]
    let gallery: SampleGallery
    let height: CGFloat
    let onWear: (LookRecipe) -> Void

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.scenePhase) private var scenePhase
    /// Counts up forever; the look and the photo are taken from it.
    @State private var turn = 0
    @State private var isPaused = false
    @State private var isOnScreen = true

    private static let dwell: Double = 5.2

    private var look: LookRecipe { looks[turn % looks.count] }
    private var isRunning: Bool {
        looks.count > 1 && !isPaused && !reduceMotion && isOnScreen && scenePhase == .active && Motion.loopsEnabled
    }

    var body: some View {
        // The words set the size, so the picture grows with them at the largest text sizes.
        caption
            .padding(.top, Size.touch)
            .frame(maxWidth: .infinity, minHeight: height, alignment: .bottomLeading)
            .background { shade }
            .background { gate }
            .clipShape(RoundedRectangle(cornerRadius: Radius.card))
            .overlay(alignment: .topTrailing) { if looks.count > 1 && !reduceMotion { pauseButton } }
            .overlay(alignment: .topLeading) { frameCounter }
            .onAppear { isOnScreen = true }
            .onDisappear { isOnScreen = false }
            .task(id: "\(turn)|\(isRunning)") {
                guard isRunning else { return }
                // Have the next frame ready before it is pulled into the gate.
                _ = await gallery.image(SamplePhoto.at(turn + 1), lookID: looks[(turn + 1) % looks.count].id, maxPixelSize: Self.pixels)
                try? await Task.sleep(nanoseconds: UInt64(Self.dwell * 1_000_000_000))
                guard !Task.isCancelled else { return }
                withAnimation(Motion.coast) { turn += 1 }
            }
    }

    private static let pixels = 1000

    // MARK: Picture

    private var gate: some View {
        GeometryReader { geo in
            // Slides against the scroll, so the photo seems to sit behind the page.
            let lag = reduceMotion ? 0 : min(0, geo.frame(in: .global).minY - 60) * -0.18
            ZStack {
                ReelFrame(gallery: gallery, sample: SamplePhoto.at(turn), look: look, maxPixelSize: Self.pixels, drifts: isRunning, duration: Self.dwell)
                    .frame(width: geo.size.width, height: geo.size.height)
                    .id(turn)
                    .zIndex(Double(turn))
                    .transition(reduceMotion ? .opacity : .asymmetric(insertion: .move(edge: .bottom), removal: .move(edge: .top)))
            }
            .offset(y: lag)
        }
        .clipped()
    }

    /// Dark enough under the frame number and the pause button for a white sky behind them.
    private var shade: some View {
        LinearGradient(
            stops: [
                .init(color: AurumColor.background.opacity(0.74), location: 0),
                .init(color: AurumColor.background.opacity(0.62), location: 0.1),
                .init(color: AurumColor.background.opacity(0), location: 0.3)
            ],
            startPoint: .top, endPoint: .bottom
        )
        .allowsHitTesting(false)
    }

    // MARK: Words

    private var caption: some View {
        VStack(alignment: .leading, spacing: Spacing.xs) {
            Text("SHOT ON FILM").aurumText(.label)
            HStack(alignment: .firstTextBaseline, spacing: Spacing.xs) {
                Text(look.name)
                    .aurumText(.display)
                    .lineLimit(1)
                    .minimumScaleFactor(0.7)
                    .aurumRisingText(delay: 0.25)
                if look.tier == .member { CrownBadge(size: 20) }
            }
            .id(look.id)
            .transition(.asymmetric(insertion: .identity, removal: .opacity.animation(.easeOut(duration: 0.15))))
            Button("Wear this look") { onWear(look) }
                .buttonStyle(GoldButtonStyle(compact: true))
                .padding(.top, Spacing.xxs)
                .accessibilityHint("Pick a photo to edit with this look")
                .accessibilityIdentifier("salon.start")
        }
        .padding(Spacing.l)
        .frame(maxWidth: .infinity, alignment: .leading)
        .captionShade()
    }

    /// The frame number, as printed along the edge of a roll.
    private var frameCounter: some View {
        Text(verbatim: String(format: "%02d", turn % looks.count + 1) + " / " + String(format: "%02d", looks.count))
            .font(AurumTextStyle.label.font.monospacedDigit())
            .tracking(1.5)
            .foregroundColor(AurumColor.textPrimary)
            .contentTransition(.numericText())
            .padding(Spacing.m)
            .accessibilityHidden(true)
    }

    private var pauseButton: some View {
        Button {
            isPaused.toggle()
            Haptics.detent()
        } label: {
            IconView(isPaused ? .play : .pause, size: 16, lineWidth: 1.8)
                .foregroundColor(AurumColor.textPrimary)
                .frame(width: Size.touch, height: Size.touch)
                .contentShape(Rectangle())
        }
        .buttonStyle(.pressable)
        .accessibilityLabel(isPaused ? String(localized: "Play the reel") : String(localized: "Pause the reel"))
    }
}

/// One frame in the gate. It arrives a little close and eases back to its
/// natural size for as long as it is on screen.
private struct ReelFrame: View {
    let gallery: SampleGallery
    let sample: SamplePhoto
    let look: LookRecipe
    let maxPixelSize: Int
    let drifts: Bool
    let duration: Double
    @State private var arrived = false

    var body: some View {
        SampleFrame(gallery: gallery, sample: sample, look: look, maxPixelSize: maxPixelSize)
            .scaleEffect(arrived || !drifts ? 1 : 1.14)
            .clipped()
            // The dark line between two frames, just above the picture: it is
            // only seen while the film moves.
            .overlay(alignment: .top) {
                AurumColor.background.frame(height: 12).offset(y: -12)
            }
            .onAppear {
                withAnimation(.timingCurve(0.16, 1, 0.3, 1, duration: duration + 1.4)) { arrived = true }
            }
    }
}
