import Foundation

/// Something the user deleted a moment ago and can still take back. Until
/// then it is hidden, not deleted.
public struct Removal: Codable, Hashable, Sendable {
    public enum Kind: String, Codable, Sendable { case draft, preset, print }

    public let kind: Kind
    public let id: UUID
    /// The edit that goes with a print.
    public let edit: UUID?

    public init(kind: Kind, id: UUID, edit: UUID? = nil) {
        self.kind = kind
        self.id = id
        self.edit = edit
    }
}
