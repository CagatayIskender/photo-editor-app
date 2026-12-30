import SwiftUI
import AurumCore
import AurumDesign
import AurumServices

extension AppModel {
    /// What a print is called: its look, or what kind of picture it is.
    func title(of record: PrintRecord) -> String {
        if let id = record.lookID, let look = catalog.look(id: id) { return look.name }
        switch record.kind {
        case PrintRecord.collage: return String(localized: "Collage")
        case PrintRecord.carousel: return String(localized: "Carousel")
        case PrintRecord.video: return String(localized: "Video")
        default: return String(localized: "Untitled edit")
        }
    }
}

/// "14 prints".
func printCount(_ count: Int) -> String {
    count == 1 ? String(localized: "1 print") : String(localized: "\(count) prints")
}

extension MonthStamp {
    /// "December", or "December 2025" when it is not this year.
    var name: String {
        let calendar = Calendar(identifier: .gregorian)
        guard let date = calendar.date(from: DateComponents(year: year, month: month, day: 15)) else { return "" }
        let formatter = DateFormatter()
        formatter.calendar = calendar
        formatter.dateFormat = year == calendar.component(.year, from: Date()) ? "LLLL" : "LLLL yyyy"
        let name = formatter.string(from: date)
        return name.prefix(1).uppercased(with: formatter.locale) + name.dropFirst()
    }
}

/// A video's length on its picture.
struct DurationMark: View {
    let seconds: Double

    var body: some View {
        HStack(spacing: 3) {
            Image(systemName: "play.fill").font(.system(size: 8))
            Text(verbatim: VideoEditorView.timecode(seconds)).font(AurumTextStyle.caption.font).monospacedDigit()
        }
        .foregroundColor(AurumColor.textPrimary)
        .padding(.leading, 6)
        .padding(.trailing, 8)
        .padding(.vertical, 3)
        .background(Capsule().fill(AurumColor.background.opacity(0.66)))
        .accessibilityHidden(true)
    }
}

/// The edit the user left, large, with one way back into it.
struct ContinueHero: View {
    @ObservedObject var app: AppModel
    let work: UnfinishedWork
    let height: CGFloat

    private var leftText: LocalizedStringKey {
        switch work.kind {
        case .photo: return "The frame you left"
        case .video: return "The video you left"
        case .collage, .carousel, .depthMotion: return "The work you left"
        }
    }

    var body: some View {
        Button { app.open(work) } label: {
            // The words set the size, so the picture grows with them at the largest text sizes.
            WordsAndAction(alignment: .bottom) {
                VStack(alignment: .leading, spacing: 4) {
                    Text(leftText).aurumText(.body)
                    Text(work.title).aurumText(.display).lineLimit(2).minimumScaleFactor(0.7)
                }
                .multilineTextAlignment(.leading)
            } action: {
                Text("Continue")
                    .aurumText(.headline, color: AurumColor.onAccent)
                    .padding(.horizontal, 18)
                    .padding(.vertical, 6)
                    .frame(minHeight: 40)
                    .background(Capsule().fill(AurumColor.accent))
            }
            .padding(20)
            .frame(maxWidth: .infinity, alignment: .leading)
            .captionShade()
            .frame(maxWidth: .infinity, minHeight: height, alignment: .bottomLeading)
            .background {
                StoredPicture(url: work.thumbnailURL, maxPixelSize: 1080, version: "\(app.sharpened.contains(work.id))|\(work.modifiedAt.timeIntervalSince1970)|\(work.thumbnailURL != nil)|\(work.isPictureBehind)")
                    .modifier(Settling())
            }
            .overlay(alignment: .topLeading) {
                if let duration = work.duration { DurationMark(seconds: duration).padding(Spacing.s) }
            }
            .clipShape(RoundedRectangle(cornerRadius: Radius.card))
        }
        .buttonStyle(PressableStyle(scale: 0.985))
        .accessibilityElement(children: .combine)
        .accessibilityIdentifier("salon.continue")
        // Drafts saved by earlier versions are too small for this size.
        .task(id: work.id) { await app.sharpenDraft(id: work.id) }
    }
}

/// Words with their button beside them, or below them once large text would squeeze them.
private struct WordsAndAction<Words: View, Action: View>: View {
    let alignment: VerticalAlignment
    @ViewBuilder let words: () -> Words
    @ViewBuilder let action: () -> Action
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        if typeSize >= .xxxLarge {
            VStack(alignment: .leading, spacing: Spacing.s) { words(); action() }
        } else {
            HStack(alignment: alignment, spacing: Spacing.s) {
                words()
                Spacer(minLength: 0)
                action().fixedSize()
            }
        }
    }
}

/// Arrives a little close and eases back to rest.
private struct Settling: ViewModifier {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var arrived = false

    func body(content: Content) -> some View {
        content
            .scaleEffect(arrived || reduceMotion || !Motion.loopsEnabled ? 1 : 1.1)
            .clipped()
            .onAppear { withAnimation(.timingCurve(0.16, 1, 0.3, 1, duration: 3.2)) { arrived = true } }
    }
}

