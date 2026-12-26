import Foundation

/// A video as it was left: the edit, and where the user stood in it. The
/// Android app writes the same JSON.
public struct VideoDraft: Codable, Equatable, Identifiable, Sendable {
    public var project: VideoProject
    /// Timeline position, seconds.
    public var playhead: Seconds
    public var selectedClipID: UUID?

    public var id: UUID { project.id }

    public init(project: VideoProject, playhead: Seconds = 0, selectedClipID: UUID? = nil) {
        self.project = project
        self.playhead = playhead
        self.selectedClipID = selectedClipID
    }

    /// Every photo and clip the edit needs, each once.
    public var mediaIdentifiers: Set<String> { Set(project.clips.map(\.source.localIdentifier)) }

    /// The same edit without the clips made from `missing` media. The clip
    /// that becomes first starts without a transition.
    public func without(_ missing: Set<String>) -> VideoDraft {
        var draft = self
        draft.project.clips.removeAll { missing.contains($0.source.localIdentifier) }
        guard draft.project.clips.count != project.clips.count else { return self }
        if !draft.project.clips.isEmpty { draft.project.clips[0].transitionIn = .cut }
        if !draft.project.clips.contains(where: { $0.id == selectedClipID }) { draft.selectedClipID = nil }
        return draft
    }

    public func encoded() throws -> Data {
        try EditDocument.makeEncoder().encode(self)
    }

    public static func decode(from data: Data) throws -> VideoDraft {
        try EditDocument.makeDecoder().decode(VideoDraft.self, from: data)
    }
}
