import SwiftUI
import AurumCore
import AurumDesign

/// The first screen: what film does to a photo, and one button that asks for
/// the person's own. The photo opens on its six frames, and the frame they
/// keep is what AURUM learns their taste from.
struct OnboardingView: View {
    @ObservedObject var app: AppModel
    @State private var appeared = false
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        GeometryReader { geo in
            VStack(alignment: .leading, spacing: 0) {
                BeforeAfterStage(gallery: app.gallery, sample: .yellowCar, look: app.catalog.welcomeLook)
                    .frame(minHeight: geo.size.height * 0.28)
                // Large text on a small phone scrolls under a picture that keeps some room.
                ViewThatFits(in: .vertical) {
                    words
                    ScrollView { words }
                }
                .layoutPriority(1)
            }
        }
        .background(AurumColor.background.ignoresSafeArea())
        .onAppear { appeared = true }
    }

    private var words: some View {
        VStack(alignment: .leading, spacing: Spacing.s) {
            Text("Give us a photo,\nwe'll put it on film.")
                .aurumText(.display)
                .fixedSize(horizontal: false, vertical: true)
                .reveal(0, shown: appeared, reduceMotion: reduceMotion)
            Text("You'll see six frames. Pick one and you're done.")
                .aurumText(.body, color: AurumColor.textSecondary)
                .fixedSize(horizontal: false, vertical: true)
                .reveal(1, shown: appeared, reduceMotion: reduceMotion)
            Button("Choose a photo") { app.startCreating() }
                .buttonStyle(GoldButtonStyle())
                .accessibilityIdentifier("onboarding.primary")
                .padding(.top, Spacing.l)
                .reveal(2, shown: appeared, reduceMotion: reduceMotion)
            footer
                .frame(maxWidth: .infinity)
        }
        .padding(.horizontal, Spacing.l)
        .padding(.bottom, Spacing.xs)
    }

    /// The promise and the way past it, on one line where they fit.
    private var footer: some View {
        ViewThatFits(in: .horizontal) {
            HStack(spacing: Spacing.s) { promise; lookAround }
            VStack(spacing: 0) { promise; lookAround }
        }
    }

    private var promise: some View {
        Text("Your photo never leaves your phone.")
            .aurumText(.caption, color: AurumColor.textSecondary)
            .fixedSize(horizontal: false, vertical: true)
    }

    private var lookAround: some View {
        Button { app.completeOnboarding() } label: {
            Text("Look around first")
                .aurumText(.caption, color: AurumColor.accent)
                .frame(minHeight: Size.touch)
                .contentShape(Rectangle())
        }
        .buttonStyle(.pressable)
        .accessibilityIdentifier("onboarding.skip")
    }
}

private extension View {
    /// Fades and lifts the view in when `shown` turns true, staggered by `index`.
    func reveal(_ index: Int, shown: Bool, reduceMotion: Bool) -> some View {
        self
            .opacity(shown ? 1 : 0)
            .offset(y: shown || reduceMotion ? 0 : 14)
            .animation(
                reduceMotion ? Animation.easeOut(duration: 0.2) : Motion.settle.delay(0.06 + Double(index) * 0.05),
                value: shown
            )
    }
}
