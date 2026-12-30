import SwiftUI
import AurumCore
import AurumDesign
import AurumRender

/// A photo in its finish, ready to show.
struct FinishProof {
    let finish: PrintFinish
    let picture: CGImage
    /// Where the photo itself is in `picture`.
    let window: NormalizedRect
}

extension PrintFinish {
    var label: String {
        switch self {
        case .plain: return String(localized: "Photo")
        case .paper: return String(localized: "Paper")
        case .instant: return String(localized: "Instant")
        case .film: return String(localized: "Film")
        }
    }
}

extension DateStamp {
    /// The day written the way it is where the person lives.
    static func local(_ day: CalendarDay) -> DateStamp {
        let pattern = DateFormatter.dateFormat(fromTemplate: "yMd", options: 0, locale: .current) ?? ""
        var calendar = Calendar(identifier: .gregorian)
        calendar.locale = .current
        let parts = DateComponents(year: day.year, month: day.month, day: day.day)
        let formatter = DateFormatter()
        formatter.calendar = calendar
        formatter.locale = .current
        formatter.dateStyle = .long
        formatter.timeStyle = .none
        // Some cameras write days that do not exist, such as 31 June.
        let words: String
        if parts.isValidDate(in: calendar), let date = calendar.date(from: parts) {
            words = formatter.string(from: date)
        } else {
            words = String(format: "%d-%02d-%02d", day.year, day.month, day.day)
        }
        return DateStamp(day: day, order: DateStamp.order(pattern: pattern), words: words)
    }
}

/// Draws one photo in the chosen finish and hands it on. The last one stays until the next is ready.
struct Proofing: ViewModifier {
    struct Key: Equatable {
        let photo: ObjectIdentifier?
        let finish: PrintFinish
        let isMarked: Bool
        let hasDate: Bool
        let day: CalendarDay?
    }

    @ObservedObject var model: ExportViewModel
    let photo: CGImage?
    let document: EditDocument
    let finish: PrintFinish
    let isMarked: Bool
    @Binding var proof: FinishProof?

    func body(content: Content) -> some View {
        content.task(id: Key(photo: photo.map { ObjectIdentifier($0) }, finish: finish, isMarked: isMarked, hasDate: model.hasDate, day: model.day)) {
            guard let photo, let next = await model.finished(photo, of: document, finish: finish, isMarked: isMarked), !Task.isCancelled else { return }
            proof = next
        }
    }
}

/// The print as it will be saved. When the finish changes, the old paper slips
/// back behind the photo and the new one comes out from under it, while the
/// photo settles into its new place.
struct FinishStage: View {
    @ObservedObject var model: ExportViewModel
    let photo: CGImage?
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var proof: FinishProof?
    @State private var before: FinishProof?
    @State private var now: FinishProof?
    @State private var start: CGRect?
    /// Counts the changes; the drawing runs from one number to the next.
    @State private var step: Double = 0
    @State private var place = PhotoPlace()

    var body: some View {
        ZStack {
            if let now {
                FinishCanvas(at: step, step: step, before: before, now: now, start: start, place: place)
            } else {
                SkeletonBlock(cornerRadius: 3)
            }
        }
        .modifier(Proofing(model: model, photo: photo, document: model.document, finish: model.finish, isMarked: model.isMarked, proof: $proof))
        .onChange(of: proof.map { ObjectIdentifier($0.picture) }) { _ in show() }
        .accessibilityElement(children: .ignore)
        .accessibilityAddTraits(.isImage)
        .accessibilityLabel(model.finish == .plain ? String(localized: "Your photo") : String(localized: "Your photo: \(model.finish.label)"))
    }

    private func show() {
        guard let proof else { return }
        let moves = now != nil && now?.finish != proof.finish && !reduceMotion
        before = moves ? now : nil
        start = moves ? place.rect : nil
        now = proof
        if moves {
            withAnimation(Motion.settle) { step += 1 }
        }
    }
}

/// Where the photo was last drawn, so an interrupted change goes on from there.
private final class PhotoPlace {
    var rect: CGRect?
}

private struct FinishCanvas: View, Animatable {
    var at: Double
    let step: Double
    let before: FinishProof?
    let now: FinishProof
    let start: CGRect?
    let place: PhotoPlace

    var animatableData: Double {
        get { at }
        set { at = newValue }
    }

    var body: some View {
        Canvas { context, size in
            let t = min(max(1 - (step - at), 0), 1)
            let end = Self.photo(of: now, in: size)
            let photo = start.map { Self.mix($0, end, t) } ?? end
            place.rect = photo
            if let before, t < 0.5 { Self.draw(before, photo: photo, out: 1 - t / 0.5, in: context) }
            Self.draw(now, photo: photo, out: max(0, (t - 0.15) / 0.85), in: context)
        }
    }

