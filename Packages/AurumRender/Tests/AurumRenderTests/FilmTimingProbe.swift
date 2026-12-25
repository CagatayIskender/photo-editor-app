import XCTest
import CoreImage
import CoreImage.CIFilterBuiltins
import Metal
@testable import AurumRender
import AurumCore

/// Temporary: measures where a film export spends its time on CI.
final class FilmTimingProbe: XCTestCase {
    let sRGB = CGColorSpace(name: CGColorSpace.sRGB)!
    var lines: [String] = []
    func log(_ s: String) { lines.append(s); print("PROBE " + s) }

    func makeContext(cache: Bool) -> CIContext {
        CIContext(mtlDevice: MTLCreateSystemDefaultDevice()!, options: [
            .workingColorSpace: CGColorSpace(name: CGColorSpace.extendedLinearDisplayP3) as Any, .cacheIntermediates: cache])
    }
    func scene(_ w: Int, _ h: Int, _ pixel: (Int, Int) -> UInt8) -> CIImage {
        var b = [UInt8](repeating: 255, count: w * h * 4)
        b.withUnsafeMutableBufferPointer { p in
            for y in 0..<h { for x in 0..<w { let v = pixel(x, y), i = (y * w + x) * 4; p[i] = v; p[i + 1] = v; p[i + 2] = v } }
        }
        let provider = CGDataProvider(data: Data(b) as CFData)!
        return CIImage(cgImage: CGImage(width: w, height: h, bitsPerComponent: 8, bitsPerPixel: 32, bytesPerRow: w * 4, space: sRGB,
            bitmapInfo: CGBitmapInfo(rawValue: CGImageAlphaInfo.noneSkipLast.rawValue), provider: provider, decode: nil, shouldInterpolate: false, intent: .defaultIntent)!)
    }
    func ms(_ f: () -> Void) -> String { let s = CFAbsoluteTimeGetCurrent(); f(); return String(format: "%.0f", (CFAbsoluteTimeGetCurrent() - s) * 1000) }

