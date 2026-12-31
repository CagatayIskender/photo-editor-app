import Foundation

/// Keep the last render for undo. Only show its still frame while an ordinary update is in flight.
public struct VideoPreview: Equatable, Sendable {
    private enum Phase: Sendable { case empty, loading, updating, ready, failed }

    public private(set) var key: VideoProject?
    private var built: VideoProject?
    private var phase: Phase = .empty

    public init() {}

    public var isBuilding: Bool { phase == .loading || phase == .updating }
    public var canPlay: Bool { phase == .ready }
    public var showsPicture: Bool { canPlay || phase == .updating }
    public var failed: Bool { phase == .failed }

    /// Live text and timestamps don't change the video, even during a build.
    public func request(_ project: VideoProject, retry: Bool = false) -> VideoPreview {
        var next = project
        next.layers = []
        next.modifiedAt = next.createdAt
        guard next != key || (retry && failed) else { return self }
        var result = self
        result.key = next
        if next.clips.isEmpty { result.phase = .empty }
        else if next == built { result.phase = .ready }
        else { result.phase = showsPicture ? .updating : .loading }
        return result
    }

    public func succeeded() -> VideoPreview {
        var result = self
        result.built = key
        result.phase = .ready
        return result
    }

    public func failedBuild() -> VideoPreview {
        var result = self
        result.phase = .failed
        return result
    }
}
