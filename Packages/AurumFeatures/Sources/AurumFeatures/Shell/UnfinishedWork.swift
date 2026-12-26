import Foundation
import AurumServices

/// Something the user started and has not printed yet: what the Salon offers
/// to continue and the Vault keeps under Drafts.
public struct UnfinishedWork: Identifiable, Equatable, Sendable {
    public let id: UUID
    public let title: String
    public let modifiedAt: Date
    public let thumbnailURL: URL?
    /// The length of a video in seconds; nil for a photo.
    public let duration: Double?

    public var isVideo: Bool { duration != nil }

    init(_ draft: DraftSummary) {
        id = draft.id
        // The store names drafts without looks in English.
        title = draft.title == "Untitled edit" ? String(localized: "Untitled edit") : draft.title
        modifiedAt = draft.modifiedAt
        thumbnailURL = draft.thumbnailURL
        duration = nil
    }

    /// `title` is the video's template or look; nil when it has neither.
    init(_ draft: VideoDraftSummary, title: String?) {
        id = draft.id
        self.title = title ?? String(localized: "Video")
        modifiedAt = draft.modifiedAt
        thumbnailURL = draft.thumbnailURL
        duration = draft.duration
    }

    /// The drafts that still wait for their print, newest first. An edit is
    /// finished when it was printed at or after its last change; changing it
    /// again makes it unfinished again.
    static func list(drafts: [DraftSummary], videos: [UnfinishedWork] = [], prints: [PrintSummary]) -> [UnfinishedWork] {
        var printedAt: [UUID: Date] = [:]
        for print in prints {
            guard let id = print.record.documentID else { continue }
            printedAt[id] = max(printedAt[id] ?? .distantPast, print.record.createdAt)
        }
        return (drafts.map { UnfinishedWork($0) } + videos)
            .filter { work in printedAt[work.id].map { $0 < work.modifiedAt } ?? true }
            .sorted { $0.modifiedAt > $1.modifiedAt }
    }
}
