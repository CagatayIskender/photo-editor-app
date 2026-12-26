import Foundation

/// Time in seconds. Plain Doubles keep Core free of CoreMedia; the renderer
/// converts to CMTime with a 600 timescale.
public typealias Seconds = Double

/// One piece of media on the timeline: a video clip or a still photo shown
/// for a fixed duration.
public struct Clip: Codable, Equatable, Identifiable, Sendable {
    public enum Kind: String, Codable, Sendable { case video, photo }

    public var id: UUID
    public var kind: Kind
    public var source: SourceAsset
    /// Length of the source media (for photos, the default still duration).
    public var sourceDuration: Seconds
    /// The used part of the source, in source time.
    public var trimStart: Seconds
    public var trimEnd: Seconds
    /// Playback speed: 0.25 (slow motion) to 4.
    public var speed: Double
    public var isReversed: Bool
    /// Clip audio volume, 0...1. Photos have no audio.
    public var volume: Double
    /// Transition into this clip from the previous one.
    public var transitionIn: Transition

    public static let speedRange: ClosedRange<Double> = 0.25...4.0
    public static let minimumDuration: Seconds = 0.2

    public init(id: UUID = UUID(), kind: Kind, source: SourceAsset, sourceDuration: Seconds, trimStart: Seconds = 0, trimEnd: Seconds? = nil, speed: Double = 1, isReversed: Bool = false, volume: Double = 1, transitionIn: Transition = .cut) {
        self.id = id
        self.kind = kind
        self.source = source
        self.sourceDuration = max(sourceDuration, Clip.minimumDuration)
        self.trimStart = max(0, trimStart)
        self.trimEnd = min(trimEnd ?? sourceDuration, max(sourceDuration, Clip.minimumDuration))
        self.speed = Clip.speedRange.clamp(speed)
        self.isReversed = isReversed
        self.volume = (0.0...1.0).clamp(volume)
        self.transitionIn = transitionIn
    }

    /// A still photo shown for `duration` seconds.
    public static func photo(_ source: SourceAsset, duration: Seconds = 3) -> Clip {
        Clip(kind: .photo, source: source, sourceDuration: duration)
    }

    /// How long the clip lasts on the timeline, after trimming and speed.
    public var duration: Seconds { (trimEnd - trimStart) / speed }

    /// The source time shown at `local` seconds into the clip.
    public func sourceTime(atLocal local: Seconds) -> Seconds {
        let t = min(max(local, 0), duration) * speed
        return isReversed ? trimEnd - t : trimStart + t
    }

    /// Sets the trim, keeping at least the minimum duration inside the source.
    public mutating func trim(start: Seconds, end: Seconds) {
        let s = min(max(0, start), sourceDuration - Clip.minimumDuration)
        let e = max(min(sourceDuration, end), s + Clip.minimumDuration)
        trimStart = s
        trimEnd = e
    }

    public mutating func setSpeed(_ value: Double) {
        speed = Clip.speedRange.clamp(value)
    }
}

/// How one clip hands over to the next.
public enum Transition: Codable, Equatable, Sendable {
    case cut
    case dissolve(duration: Seconds)
    case dipToBlack(duration: Seconds)
    case slide(duration: Seconds)
    case zoom(duration: Seconds)

    public var duration: Seconds {
        switch self {
        case .cut: return 0
        case .dissolve(let d), .dipToBlack(let d), .slide(let d), .zoom(let d): return d
        }
    }

    enum CodingKeys: String, CodingKey { case type, duration }
    /// `ai` was written by early drafts for a server-generated transition
    /// that was never shipped; it now reads as a dissolve.
    enum Tag: String, Codable { case cut, dissolve, dipToBlack, slide, zoom, ai }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        let d = try c.decodeIfPresent(Double.self, forKey: .duration) ?? 0.5
        switch try c.decode(Tag.self, forKey: .type) {
        case .cut: self = .cut
        case .dissolve: self = .dissolve(duration: d)
        case .dipToBlack: self = .dipToBlack(duration: d)
        case .slide: self = .slide(duration: d)
        case .zoom: self = .zoom(duration: d)
        case .ai: self = .dissolve(duration: d)
        }
    }

    public func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: CodingKeys.self)
        switch self {
        case .cut: try c.encode(Tag.cut, forKey: .type)
        case .dissolve(let d): try c.encode(Tag.dissolve, forKey: .type); try c.encode(d, forKey: .duration)
        case .dipToBlack(let d): try c.encode(Tag.dipToBlack, forKey: .type); try c.encode(d, forKey: .duration)
        case .slide(let d): try c.encode(Tag.slide, forKey: .type); try c.encode(d, forKey: .duration)
        case .zoom(let d): try c.encode(Tag.zoom, forKey: .type); try c.encode(d, forKey: .duration)
        }
    }
}

