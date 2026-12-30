import Foundation

/// One finished picture saved to the library: a photo, a collage or a whole carousel.
public struct PrintRecord: Codable, Equatable, Identifiable, Sendable {
    public static let photo = "photo"
    public static let collage = "collage"
    public static let carousel = "carousel"
    /// A video's poster. The monthly sheet leaves these out.
    public static let video = "video"

    public var id: UUID
    public var createdAt: Date
    /// `photo`, `collage` or `carousel`. A string, so a kind added later still loads in an older app.
    public var kind: String
    /// The edit a photo was made from.
    public var documentID: UUID?
    /// The topmost look, if any.
    public var lookID: String?
    /// The saved photo in the library, when known. With add-only access it can't be read until the user allows more.
    public var assetID: String?
    public var width: Int
    public var height: Int
    /// Shared by the frames printed together with "same look for the rest of the roll".
    public var rollID: UUID?
    /// Where the photo is inside its paper or film; nil when the photo fills the print.
    public var window: NormalizedRect?

    public init(id: UUID = UUID(), createdAt: Date = Date(), kind: String = PrintRecord.photo, documentID: UUID? = nil, lookID: String? = nil, assetID: String? = nil, width: Int, height: Int, rollID: UUID? = nil, window: NormalizedRect? = nil) {
        self.id = id
        self.createdAt = createdAt.wholeSeconds
        self.kind = kind
        self.documentID = documentID
        self.lookID = lookID
        self.assetID = assetID
        self.width = width
        self.height = height
        self.rollID = rollID
        self.window = window
    }

    /// Width over height of the photo itself, without its paper or film.
    public var photoRatio: Double {
        (Double(width) * (window?.width ?? 1)) / max(Double(height) * (window?.height ?? 1), 1)
    }
}
