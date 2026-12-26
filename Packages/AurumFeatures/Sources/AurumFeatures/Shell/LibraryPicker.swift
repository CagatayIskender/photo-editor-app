import PhotosUI
import SwiftUI
import AurumCore
import AurumDesign
import AurumServices

/// Apple's picker over the whole library, and what follows a pick: a photo
/// AURUM can't read in the library is copied in, perhaps from iCloud first.
/// That can take a while or fail, and both are said here.
struct LibraryPicker: View {
    let library: LivePhotoLibrary
    let files: MediaFiles
    let limit: Int?
    let accepts: MediaPickerView.Accepts
    let onDone: ([PickedMedia]) -> Void
    let onCancel: () -> Void

    private struct Batch: Identifiable {
        let id = UUID()
        let results: [PHPickerResult]
    }

    @State private var batch: Batch?
    @State private var taken: [PickedMedia] = []
    @State private var missing = 0
    /// Raised for a fresh picker; one that has answered can't be used again.
    @State private var attempt = 0
    @State private var isWaitShown = false

    private var isFinished: Bool { batch.map { taken.count + missing == $0.results.count } ?? false }

    var body: some View {
        ZStack {
            SystemPicker(limit: limit ?? 0, accepts: accepts) { results in
                if results.isEmpty { onCancel() } else { batch = Batch(results: results) }
            }
            .id(attempt)
            .ignoresSafeArea()
            .allowsHitTesting(batch == nil)
            .accessibilityHidden(isWaitShown)
            if let batch, isWaitShown {
                Group {
                    if isFinished { shortfall } else { waiting(for: batch) }
                }
                .padding(Spacing.xl)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .background(AurumColor.background.ignoresSafeArea())
                .transition(.opacity)
            }
        }
        .animation(Motion.respectingReduceMotion(Motion.velvet), value: isWaitShown)
        .task(id: batch?.id) { await take() }
        .task(id: batch?.id) {
            // Most picks are ready at once and need no waiting screen.
            guard batch != nil else { return }
            try? await Task.sleep(nanoseconds: 300_000_000)
            if !Task.isCancelled, !isFinished { isWaitShown = true }
        }
    }

    private func waiting(for batch: Batch) -> some View {
        let total = batch.results.count
        let done = taken.count + missing
        return VStack(spacing: Spacing.m) {
            GoldProgressRing(progress: total > 1 ? Double(done) / Double(total) : nil, size: 44)
            Text(total > 1 ? String(localized: "Fetching \(done + 1) of \(total)…") : String(localized: "Fetching from Photos…"))
                .aurumText(.body, color: AurumColor.textSecondary)
                .monospacedDigit()
            Button("Cancel", action: chooseAgain).buttonStyle(TextActionButtonStyle())
        }
        .accessibilityElement(children: .contain)
    }

    private var shortfall: some View {
        VStack(spacing: Spacing.m) {
            Text(missing == 1 ? String(localized: "One item couldn't be opened") : String(localized: "\(missing) items couldn't be opened"))
                .aurumText(.title)
            Text("If it is in iCloud, check your connection and try again.")
                .aurumText(.body, color: AurumColor.textSecondary)
            Button("Choose again", action: chooseAgain).buttonStyle(GoldButtonStyle(compact: true))
            if !taken.isEmpty {
                Button("Continue with the other \(taken.count)") { onDone(taken) }.buttonStyle(TextActionButtonStyle())
            }
        }
        .multilineTextAlignment(.center)
    }

    private func chooseAgain() {
        batch = nil
        taken = []
        missing = 0
        isWaitShown = false
        attempt += 1
    }

    /// Takes the picks in, one after another and in their order. Leaving the
    /// picker cancels this, and then nothing is handed over.
    private func take() async {
        guard let batch else { return }
        for result in batch.results {
            let item = try? await library.take(result, files: files)
            guard !Task.isCancelled else { return }
            if let item { taken.append(PickedMedia(item)) } else { missing += 1 }
        }
        guard missing == 0 else {
            isWaitShown = true
            return
        }
        onDone(taken)
        // Still here a moment later: the pick was not what was needed, and the picker is spent.
        try? await Task.sleep(nanoseconds: 1_500_000_000)
        if !Task.isCancelled { chooseAgain() }
    }
}

/// `PHPickerViewController` in SwiftUI. Answers with nothing when cancelled.
private struct SystemPicker: UIViewControllerRepresentable {
    let limit: Int
    let accepts: MediaPickerView.Accepts
    let onFinish: ([PHPickerResult]) -> Void

    func makeCoordinator() -> Coordinator { Coordinator(onFinish: onFinish) }

    func makeUIViewController(context: Context) -> PHPickerViewController {
        // With the shared library each pick names its Photos identifier. This asks for no permission.
        var configuration = PHPickerConfiguration(photoLibrary: .shared())
        configuration.filter = accepts == .photos ? .images : .any(of: [.images, .videos])
        configuration.selectionLimit = limit
        configuration.selection = .ordered
        configuration.preferredAssetRepresentationMode = .current
        let picker = PHPickerViewController(configuration: configuration)
        picker.delegate = context.coordinator
        return picker
    }

    func updateUIViewController(_ picker: PHPickerViewController, context: Context) {
        context.coordinator.onFinish = onFinish
    }

    final class Coordinator: NSObject, PHPickerViewControllerDelegate {
        var onFinish: ([PHPickerResult]) -> Void

        init(onFinish: @escaping ([PHPickerResult]) -> Void) {
            self.onFinish = onFinish
        }

        func picker(_ picker: PHPickerViewController, didFinishPicking results: [PHPickerResult]) {
            onFinish(results)
        }
    }
}
