import SwiftUI
import AurumCore
import AurumDesign
import AurumServices

/// A finished print up close: take the edit up again, or give another photo the same look.
struct PrintView: View {
    @ObservedObject var app: AppModel
    let print: PrintSummary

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
                Button { app.removePrint(print) } label: {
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
                .padding(9)
                .background(AurumColor.textPrimary)
                .clipShape(RoundedRectangle(cornerRadius: 3))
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
    }
}