/// With nothing unfinished, the newest print stands here on its paper.
struct LatestPrint: View {
    @ObservedObject var app: AppModel
    let print: PrintSummary

    private var shape: CGFloat {
        min(max(CGFloat(print.record.photoRatio), 1), 1.6)
    }

    var body: some View {
        VStack(spacing: 0) {
            Button { app.openPrint = print } label: {
                StoredPicture(url: print.thumbnailURL, maxPixelSize: 720, window: print.record.window)
                    .aspectRatio(shape, contentMode: .fit)
            }
            .buttonStyle(PressableStyle(scale: 0.99))
            .accessibilityLabel("Print, \(app.title(of: print.record))")
            WordsAndAction(alignment: .center) {
                VStack(alignment: .leading, spacing: 2) {
                    Text("Your latest print").aurumText(.caption, color: AurumColor.bronze)
                    Text(app.title(of: print.record)).aurumText(.title, color: AurumColor.onAccent).lineLimit(2).minimumScaleFactor(0.7)
                }
            } action: {
                if let look = print.record.lookID.flatMap({ app.catalog.look(id: $0) }) {
                    Button("Use it again") { app.startCreating(withLook: look.id) }
                        .buttonStyle(GoldButtonStyle(compact: true))
                        .accessibilityHint("Pick a photo to edit with this look")
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.leading, 8)
            .padding(.trailing, 4)
            .padding(.top, 14)
            .padding(.bottom, 8)
        }
        .padding(10)
        .background(AurumColor.textPrimary)
        .clipShape(RoundedRectangle(cornerRadius: 4))
    }
}

/// A row of the user's own pictures with a way into the Vault.
struct OwnShelf<Content: View>: View {
    let title: LocalizedStringKey
    let onVault: () -> Void
    @ViewBuilder let content: () -> Content

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack {
                Text(title).aurumText(.title).accessibilityAddTraits(.isHeader)
                Spacer()
                Button(action: onVault) {
                    Text("Vault").aurumText(.headline, color: AurumColor.accent).frame(minWidth: Size.touch, minHeight: Size.touch, alignment: .trailing)
                }
                .buttonStyle(.pressable)
            }
            .padding(.horizontal, Spacing.m)
            ScrollView(.horizontal, showsIndicators: false) {
                LazyHStack(alignment: .top, spacing: 9, content: content)
                    .padding(.horizontal, Spacing.m)
            }
        }
    }
}

/// A finished print, square-cornered like paper.
struct PrintTile: View {
    @ObservedObject var app: AppModel
    let print: PrintSummary

    var body: some View {
        Button { app.openPrint = print } label: {
            StoredPicture(url: print.thumbnailURL, maxPixelSize: 360, window: print.record.window)
                .aspectRatio(0.8, contentMode: .fit)
        }
        .buttonStyle(.pressable)
        .accessibilityLabel("Print, \(app.title(of: print.record))")
    }
}

/// An unfinished edit's picture, title and age.
struct DraftTile: View {
    let work: UnfinishedWork

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            StoredPicture(url: work.thumbnailURL, maxPixelSize: 400, version: "\(work.modifiedAt.timeIntervalSince1970)|\(work.isPictureBehind)")
                .aspectRatio(0.8, contentMode: .fit)
                .clipShape(RoundedRectangle(cornerRadius: Radius.thumbnail))
                .overlay(RoundedRectangle(cornerRadius: Radius.thumbnail).stroke(AurumColor.hairline, lineWidth: 0.5))
                .overlay(alignment: .bottomLeading) {
                    if let duration = work.duration { DurationMark(seconds: duration).padding(6) }
                }
            Text(work.title).aurumText(.caption).lineLimit(1)
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("Draft, \(work.title)")
        .accessibilityAddTraits(.isButton)
    }
}

/// Offers the month's print once the month is over, until it has been opened.
struct MonthCard: View {
    @ObservedObject var app: AppModel
    let sheet: MonthlySheet

    var body: some View {
        Button { app.showMonth(sheet.month) } label: {
            HStack(spacing: Spacing.m) {
                MonthlySheetPicture(app: app, sheet: sheet, maxPixelSize: 160)
                    .frame(width: 92)
                    .rotationEffect(.degrees(-3))
                VStack(alignment: .leading, spacing: 4) {
                    Text("Your \(sheet.month.name) print is ready").aurumText(.title).multilineTextAlignment(.leading)
                    Text(app.line(for: sheet)).aurumText(.body, color: AurumColor.textSecondary)
                    Text("See it and share it").aurumText(.headline, color: AurumColor.accent).padding(.top, 6)
                }
                Spacer(minLength: 0)
            }
            .padding(Spacing.m)
            .background(RoundedRectangle(cornerRadius: Radius.card).fill(AurumColor.surface))
        }
        .buttonStyle(PressableStyle(scale: 0.985))
        .accessibilityElement(children: .combine)
    }
}
