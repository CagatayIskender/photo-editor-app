import Foundation
import AurumServices

/// Something the user started and has not printed yet: what the Salon offers
/// to continue and the Vault keeps under Drafts.
public struct UnfinishedWork: Identifiable, Equatable, Sendable {
    public enum Kind: Equatable, Sendable { case photo, video, collage, carousel, depthMotion }

    public let id: UUID
    public let kind: Kind
    public let title: String
    public let modifiedAt: Date
    public let thumbnailURL: URL?
    /// The picture is still that of an earlier state.
    public let isPictureBehind: Bool
    /// The length of a video in seconds; nil for anything else.
    public let duration: Double?

    init(_ draft: DraftSummary) {
        id = draft.id
        kind = .photo
        // The store names drafts without looks in English.
        title = draft.title == "Untitled edit" ? String(localized: "Untitled edit") : draft.title
        modifiedAt = draft.modifiedAt
        thumbnailURL = draft.thumbnailURL
        isPictureBehind = draft.isPictureBehind
        duration = nil
    }

    /// `title` is the video's template or look; nil when it has neither.
    init(_ draft: VideoDraftSummary, title: String?) {
        id = draft.id
        kind = .video
        self.title = title ?? String(localized: "Video")
        modifiedAt = draft.modifiedAt
        thumbnailURL = draft.thumbnailURL
        isPictureBehind = false
        duration = draft.duration
    }

    init(_ draft: AtelierDraftSummary) {
        id = draft.id
        switch draft.kind {
        case .collage:
            kind = .collage
            title = String(localized: "Collage")
        case .carousel:
            kind = .carousel
            title = String(localized: "Carousel")
        case .depthMotion:
            kind = .depthMotion
            title = String(localized: "3D Motion")
        }
        modifiedAt = draft.modifiedAt
        thumbnailURL = draft.thumbnailURL
        isPictureBehind = draft.isPictureBehind
        duration = nil
    }

    /// The drafts that still wait for their print, newest first. An edit is
    /// finished when it was printed at or after its last change; changing it
    /// again makes it unfinished again.
    static func list(drafts: [DraftSummary], others: [UnfinishedWork] = [], prints: [PrintSummary]) -> [UnfinishedWork] {
        var printedAt: [UUID: Date] = [:]
        for print in prints {
            guard let id = print.record.documentID else { continue }
            printedAt[id] = max(printedAt[id] ?? .distantPast, print.record.createdAt)
        }
        return (drafts.map { UnfinishedWork($0) } + others)
            .filter { work in printedAt[work.id].map { $0 < work.modifiedAt } ?? true }
            .sorted { $0.modifiedAt > $1.modifiedAt }
    }
}
