import Foundation

/// What a template's card shows at any moment: the edit the template builds,
/// cut on its own beat, looping. A pure function of time, so a card only has
/// to draw pictures it already holds. Intro and outro cards are left out; the
/// preview goes straight to the pictures.
public struct TemplatePreview: Sendable {
    public struct Frame: Equatable, Sendable {
        /// The picture on screen, and how close the camera is to it.
        public var picture: Int
        public var scale: Double
        /// The picture going out during a transition.
        public var outgoing: Int?
        public var outgoingScale = 1.0
        public var transition: Transition = .cut
        /// 0...1
        public var progress = 1.0
        public var effects = AnimatedEffect.Sample()
    }

    /// One pass through every cut, seconds.
    public let duration: Seconds
    private let project: VideoProject
    private let starts: [Seconds]
    private let pictureCount: Int

    /// `pictureCount` is how many pictures the preview cycles through.
    public init?(template: TemplateDefinition, pictureCount: Int) {
        var plain = template
        plain.intro = nil
        plain.outro = nil
        let count = max(1, pictureCount)
        let media = (0..<count).map {
            TemplateMedia(source: SourceAsset(localIdentifier: "\($0)", pixelSize: PixelSize(width: 4, height: 5)), kind: .photo)
        }
        guard let project = try? TemplateBuilder.build(plain, media: media, music: nil), !project.clips.isEmpty else { return nil }
        self.project = project
        self.pictureCount = count
        starts = project.clipStartTimes
        duration = project.duration
    }

    /// The frame at `t` seconds since the card appeared; it repeats after `duration`.
    public func frame(at t: Seconds) -> Frame {
        let time = duration > 0 ? max(0, t).truncatingRemainder(dividingBy: duration) : 0
        let index = starts.lastIndex { time >= $0 } ?? 0
        let clip = project.clips[index]
        let local = time - starts[index]
        var frame = Frame(picture: index % pictureCount, scale: Self.closeness(local, clip))
        frame.effects = effects(at: time)
        guard index > 0, clip.transitionIn != .cut else { return frame }
        let previous = project.clips[index - 1]
        let overlap = min(clip.transitionIn.duration, clip.duration / 2, previous.duration / 2)
        guard overlap > 0, local < overlap else { return frame }
        frame.outgoing = (index - 1) % pictureCount
        frame.outgoingScale = Self.closeness(previous.duration - overlap + local, previous)
        frame.transition = clip.transitionIn
        frame.progress = (0.0...1.0).clamp(local / overlap)
        return frame
    }

    /// Finished videos move every still this way.
    private static func closeness(_ local: Seconds, _ clip: Clip) -> Double {
        StillMotion.pushIn.transform(at: local / max(clip.duration, 0.01)).scale
    }

    /// Every effect at `t` together, as the video renderer combines them.
    private func effects(at t: Seconds) -> AnimatedEffect.Sample {
        var all = AnimatedEffect.Sample()
        for effect in project.effects {
            let s = effect.sample(at: t)
            all.exposure *= s.exposure
            if s.leak > all.leak {
                all.leak = s.leak
                all.leakPosition = s.leakPosition
            }
            all.glitter = max(all.glitter, s.glitter)
            all.tracking = max(all.tracking, s.tracking)
            all.offsetX += s.offsetX
            all.offsetY += s.offsetY
            all.zoom *= s.zoom
        }
        return all
    }
}