/// Simple in and out animations for layers (no keyframes, by design).
public enum LayerAnimation: String, Codable, CaseIterable, Sendable {
    case none, fade, rise, drop, zoom, typewriter, shimmer

    public var displayName: String {
        switch self {
        case .none: return "None"
        case .fade: return "Fade"
        case .rise: return "Rise"
        case .drop: return "Drop"
        case .zoom: return "Zoom"
        case .typewriter: return "Typewriter"
        case .shimmer: return "Shimmer"
        }
    }
}

/// A text, sticker or image layer shown for part of the video.
public struct TimedLayer: Codable, Equatable, Identifiable, Sendable {
    public var id: UUID { overlay.id }
    public var overlay: Overlay
    public var start: Seconds
    public var end: Seconds
    public var animationIn: LayerAnimation
    public var animationOut: LayerAnimation
    /// Length of each animation.
    public var animationDuration: Seconds

    public init(overlay: Overlay, start: Seconds, end: Seconds, animationIn: LayerAnimation = .fade, animationOut: LayerAnimation = .fade, animationDuration: Seconds = 0.4) {
        self.overlay = overlay
        self.start = max(0, start)
        self.end = max(end, start + Clip.minimumDuration)
        self.animationIn = animationIn
        self.animationOut = animationOut
        self.animationDuration = animationDuration
    }

    public func isVisible(at t: Seconds) -> Bool { t >= start && t < end }

    /// Progress of the in (0→1) or out (1→0) animation at time t; 1 when fully shown.
    public func presence(at t: Seconds) -> Double {
        guard isVisible(at: t) else { return 0 }
        let d = max(animationDuration, 0.001)
        let inP = animationIn == .none ? 1 : min(1, (t - start) / d)
        let outP = animationOut == .none ? 1 : min(1, (end - t) / d)
        return max(0, min(inP, outP))
    }
}

extension VideoProject {
    /// What is drawn over the picture at t, with each layer's way in and out.
    /// The preview and the export both draw exactly this. The layer `atRest`
    /// is shown without its animation, so it can be arranged in the editor.
    public func overlays(at t: Seconds, atRest: UUID? = nil) -> [Overlay] {
        layers.compactMap { layer in
            guard layer.isVisible(at: t), !layer.overlay.isHidden, !layer.overlay.isBlank else { return nil }
            var o = layer.overlay
            if layer.id == atRest { return o }
            let presence = layer.presence(at: t)
            let entering = t - layer.start < layer.end - t
            let animation = entering ? layer.animationIn : layer.animationOut
            let eased = 1 - pow(1 - presence, 3)
            switch animation {
            case .none: break
            case .fade, .shimmer, .typewriter: o.opacity *= eased
            case .rise: o.opacity *= eased; o.center.y += (1 - eased) * 0.05
            case .drop: o.opacity *= eased; o.center.y -= (1 - eased) * 0.05
            case .zoom: o.opacity *= eased; o.scale *= 0.8 + 0.2 * eased
            }
            if animation == .typewriter, case .text(var text) = o.content, presence < 1 {
                let count = Int((Double(text.text.count) * presence).rounded(.up))
                text.text = String(text.text.prefix(count))
                o.content = .text(text)
                o.opacity = layer.overlay.opacity
            }
            return o
        }
    }

    /// The same edit without texts that were left empty.
    public var withoutBlankLayers: VideoProject {
        var p = self
        p.layers.removeAll { $0.overlay.isBlank }
        return p
    }
}

