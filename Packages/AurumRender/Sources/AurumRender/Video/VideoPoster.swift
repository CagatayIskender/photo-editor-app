import AVFoundation
import CoreImage
import AurumCore

/// One still that stands for a whole video: a moment of its first clip, in
/// the video's shape, look and text.
public enum VideoPoster {
    public static func render(_ project: VideoProject, media: VideoMediaSource, engine: RenderEngine, maxPixelSize: Int) async throws -> CGImage? {
        guard let clip = project.clips.first else { return nil }
        let local = min(1, clip.duration / 2)
        let size = VideoCompositionBuilder.renderSize(for: project.aspect, maxPixelSize: maxPixelSize)
        let filled = AurumVideoCompositor.aspectFill(try await frame(of: clip, at: local, media: media, maxPixelSize: maxPixelSize), size: size, scale: 1, dx: 0, dy: 0)
        let document = EditDocument(source: clip.source, operations: project.operations)
        guard let graded = await engine.renderPreview(document, proxy: filled) else { return nil }
        let start = project.clipStartTimes.first ?? 0
        guard let layers = AurumVideoCompositor.layers(at: start + local, project: project, size: size, watermark: nil, cache: nil) else { return graded }
        return await engine.image(of: layers.composited(over: CIImage(cgImage: graded)))
    }

    /// The first picture of a video in its shape, before any look, effect or text.
    public static func firstFrame(of project: VideoProject, media: VideoMediaSource, maxPixelSize: Int) async throws -> CIImage? {
        guard let clip = project.clips.first else { return nil }
        let size = VideoCompositionBuilder.renderSize(for: project.aspect, maxPixelSize: maxPixelSize)
        let picture = try await frame(of: clip, at: 0, media: media, maxPixelSize: maxPixelSize)
        return AurumVideoCompositor.aspectFill(picture, size: size, scale: 1, dx: 0, dy: 0)
    }

    private static func frame(of clip: Clip, at local: Seconds, media: VideoMediaSource, maxPixelSize: Int) async throws -> CIImage {
        // Aspect fill may cut most of a wide picture away, so it is read larger than it is shown.
        let side = CGFloat(maxPixelSize) * 1.6
        switch clip.kind {
        case .photo:
            return try await media.image(for: clip.source.localIdentifier, maxPixelSize: side)
        case .video:
            let generator = AVAssetImageGenerator(asset: try await media.videoAsset(for: clip.source.localIdentifier))
            generator.appliesPreferredTrackTransform = true
            generator.maximumSize = CGSize(width: side, height: side)
            let (image, _) = try await generator.image(at: VideoCompositionBuilder.time(clip.sourceTime(atLocal: local)))
            return CIImage(cgImage: image)
        }
    }
}
