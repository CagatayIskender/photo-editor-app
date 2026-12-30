import SwiftUI
import AurumCore
import AurumDesign
import AurumServices

extension AurumColor {
    /// Bronze that stays readable on the ivory print.
    static let bronze = Color(hex: "#7A5C22")
    /// The warm dark a print lies on.
    static let tableTop = Color(hex: "#1A1712")
}

extension AppModel {
    /// "14 prints, mostly Night Bus."
    func line(for sheet: MonthlySheet) -> String {
        if let look = sheet.topLookID.flatMap({ catalog.look(id: $0) }) {
            return String(localized: "\(sheet.count) prints, mostly \(look.name).")
        }
        return printCount(sheet.count) + "."
    }
}

/// The printed sheet itself, laid out for a 353 pt width: the same drawing on
/// screen and in the shared file.
struct MonthlySheetPaper: View {
    static let width: CGFloat = 353
    private static let margin: CGFloat = 20
    private static let gap = 6.0

    let sheet: MonthlySheet
    let line: String
    let brandName: String
    /// Matches the sheet's frames; a missing one stays a pale rectangle.
    let pictures: [CGImage?]
    /// How far each frame has come up, 0 to 1.
    var developed: (Int) -> Double = { _ in 1 }

    private static func slots(_ sheet: MonthlySheet) -> [MonthlySheet.Slot] {
        MonthlySheet.slots(sheet.frames.count, gap: gap / Double(width - 2 * margin))
    }

    static func height(_ sheet: MonthlySheet) -> CGFloat {
        128 + (width - 2 * margin) * CGFloat(slots(sheet).map { $0.y + $0.height }.max() ?? 0)
    }

    var body: some View {
        let inner = Self.width - 2 * Self.margin
        let slots = Self.slots(sheet)
        VStack(alignment: .leading, spacing: 0) {
            HStack(alignment: .firstTextBaseline) {
                Text(sheet.month.name)
                    .font(.custom(Brand.current.fonts.display, fixedSize: 34))
                    .foregroundColor(AurumColor.onAccent)
                    .lineLimit(1)
                    .minimumScaleFactor(0.5)
                Spacer(minLength: 12)
                Text(verbatim: brandName)
                    .font(.custom(Brand.current.fonts.textMedium, fixedSize: 11))
                    .tracking(1.5)
                    .foregroundColor(AurumColor.bronze)
            }
            .frame(height: 68 - 10, alignment: .bottom)
            .padding(.bottom, 10)
            ZStack(alignment: .topLeading) {
                ForEach(slots.indices, id: \.self) { i in
                    let slot = slots[i]
                    frame(i)
                        .frame(width: inner * CGFloat(slot.width), height: inner * CGFloat(slot.height))
                        .clipped()
                        .offset(x: inner * CGFloat(slot.x), y: inner * CGFloat(slot.y))
                }
            }
            .frame(width: inner, height: Self.height(sheet) - 128, alignment: .topLeading)
            Text(verbatim: line)
                .font(.custom(Brand.current.fonts.displayItalic, fixedSize: 21))
                .foregroundColor(AurumColor.onAccent)
                .lineLimit(1)
                .minimumScaleFactor(0.5)
                .frame(height: 60)
        }
        .padding(.horizontal, Self.margin)
        .frame(width: Self.width, height: Self.height(sheet), alignment: .topLeading)
        .background(AurumColor.textPrimary)
    }

    private func frame(_ i: Int) -> some View {
        Color(hex: "#E4DCCE").overlay {
            if pictures.indices.contains(i), let picture = pictures[i] {
                Image(decorative: picture, scale: 1).resizable().scaledToFill()
                    .aurumDeveloping(developed(i))
                    .opacity(developed(i) > 0 ? 1 : 0)
            }
        }
    }
}

/// The sheet at any width. With `animated`, its frames develop one after another.
struct MonthlySheetPicture: View {
    @ObservedObject var app: AppModel
    let sheet: MonthlySheet
    let maxPixelSize: Int
    var animated = false
    var onLoaded: ([CGImage?]) -> Void = { _ in }

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var pictures: [CGImage?] = []
    @State private var shownFrames = 0

