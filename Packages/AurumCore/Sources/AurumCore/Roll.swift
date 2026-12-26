import Foundation

/// Printing the rest of the roll: one edit's look on other photos. The looks
/// and adjustments carry over. The crop, text, stickers and retouching belong
/// to the photo they were made on and stay there.
public enum Roll {
    /// Frames a free user can print at a time; members have no limit.
    public static let freeFrames = 3

    public static func limit(for entitlement: Entitlement) -> Int? {
        entitlement == .member ? nil : freeFrames
    }

    /// The operations that carry over to other photos.
    public static func carried(from document: EditDocument) -> [EditOperation] {
        document.operations.filter { op in
            guard op.isEnabled else { return false }
            switch op.kind {
            case .look(let look): return look.intensity > 0
            case .adjust(let adjust): return !adjust.isNeutral
            case .retouch: return false
            }
        }
    }

    /// False when the edit has nothing to carry, for example only a crop.
    public static func canContinue(_ document: EditDocument) -> Bool { !carried(from: document).isEmpty }

    /// A new edit of `source` that wears the document's look.
    public static func frame(of document: EditDocument, source: SourceAsset) -> EditDocument {
        var frame = EditDocument(source: source)
        frame.operations = carried(from: document).map { EditOperation(kind: $0.kind) }
        return frame
    }

    /// Photos to offer after printing: those from the same day as the printed
    /// one, nearest in time first, and the most recent ones when that day has no others.
    public static func suggestions<Photo>(for printed: Photo?, from photos: [Photo], date: (Photo) -> Date?, limit: Int, calendar: Calendar = .current) -> (photos: [Photo], sameDay: Bool) {
        if let day = printed.flatMap(date) {
            let sameDay = photos.compactMap { photo -> (Photo, TimeInterval)? in
                guard let d = date(photo), calendar.isDate(d, inSameDayAs: day) else { return nil }
                return (photo, abs(d.timeIntervalSince(day)))
            }
            if !sameDay.isEmpty {
                return (Array(sameDay.sorted { $0.1 < $1.1 }.prefix(limit).map { $0.0 }), true)
            }
        }
        return (Array(photos.prefix(limit)), false)
    }
}
