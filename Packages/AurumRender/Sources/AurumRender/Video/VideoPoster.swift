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
        // Aspect fill may cut most of a wide picture away, so it is read larger than the poster.
        let side = CGFloat(maxPixelSize) * 1.6
        let frame: CIImage
        switch clip.kind {
        case .photo:
            frame = try await media.image(for: clip.source.localIdentifier, maxPixelSize: side)
        case .video:
            let generator = AVAssetImageGenerator(asset: try await media.videoAsset(for: clip.source.localIdentifier))
            generator.appliesPreferredTrackTransform = true
            generator.maximumSize = CGSize(width: side, height: side)
            let (image, _) = try await generator.image(at: VideoCompositionBuilder.time(clip.sourceTime(atLocal: local)))
            frame = CIImage(cgImage: image)
        }
        let filled = AurumVideoCompositor.aspectFill(frame, size: size, scale: 1, dx: 0, dy: 0)
        let document = EditDocument(source: clip.source, operations: project.operations)
        guard let graded = await engine.renderPreview(document, proxy: filled) else { return nil }
        let start = project.clipStartTimes.first ?? 0
        guard let layers = AurumVideoCompositor.layers(at: start + local, project: project, size: size, watermark: nil, cache: nil) else { return graded }
        return await engine.image(of: layers.composited(over: CIImage(cgImage: graded)))
    }
}