    var body: some View {
        let develops = animated && !reduceMotion && Motion.loopsEnabled
        let height = MonthlySheetPaper.height(sheet)
        GeometryReader { geo in
            MonthlySheetPaper(sheet: sheet, line: app.line(for: sheet), brandName: app.deps.brand.appName, pictures: pictures) { i in
                !develops || i < shownFrames ? 1 : 0
            }
            .scaleEffect(geo.size.width / MonthlySheetPaper.width, anchor: .topLeading)
        }
        .aspectRatio(MonthlySheetPaper.width / height, contentMode: .fit)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(sheet.month.name + ", " + app.line(for: sheet))
        .task(id: sheet) {
            pictures = await app.pictures(for: sheet, maxPixelSize: maxPixelSize)
            onLoaded(pictures)
            guard develops else { return }
            shownFrames = 0
            try? await Task.sleep(nanoseconds: 350_000_000)
            for i in sheet.frames.indices {
                guard !Task.isCancelled else { return }
                withAnimation(Motion.settle) { shownFrames = i + 1 }
                try? await Task.sleep(nanoseconds: 130_000_000)
            }
        }
    }
}

extension AppModel {
    func pictures(for sheet: MonthlySheet, maxPixelSize: Int) async -> [CGImage?] {
        let kept = Dictionary(prints.map { ($0.id, $0) }, uniquingKeysWith: { first, _ in first })
        var out: [CGImage?] = []
        for frame in sheet.frames {
            guard let print = kept[frame.id], let url = print.thumbnailURL else { out.append(nil); continue }
            out.append(await StoredPictures.load(url, maxPixelSize: maxPixelSize, window: print.record.window))
        }
        return out
    }
}

/// One month's print on its own page, with a single button that shares it.
struct MonthlySheetView: View {
    @ObservedObject var app: AppModel
    let sheet: MonthlySheet

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var arrived = false
    @State private var file: URL?
    @State private var failed = false

    var body: some View {
        ScrollView(showsIndicators: false) {
            MonthlySheetPicture(app: app, sheet: sheet, maxPixelSize: 720, animated: true) { pictures in
                file = write(pictures)
                failed = file == nil
            }
            .shadow(color: .black.opacity(0.45), radius: 24, y: 14)
            .rotationEffect(.degrees(arrived || reduceMotion ? 0 : -2.5))
            .offset(y: arrived || reduceMotion ? 0 : 120)
            .opacity(arrived ? 1 : 0)
            .frame(maxWidth: 460)
            .frame(maxWidth: .infinity)
            .padding(.horizontal, 20)
            .padding(.top, 72)
            .padding(.bottom, 28)
        }
        // A sheet taller than the screen scrolls; the button stays in reach.
        .safeAreaInset(edge: .bottom) {
            share
                .frame(maxWidth: 460)
                .frame(maxWidth: .infinity)
                .padding(.horizontal, 20)
                .padding(.vertical, Spacing.s)
                .background(AurumColor.tableTop.ignoresSafeArea())
        }
        .background(AurumColor.tableTop.ignoresSafeArea())
        .overlay(alignment: .topLeading) {
            IconButton(.close, label: String(localized: "Close")) { app.closeMonth() }.padding(Spacing.xs)
        }
        .onAppear { withAnimation(reduceMotion ? .easeOut(duration: 0.2) : Motion.coast) { arrived = true } }
        .accessibilityAddTraits(.isModal)
    }

    @ViewBuilder
    private var share: some View {
        if let file {
            ShareLink(item: file) { Text("Share the print") }
                .buttonStyle(GoldButtonStyle())
                .accessibilityIdentifier("month.share")
        } else if failed {
            Text("The export didn't finish. Please try again.").aurumText(.body, color: AurumColor.textSecondary)
        } else {
            GoldProgressRing(progress: nil).frame(height: Size.primaryButtonHeight)
        }
    }

    /// Draws the sheet at 1412 pixels wide into the caches folder.
    @MainActor
    private func write(_ pictures: [CGImage?]) -> URL? {
        let paper = MonthlySheetPaper(sheet: sheet, line: app.line(for: sheet), brandName: app.deps.brand.appName, pictures: pictures)
        let renderer = ImageRenderer(content: paper)
        renderer.scale = 4
        renderer.isOpaque = true
        guard let data = renderer.uiImage?.jpegData(compressionQuality: 0.93) else { return nil }
        let url = FileManager.default.temporaryDirectory
            .appendingPathComponent(String(format: "AURUM_%04d-%02d.jpg", sheet.month.year, sheet.month.month))
        do {
            try data.write(to: url, options: .atomic)
            return url
        } catch {
            return nil
        }
    }
}
