import SwiftUI
import UIKit
import AurumCore
import AurumDesign

/// A collection as a film poster: the person's own photo in the look that says
/// most about it, lettered and framed in the manner of the collection. The
/// drawing is in hundredths of the poster's width, so it is the same at any size.
///
/// Matches `CollectionCover.kt`: change both together.
struct CollectionCover: View {
    let id: String
    let title: String
    /// What stands under the title: how many looks there are, or the one the photo wears.
    let credit: String
    let isWorn: Bool
    let pictures: [CGImage?]
    let width: CGFloat

    private var u: CGFloat { width / 100 }
    private var shape: RoundedRectangle { RoundedRectangle(cornerRadius: u * 3) }

    var body: some View {
        art
            .frame(width: width, height: width * 1.5)
            .background(Color.black)
            .clipShape(shape)
            .overlay(shape.strokeBorder(Color.white.opacity(0.12), lineWidth: 0.5))
            .overlay(shape.strokeBorder(AurumColor.accent, lineWidth: isWorn ? 2 : 0))
    }

    @ViewBuilder
    private var art: some View {
        switch id {
        case Self.six: six
        case "film-analog": film
        case "cinematic": cinematic
        case "noir": noir
        case "haze": haze
        case "glow": glow
        case "retro": retro
        case "riviera": riviera
        case "nocturne": nocturne
        case "prism": prism
        default: plain
        }
    }

    /// The six frames stand first on the shelf, before the collections.
    static let six = "__six"

    private static let ivory = Color(hex: "#F4EFE6")
    private static let mist = Color(hex: "#DFE1E3")
    private static let night = Color(hex: "#0A0A1E")
    private static let spectrum = ["#FF5A5A", "#FFB03A", "#FFF06A", "#5CE08A", "#4CB6FF", "#B07BFF"].map { Color(hex: $0) }

    // MARK: Posters

    private var six: some View {
        VStack(spacing: u * 2.5) {
            ForEach(0..<3, id: \.self) { row in
                HStack(spacing: u * 2.5) {
                    ForEach(0..<2, id: \.self) { column in
                        picture(row * 2 + column).frame(height: u * 31).clipShape(RoundedRectangle(cornerRadius: u))
                    }
                }
            }
            Spacer(minLength: 0)
        }
        .padding(.horizontal, u * 12)
        .padding(.top, u * 4)
        .background(CoverFilm(u: u))
        .overlay(alignment: .bottom) {
            billing(Lettering(font: Self.playfair, size: 15, lines: 1), AurumDesign.FilmStock.edgePrint, .center, side: 13, foot: 7)
        }
    }

    /// A frame between its perforations, with light in the film.
    private var film: some View {
        picture(0)
            .overlay(shade(0.5))
            .padding(.horizontal, u * 11)
            .background(CoverFilm(u: u))
            .overlay(alignment: .bottom) { billing(Lettering(font: Self.playfair, size: 21), Self.ivory, .leading, side: 16, foot: 8) }
    }

    /// A still in widescreen, with the title where the subtitles go.
    private var cinematic: some View {
        VStack(spacing: 0) {
            picture(0).frame(height: u * 86).padding(.top, u * 14)
            Spacer(minLength: 0)
        }
        .overlay(alignment: .bottom) {
            billing(Lettering(font: Self.roman, size: 15, spacing: 0.16, lines: 1, isCapitals: true), Self.ivory, .center, side: 7, foot: 13)
        }
    }

    private var noir: some View {
        picture(0).overlay(shade(0.6))
            .overlay(alignment: .bottom) { billing(Lettering(font: "BodoniModa-Medium", size: 40), .white, .leading, side: 9, foot: 9) }
    }

    /// Sinks into its own mist.
    private var haze: some View {
        picture(0)
            .overlay(LinearGradient(stops: [
                .init(color: Self.mist.opacity(0), location: 0.42), .init(color: Self.mist.opacity(0.82), location: 0.68), .init(color: Self.mist, location: 0.8)
            ], startPoint: .top, endPoint: .bottom))
            .overlay(alignment: .bottom) {
                billing(Lettering(font: "CormorantGaramond-MediumItalic", size: 24), Color(hex: "#16171A"), .center, side: 8, foot: 9)
            }
    }

