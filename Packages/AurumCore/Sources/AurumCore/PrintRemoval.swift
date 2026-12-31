import Foundation

extension PrintRecord {
    /// Only the last visible print of an existing, finished edit takes that edit with it.
    public func editToRemove(visible: [PrintRecord], modifiedAt: Date?) -> UUID? {
        guard let edit = documentID, let modifiedAt, modifiedAt <= createdAt,
              !visible.contains(where: { $0.id != id && $0.documentID == edit }) else { return nil }
        return edit
    }
}