/// Background music for the whole video.
public struct MusicSelection: Codable, Equatable, Sendable {
    public enum Source: Codable, Equatable, Sendable {
        /// A track from AURUM's licensed library, by catalogue ID.
        case library(trackID: String)
        /// A file the user imported, by its bookmark in the app's container.
        case imported(fileName: String)
    }

    public var source: Source
    public var title: String
    /// Where in the track the video starts.
    public var startOffset: Seconds
    public var volume: Double
    public var fadeIn: Seconds
    public var fadeOut: Seconds
    /// Beat grid from beat detection, used to cut templates on the beat.
    public var beats: BeatGrid?

    public init(source: Source, title: String, startOffset: Seconds = 0, volume: Double = 0.8, fadeIn: Seconds = 0.5, fadeOut: Seconds = 1, beats: BeatGrid? = nil) {
        self.source = source
        self.title = title
        self.startOffset = max(0, startOffset)
        self.volume = (0.0...1.0).clamp(volume)
        self.fadeIn = max(0, fadeIn)
        self.fadeOut = max(0, fadeOut)
        self.beats = beats
    }

    /// Volume multiplier at video time t, applying fades over `total` seconds.
    public func gain(at t: Seconds, total: Seconds) -> Double {
        var g = volume
        if fadeIn > 0, t < fadeIn { g *= max(0, t / fadeIn) }
        if fadeOut > 0, t > total - fadeOut { g *= max(0, (total - t) / fadeOut) }
        return g
    }
}

/// Animated opening or closing card for a photo or video.
public struct BookendEffect: Codable, Equatable, Sendable {
    public var presetID: String
    public var duration: Seconds
    public var title: String?

    public init(presetID: String, duration: Seconds = 1.5, title: String? = nil) {
        self.presetID = presetID
        self.duration = duration
        self.title = title
    }
}

/// A video edit: clips in order, one look stack graded over everything,
/// timed layers, music and optional intro and outro. Serialisable like
/// `EditDocument`, and undoable through `Undoable<VideoProject>`.
public struct VideoProject: Codable, Equatable, Identifiable, Sendable {
    public static let currentSchemaVersion = 1

    public var schemaVersion: Int
    public var id: UUID
    public var clips: [Clip]
    /// Looks and adjustments graded over every clip, same model as photos.
    public var operations: [EditOperation]
    /// Animated effects over time (flicker, light leaks, shake...).
    public var effects: [AnimatedEffect]
    public var aspect: AspectPreset
    public var layers: [TimedLayer]
    public var music: MusicSelection?
    public var intro: BookendEffect?
    public var outro: BookendEffect?
    /// The template this project was built from, if any.
    public var templateID: String?
    public var createdAt: Date
    public var modifiedAt: Date

    public init(id: UUID = UUID(), clips: [Clip] = [], operations: [EditOperation] = [], effects: [AnimatedEffect] = [], aspect: AspectPreset = .story, layers: [TimedLayer] = [], music: MusicSelection? = nil, intro: BookendEffect? = nil, outro: BookendEffect? = nil, templateID: String? = nil, createdAt: Date = Date()) {
        self.schemaVersion = Self.currentSchemaVersion
        self.id = id
        self.clips = clips
        self.operations = operations
        self.effects = effects
        self.aspect = aspect
        self.layers = layers
        self.music = music
        self.intro = intro
        self.outro = outro
        self.templateID = templateID
        // Whole seconds: the ISO 8601 encoder drops fractions, and a saved
        // project must compare equal to the one in memory.
        let created = Date(timeIntervalSince1970: createdAt.timeIntervalSince1970.rounded(.down))
        self.createdAt = created
        self.modifiedAt = created
    }

    // MARK: Timing

    /// Where each clip starts on the timeline. Transitions overlap the
    /// incoming clip with the end of the previous one.
    public var clipStartTimes: [Seconds] {
        var starts: [Seconds] = []
        var t = intro?.duration ?? 0
        for (i, clip) in clips.enumerated() {
            if i > 0 {
                let overlap = min(clip.transitionIn.duration, clip.duration / 2, clips[i - 1].duration / 2)
                t -= overlap
            }
            starts.append(t)
            t += clip.duration
        }
        return starts
    }