    private var glow: some View {
        picture(0)
            .overlay(shade(0.55))
            .overlay(RadialGradient(colors: [Color(hex: "#FFB45A").opacity(0.45), Color(hex: "#FFB45A").opacity(0)], center: UnitPoint(x: 0.5, y: 0.86), startRadius: 0, endRadius: u * 62))
            .overlay(alignment: .bottom) { billing(Lettering(font: "PlayfairDisplay-Italic", size: 22), Color(hex: "#FFEFD2"), .center, side: 8, foot: 9) }
    }

    /// On a picture tube, its colours out of register.
    private var retro: some View {
        let letters = Lettering(font: "Inter-SemiBold", size: 21)
        return picture(0)
            .overlay(shade(0.6))
            .overlay(Canvas { context, size in
                let line = size.width * 0.012
                for y in stride(from: 0, to: size.height, by: line * 2) {
                    context.fill(Path(CGRect(x: 0, y: y, width: size.width, height: line)), with: .color(Color.black.opacity(0.22)))
                }
            })
            .clipShape(RoundedRectangle(cornerRadius: u * 9))
            .padding(u * 3)
            .overlay(alignment: .bottom) {
                ZStack {
                    billing(letters, Color(hex: "#FF3B4E").opacity(0.7), .leading, side: 12, foot: 11, hidesCredit: true).offset(x: -u * 1.1)
                    billing(letters, Color(hex: "#38D6FF").opacity(0.7), .leading, side: 12, foot: 11, hidesCredit: true).offset(x: u * 1.1)
                    billing(letters, Self.ivory, .leading, side: 12, foot: 11)
                }
            }
    }

    /// A travel poster: a picture above, sun-bleached paper below.
    private var riviera: some View {
        VStack(spacing: 0) {
            picture(0).frame(height: u * 90)
            Spacer(minLength: 0)
        }
        .padding(u * 6)
        .background(Color(hex: "#F1E6CD"))
        .overlay(alignment: .bottom) {
            billing(Lettering(font: Self.roman, size: 20, spacing: 0.08, lines: 1, isCapitals: true), Color(hex: "#17506B"), .center, side: 7, foot: 9)
        }
    }

    private var nocturne: some View {
        picture(0)
            .overlay(shade(0.75, Self.night))
            .overlay(LinearGradient(stops: [.init(color: Self.night.opacity(0.55), location: 0), .init(color: Self.night.opacity(0), location: 0.4)], startPoint: .top, endPoint: .bottom))
            // A thin moon: a disc with another bitten out of it.
            .overlay(ZStack {
                disc(x: 80, y: 19, radius: 8.5).fill(Self.ivory)
                disc(x: 76.5, y: 17.5, radius: 7.8).fill(Color.black).blendMode(.destinationOut)
            }.compositingGroup())
            .overlay(alignment: .bottom) { billing(Lettering(font: Self.roman, size: 26), Self.ivory, .leading, side: 9, foot: 9) }
    }

    private func disc(x: CGFloat, y: CGFloat, radius: CGFloat) -> Path {
        Path(ellipseIn: CGRect(x: u * (x - radius), y: u * (y - radius), width: u * radius * 2, height: u * radius * 2))
    }

    /// White light going in, colours coming out.
    private var prism: some View {
        picture(0)
            .overlay(shade(0.6))
            .overlay(alignment: .bottom) {
                VStack(spacing: u * 4) {
                    LinearGradient(colors: Self.spectrum, startPoint: .leading, endPoint: .trailing).frame(height: u * 1.2).padding(.horizontal, u * 9)
                    billing(Lettering(font: "Inter-Medium", size: 19), .white, .leading, side: 9, foot: 9)
                }
            }
    }

    /// One photo through the year, or a collection that has no poster of its own yet.
    private var plain: some View {
        HStack(spacing: u * 0.8) {
            ForEach(pictures.indices, id: \.self) { index in picture(index, isSlice: pictures.count > 1) }
        }
        .overlay(shade(0.65))
        .overlay(alignment: .bottom) { billing(Lettering(font: Self.playfair, size: 22), Self.ivory, .center, side: 8, foot: 9) }
    }

    // MARK: Parts

    /// The photo once it has developed, filling the room it is given. A slice
    /// shows only its own upright strip of the photo.
    private func picture(_ index: Int, isSlice: Bool = false) -> some View {
        var image = pictures.indices.contains(index) ? pictures[index] : nil
        if isSlice, let whole = image {
            let part = whole.width / pictures.count
            image = whole.cropping(to: CGRect(x: part * index, y: 0, width: part, height: whole.height))
        }
        return Color.clear
            .overlay {
                if let image {
                    Image(decorative: image, scale: 1).resizable().scaledToFill().transition(.aurumDevelop)
                } else {
                    SkeletonBlock(cornerRadius: 0)
                }
            }
            .animation(Motion.settle, value: image == nil)
            .clipped()
    }

