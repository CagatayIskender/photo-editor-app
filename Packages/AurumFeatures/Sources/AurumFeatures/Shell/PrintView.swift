import AVKit
import SwiftUI
import AurumCore
import AurumDesign
import AurumServices

/// A finished print up close: share it, take the edit up again, or give another photo the same look.
struct PrintView: View {
    @ObservedObject var app: AppModel
    let print: PrintSummary
    @State private var confirmEdit: UUID?
    @State private var isReading = false
    @State private var shared: SharedPrint?
    @State private var playing: PlayedPrint?

    private var record: PrintRecord { print.record }
    private var canEdit: Bool {
        app.drafts.contains { $0.id == record.documentID } || app.videoDrafts.contains { $0.id == record.documentID }
            || app.atelierDrafts.contains { $0.id == record.documentID }
    }
    private var shape: CGFloat {
        min(max(CGFloat(record.width) / CGFloat(max(record.height, 1)), 0.4), 2.5)
    }

    var body: some View {
        VStack(spacing: 0) {
            HStack {
                IconButton(.close, label: String(localized: "Close")) { app.openPrint = nil }
                Spacer()
                if record.assetID != nil {
                    IconButton(.share, label: String(localized: "Share"), isEnabled: !isReading, action: share)
                        .accessibilityIdentifier("print.share")
                }
                Button { confirmEdit = app.removePrint(print) } label: {
                    Image(systemName: "trash").font(.system(size: 18, weight: .light))
                        .foregroundColor(AurumColor.textPrimary)
                        .frame(width: Size.touch, height: Size.touch)
                        .contentShape(Rectangle())
                }
                .accessibilityLabel("Remove from the Vault")
            }
            .padding(Spacing.xs)
            StoredPicture(url: print.thumbnailURL, maxPixelSize: 720)
                .aspectRatio(shape, contentMode: .fit)
                .overlay {
                    if isReading {
                        GoldProgressRing(progress: nil, size: 36)
                    } else if record.kind == PrintRecord.video, record.assetID != nil {
                        playButton
                    }
                }
                .padding(record.window == nil ? 9 : 0)
                .background(AurumColor.textPrimary)
                .clipShape(RoundedRectangle(cornerRadius: record.window == nil ? 3 : 0))
                .aurumEntrance(0, distance: 40)
                .padding(.horizontal, Spacing.l)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            VStack(alignment: .leading, spacing: Spacing.s) {
                Text(app.title(of: record)).aurumText(.title).accessibilityAddTraits(.isHeader)
                Text(record.createdAt.formatted(date: .long, time: .omitted)).aurumText(.body, color: AurumColor.textSecondary)
                if canEdit {
                    Button("Edit again") { app.editPrint(print) }.buttonStyle(GoldButtonStyle())
                }
                if let look = record.lookID.flatMap({ app.catalog.look(id: $0) }) {
                    Button("New photo, same look") {
                        app.openPrint = nil
                        app.startCreating(withLook: look.id)
                    }
                    .buttonStyle(GlassButtonStyle())
                }
            }
            .frame(maxWidth: RegularLayout.sheetMaxWidth, alignment: .leading)
            .padding(Spacing.l)
            .aurumEntrance(1)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(AurumColor.background.ignoresSafeArea())
        .accessibilityAddTraits(.isModal)
        .alert("Remove the print and its edit?", isPresented: Binding(
            get: { confirmEdit != nil },
            set: { if !$0 { confirmEdit = nil } }
        ), presenting: confirmEdit) { edit in
            Button("Remove", role: .destructive) { confirmEdit = app.removePrint(print, confirmedEdit: edit) }
            Button("Cancel", role: .cancel) {}
        } message: { _ in
            if record.kind == PrintRecord.video {
                Text("The saved video stays in your gallery. You will lose the editable project after Undo expires.")
            } else {
                Text("The saved photo stays in your gallery. You will lose the editable project after Undo expires.")
            }
        }
        .sheet(item: $shared) { ShareSheet(file: $0.file).presentationDetents([.medium, .large]) }
        .fullScreenCover(item: $playing) { PrintPlayer(player: $0.player) }
    }

    private var playButton: some View {
        Button(action: play) {
            Image(systemName: "play.fill").font(.system(size: 24))
                .foregroundColor(AurumColor.accent)
                .frame(width: 64, height: 64)
                .background(Circle().fill(AurumColor.background.opacity(0.66)))
                .contentShape(Circle())
        }
        .buttonStyle(.pressable)
        .accessibilityLabel("Play")
        .accessibilityIdentifier("print.play")
    }

    private func share() {
        read { if let file = await app.file(of: record) { shared = SharedPrint(file: file) } }
    }

    private func play() {
        read { if let asset = await app.video(of: record) { playing = PlayedPrint(player: AVPlayer(playerItem: AVPlayerItem(asset: asset))) } }
    }

    /// The original can take a while: it may have to come from iCloud first.
    private func read(_ work: @escaping () async -> Void) {
        guard !isReading else { return }
        isReading = true
        Task {
            await work()
            isReading = false
        }
    }
}

private struct SharedPrint: Identifiable {
    let file: URL
    var id: URL { file }
}

private struct PlayedPrint: Identifiable {
    let id = UUID()
    let player: AVPlayer
}

/// The system's share sheet for one file.
private struct ShareSheet: UIViewControllerRepresentable {
    let file: URL

    func makeUIViewController(context: Context) -> UIActivityViewController {
        UIActivityViewController(activityItems: [file], applicationActivities: nil)
    }

    func updateUIViewController(_ controller: UIActivityViewController, context: Context) {}
}

/// A finished video on the whole screen, in the system's player.
private struct PrintPlayer: View {
    let player: AVPlayer
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        VStack(spacing: 0) {
            HStack {
                IconButton(.close, label: String(localized: "Close")) { dismiss() }
                Spacer()
            }
            .padding(Spacing.xs)
            VideoPlayer(player: player)
        }
        .background(Color.black.ignoresSafeArea())
        .onAppear { player.play() }
        .onDisappear { player.pause() }
        .preferredColorScheme(.dark)
    }
}