    /// Where the photo itself lands when the whole print is as large as fits.
    private static func photo(of proof: FinishProof, in room: CGSize) -> CGRect {
        let scale = min(room.width / CGFloat(proof.picture.width), room.height / CGFloat(proof.picture.height))
        let w = CGFloat(proof.picture.width) * scale, h = CGFloat(proof.picture.height) * scale
        let n = proof.window
        return CGRect(x: (room.width - w) / 2 + w * n.x, y: (room.height - h) / 2 + h * n.y, width: w * n.width, height: h * n.height)
    }

    /// One proof and how much of its paper is out: 0 shows the photo alone, 1 the whole print.
    private static func draw(_ proof: FinishProof, photo: CGRect, out: Double, in context: GraphicsContext) {
        let w = photo.width / proof.window.width, h = photo.height / proof.window.height
        let whole = CGRect(x: photo.minX - w * proof.window.x, y: photo.minY - h * proof.window.y, width: w, height: h)
        var context = context
        context.clip(to: Path(mix(photo, whole, out)))
        context.draw(Image(decorative: proof.picture, scale: 1), in: whole)
    }

    private static func mix(_ a: CGRect, _ b: CGRect, _ t: Double) -> CGRect {
        func m(_ x: CGFloat, _ y: CGFloat) -> CGFloat { x + (y - x) * CGFloat(t) }
        return CGRect(x: m(a.minX, b.minX), y: m(a.minY, b.minY), width: m(a.width, b.width), height: m(a.height, b.height))
    }
}

/// The finishes side by side on the person's own photo. One tap chooses.
struct FinishPicker: View {
    @ObservedObject var model: ExportViewModel
    let photo: CGImage?
    let document: EditDocument
    let isMarked: Bool
    var height: CGFloat = 60
    /// The tiles need far fewer pixels than the stage.
    @State private var small: CGImage?

    var body: some View {
        HStack(spacing: 6) {
            ForEach(PrintFinish.allCases, id: \.self) { finish in
                FinishTile(model: model, photo: small, document: document, isMarked: isMarked, finish: finish, height: height)
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityLabel("Print finish")
        .task(id: photo.map { ObjectIdentifier($0) }) { small = photo.flatMap { FinishPainter.small($0, longest: 260) } }
    }
}

private struct FinishTile: View {
    @ObservedObject var model: ExportViewModel
    let photo: CGImage?
    let document: EditDocument
    let isMarked: Bool
    let finish: PrintFinish
    let height: CGFloat
    @State private var proof: FinishProof?

    private var isOn: Bool { model.finish == finish }

    var body: some View {
        Button {
            guard !isOn else { return }
            Haptics.detent()
            withAnimation(Motion.respectingReduceMotion(Motion.atelier)) { model.finish = finish }
        } label: {
            VStack(spacing: 6) {
                ZStack {
                    if let proof { Image(decorative: proof.picture, scale: 1).resizable().interpolation(.high).scaledToFit() }
                }
                .frame(maxWidth: .infinity, minHeight: height, maxHeight: height)
                Text(finish.label).aurumText(.caption, color: isOn ? AurumColor.accent : AurumColor.textSecondary)
                    .lineLimit(1).minimumScaleFactor(0.7)
            }
            .padding(.horizontal, 4)
            .padding(.vertical, Spacing.xs)
            .overlay { RoundedRectangle(cornerRadius: 10).strokeBorder(AurumColor.accent, lineWidth: 1.5).opacity(isOn ? 1 : 0) }
            .contentShape(Rectangle())
        }
        .buttonStyle(.pressable)
        .accessibilityLabel(finish.label)
        .accessibilityAddTraits(isOn ? .isSelected : [])
        .accessibilityIdentifier("finish.\(finish.rawValue)")
        .modifier(Proofing(model: model, photo: photo, document: document, finish: finish, isMarked: isMarked, proof: $proof))
    }
}

/// The date on or off, with the date itself. A photo that has none says so instead of getting a made-up one.
struct DateRow: View {
    @ObservedObject var model: ExportViewModel

    var body: some View {
        Toggle(isOn: Binding(get: { model.hasDate && model.day != nil }, set: { model.hasDate = $0; Haptics.detent() })) {
            VStack(alignment: .leading, spacing: 0) {
                Text("Date stamp").aurumText(.body, color: model.day != nil || !model.knowsDay ? AurumColor.textPrimary : AurumColor.textTertiary)
                if let day = model.day {
                    Text(DateStamp.local(day).words).aurumText(.caption, color: AurumColor.textTertiary)
                } else if model.knowsDay {
                    Text("This photo doesn't say when it was taken").aurumText(.caption, color: AurumColor.textTertiary)
                }
            }
        }
        .tint(AurumColor.accent)
        .disabled(model.day == nil)
        .frame(minHeight: 48)
    }
}