    /// Darkens the foot of the picture, so its lettering can be read on any photo.
    private func shade(_ strength: Double, _ colour: Color = .black) -> LinearGradient {
        LinearGradient(stops: [
            .init(color: colour.opacity(0), location: 0.38), .init(color: colour.opacity(strength), location: 0.72),
            .init(color: colour.opacity(min(strength + 0.25, 1)), location: 1)
        ], startPoint: .top, endPoint: .bottom)
    }

    private static let playfair = "PlayfairDisplay-Medium"
    private static let roman = "AurumRoman-Regular"

    /// The title and, under it, the credit. `side` and `foot` are the distances to the poster's edges.
    private func billing(_ letters: Lettering, _ ink: Color, _ side: HorizontalAlignment, side margin: CGFloat, foot: CGFloat, hidesCredit: Bool = false) -> some View {
        let text = letters.isCapitals ? title.uppercased(with: .current) : title
        let set = letters.set(text, width: width, room: width - u * margin * 2)
        return VStack(alignment: side, spacing: u * 2.5) {
            VStack(alignment: side, spacing: 0) {
                // Each line in a row of its own keeps the lines as close as a poster's.
                ForEach(set.lines.indices, id: \.self) { index in
                    Text(verbatim: set.lines[index])
                        .font(.custom(letters.font, fixedSize: set.size))
                        .kerning(set.size * letters.spacing)
                        .foregroundColor(ink)
                        .lineLimit(1)
                        .fixedSize()
                        .frame(height: set.size * 1.04)
                }
            }
            HStack(spacing: u * 3) {
                if isWorn { Circle().fill(AurumColor.accent).frame(width: u * 4, height: u * 4) }
                Text(verbatim: credit)
                    .font(.custom("Inter-Medium", fixedSize: max(u * 7, 10)))
                    .foregroundColor(ink.opacity(0.86))
                    .lineLimit(1)
            }
            .opacity(hidesCredit ? 0 : 1)
        }
        .frame(maxWidth: .infinity, alignment: side == .center ? .center : .leading)
        .padding(.horizontal, u * margin)
        .padding(.bottom, u * foot)
    }
}

/// How a title is set. `size` is in hundredths of the poster's width, and shrinks until the title fits.
private struct Lettering {
    let font: String
    let size: CGFloat
    var spacing: CGFloat = 0
    var lines = 2
    var isCapitals = false

    /// The lines of `text` and the size, in points, at which no word is broken.
    func set(_ text: String, width: CGFloat, room: CGFloat) -> (lines: [String], size: CGFloat) {
        let words = text.split(separator: " ").map(String.init)
        var size = self.size
        while true {
            let points = width * size / 100
            let face = UIFont(name: font, size: points) ?? UIFont.systemFont(ofSize: points)
            func measure(_ s: String) -> CGFloat { (s as NSString).size(withAttributes: [.font: face, .kern: points * spacing]).width }
            var rows: [String] = []
            for word in words {
                if let last = rows.last, measure(last + " " + word) <= room { rows[rows.count - 1] = last + " " + word } else { rows.append(word) }
            }
            if size <= 7 || (rows.count <= lines && rows.allSatisfy { measure($0) <= room }) { return (rows, points) }
            size *= 0.95
        }
    }
}

/// Film base with its holes along both sides.
private struct CoverFilm: View {
    let u: CGFloat

    var body: some View {
        Canvas { context, size in
            context.fill(Path(CGRect(origin: .zero, size: size)), with: .color(AurumDesign.FilmStock.base))
            let pitch = u * 11.54
            let hole = CGSize(width: u * 4.4, height: u * 5.6)
            for y in stride(from: pitch / 2 - hole.height / 2, to: size.height, by: pitch) {
                for x in [u * 3.3, size.width - u * 3.3 - hole.width] {
                    context.fill(Path(roundedRect: CGRect(origin: CGPoint(x: x, y: y), size: hole), cornerRadius: u * 1.2), with: .color(Color(hex: "#0B0B0C")))
                }
            }
        }
    }
}