    func testProbe() async throws {
        defer { try? lines.joined(separator: "\n").write(toFile: "/tmp/probe.txt", atomically: true, encoding: .utf8) }
        let root = URL(fileURLWithPath: #filePath).deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent()
        let catalog = try LookCatalog.decode(from: Data(contentsOf: root.appendingPathComponent("Looks/catalog.json")))
        let photo = scene(1600, 2000) { x, y in UInt8((x + y) * 255 / 3600) }
        log("device \(MTLCreateSystemDefaultDevice()?.name ?? "none")")
        log("tile " + ms { _ = FilmGrain.tile })
        log("cube " + ms { _ = FilmResponse(catalog.look(id: "film-analog.linen")!.params, film: FilmStock()).cube() })

        let linen = catalog.look(id: "film-analog.linen")!.params
        let base = linen.film!
        typealias Change = (inout LookParameters, inout FilmStock) -> Void
        let variants: [(String, Change)] = [
            ("respond only", { p, f in p.grain = 0; p.vignette = 0; f.halation = 0; f.softness = 0 }),
            ("+soft", { p, f in p.grain = 0; p.vignette = 0; f.halation = 0 }),
            ("+grain", { p, f in p.vignette = 0; f.halation = 0; f.softness = 0 }),
            ("+vignette", { p, f in p.grain = 0; f.halation = 0; f.softness = 0 }),
            ("+halation", { p, f in p.grain = 0; p.vignette = 0; f.softness = 0 }),
            ("full", { _, _ in }),
        ]
        for cache in [false, true] {
            let context = makeContext(cache: cache)
            func jpeg(_ i: CIImage) { _ = context.jpegRepresentation(of: i, colorSpace: sRGB, options: [:]) }
            log("cacheIntermediates \(cache)")
            log("plain " + (0..<3).map { _ in ms { jpeg(photo) } }.joined(separator: " "))
            let g = FilterGraph(catalog: catalog)
            for id in ["riviera", "haze"] {
                let look = catalog.looks(in: id).first!
                log("old \(look.id) " + (0..<3).map { _ in ms { jpeg(g.applyLook(LookApplication(lookID: look.id, intensity: 0.8), to: photo, seed: 1)) } }.joined(separator: " "))
            }
            for (name, change) in variants {
                var p = linen, f = base
                change(&p, &f)
                p.film = f
                log("\(name) build " + ms { _ = FilmRenderer.apply(p, film: f, to: photo, seed: 1) }
                    + " render " + (0..<3).map { _ in ms { jpeg(FilmRenderer.apply(p, film: f, to: photo, seed: 1)) } }.joined(separator: " "))
            }
        }
        let engine = RenderEngine(catalog: catalog)
        var doc = EditDocument(source: SourceAsset(localIdentifier: "x", pixelSize: PixelSize(width: 1600, height: 2000)))
        doc.applyLook("film-analog.linen", intensity: 0.8)
        for (name, options) in [("engine", RenderEngine.ExportOptions(maxPixelSize: 1440, watermark: "AURUM")), ("engine fullsize", RenderEngine.ExportOptions())] {
            for _ in 0..<2 {
                let s = CFAbsoluteTimeGetCurrent()
                _ = try await engine.export(doc, source: photo, options: options)
                log(name + String(format: " %.0f", (CFAbsoluteTimeGetCurrent() - s) * 1000))
            }
        }
        for id in catalog.looks(in: "film-analog").prefix(6).map(\.id) {
            let thumb = RenderEngine.proxy(of: photo, maxPixelSize: 220)
            let s = CFAbsoluteTimeGetCurrent()
            _ = await engine.thumbnail(lookID: id, assetID: "x", proxy: thumb)
            log("thumb \(id)" + String(format: " %.0f", (CFAbsoluteTimeGetCurrent() - s) * 1000))
        }

        // Where the halo lands, for the shipped halo and for each way to shrink a mask.
        let context = makeContext(cache: false)
        let w = 1601, h = 401
        let light = scene(w, h) { x, y in (780...820).contains(x) && (180...220).contains(y) ? 255 : 16 }
        func sample(_ name: String, _ i: CIImage) {
            var px = [UInt8](repeating: 0, count: w * h * 4)
            context.render(i, toBitmap: &px, rowBytes: w * 4, bounds: CGRect(x: 0, y: 0, width: w, height: h), format: .RGBA8, colorSpace: sRGB)
            func r(_ x: Int, _ y: Int) -> Int { Int(px[(y * w + x) * 4]) }
            log("\(name) R \(r(826, 200)) L \(r(774, 200)) D \(r(800, 226)) U \(r(800, 174)) far \(r(5, 5)) row " + stride(from: 770, through: 830, by: 5).map { String(r($0, 200)) }.joined(separator: ","))
        }
        var p = LookParameters(), f = FilmStock()
        f.halation = 1
        p.film = f
        sample("shipped halo", FilmRenderer.apply(p, film: f, to: light, seed: 1))
        f.halation = 0
        sample("no halo", FilmRenderer.apply(p, film: f, to: light, seed: 1))
        let full = CGRect(x: 0, y: 0, width: w, height: h)
        sample("blur full", light.clampedToExtent().applyingGaussianBlur(sigma: 7.4).cropped(to: full))
        let k: CGFloat = 3
        let down = CGAffineTransform(scaleX: 1 / k, y: 1 / k)
        let se = full.applying(down).integral
        func up(_ s: CIImage) -> CIImage { s.clampedToExtent().samplingLinear().transformed(by: down.inverted()).cropped(to: full) }
        func soften(_ s: CIImage) -> CIImage { s.cropped(to: se).clampedToExtent().applyingGaussianBlur(sigma: 7.4 / Double(k)).cropped(to: se) }
        sample("hq", up(soften(light.clampedToExtent().transformed(by: down, highQualityDownsample: true))))
        sample("hq+intermediate", up(soften(light.clampedToExtent().transformed(by: down, highQualityDownsample: true).cropped(to: se).insertingIntermediate(cache: true))))
        sample("linear", up(soften(light.clampedToExtent().samplingLinear().transformed(by: down))))
        sample("lanczos", up(soften(light.clampedToExtent().applyingFilter("CILanczosScaleTransform", parameters: ["inputScale": 1 / k, "inputAspectRatio": 1]))))
    }
}