    /// Total length including intro and outro.
    public var duration: Seconds {
        guard let lastStart = clipStartTimes.last, let last = clips.last else {
            return (intro?.duration ?? 0) + (outro?.duration ?? 0)
        }
        return lastStart + last.duration + (outro?.duration ?? 0)
    }

    /// The clip on screen at time t (the incoming one during a transition)
    /// and the local time within it.
    public func clip(at t: Seconds) -> (index: Int, local: Seconds)? {
        let starts = clipStartTimes
        for i in clips.indices.reversed() where t >= starts[i] {
            let local = t - starts[i]
            return local < clips[i].duration ? (i, local) : nil
        }
        return nil
    }

    // MARK: Editing

    public mutating func append(_ clip: Clip) {
        clips.append(clip)
    }

    public mutating func moveClip(from source: Int, to destination: Int) {
        guard clips.indices.contains(source) else { return }
        let clip = clips.remove(at: source)
        clips.insert(clip, at: min(max(destination, 0), clips.count))
    }

    public mutating func removeClip(id: UUID) {
        clips.removeAll { $0.id == id }
    }

    /// Splits the clip under timeline time t into two. Returns false if t is
    /// too close to either end to leave two usable pieces.
    @discardableResult
    public mutating func split(at t: Seconds) -> Bool {
        guard let (index, local) = clip(at: t) else { return false }
        let clip = clips[index]
        guard local >= Clip.minimumDuration, clip.duration - local >= Clip.minimumDuration else { return false }
        let cut = clip.sourceTime(atLocal: local)
        var first = clip
        var second = clip
        second.id = UUID()
        second.transitionIn = .cut
        if clip.isReversed {
            first.trimStart = cut
            second.trimEnd = cut
        } else {
            first.trimEnd = cut
            second.trimStart = cut
        }
        clips[index] = first
        clips.insert(second, at: index + 1)
        return true
    }

    public mutating func updateClip(id: UUID, _ change: (inout Clip) -> Void) {
        guard let i = clips.firstIndex(where: { $0.id == id }) else { return }
        change(&clips[i])
    }

    // MARK: Serialisation

    public func encoded() throws -> Data {
        try EditDocument.makeEncoder().encode(self)
    }

    public static func decode(from data: Data) throws -> VideoProject {
        try EditDocument.makeDecoder().decode(VideoProject.self, from: data)
    }
}

/// Undo/redo for any value type, with the same transaction model as `EditHistory`.
public struct Undoable<Value: Equatable & Sendable>: Equatable, Sendable {
    private var snapshots: [Value]
    private var cursor = 0
    private var transactionBase: Value?
    public let limit: Int

    public init(_ initial: Value, limit: Int = 100) {
        self.snapshots = [initial]
        self.limit = max(2, limit)
    }

    public var current: Value { snapshots[cursor] }
    public var canUndo: Bool { cursor > 0 && transactionBase == nil }
    public var canRedo: Bool { cursor < snapshots.count - 1 && transactionBase == nil }
    /// How the value was before the open change, or nil when none is open.
    public var beforeTransaction: Value? { transactionBase }

    public mutating func commit(_ value: Value) {
        if let base = transactionBase {
            transactionBase = nil
            snapshots[cursor] = base
            guard value != base else { return }
        } else {
            guard value != current else { return }
        }
        if cursor < snapshots.count - 1 { snapshots.removeSubrange((cursor + 1)...) }
        snapshots.append(value)
        if snapshots.count > limit { snapshots.removeFirst(snapshots.count - limit) }
        cursor = snapshots.count - 1
    }

    public mutating func update(_ value: Value) {
        if transactionBase == nil { transactionBase = current }
        snapshots[cursor] = value
    }

    public mutating func cancelTransaction() {
        guard let base = transactionBase else { return }
        snapshots[cursor] = base
        transactionBase = nil
    }

    @discardableResult
    public mutating func undo() -> Value? {
        guard canUndo else { return nil }
        cursor -= 1
        return current
    }

    @discardableResult
    public mutating func redo() -> Value? {
        guard canRedo else { return nil }
        cursor += 1
        return current
    }
}
