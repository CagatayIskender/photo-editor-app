import Foundation

/// What a free user can save when an edit uses member items: the same edit
/// with each member look swapped for the free look closest to it.
public struct FreeAlternative: Equatable, Sendable {
    public var document: EditDocument
    /// The free look that stands in for the topmost member look.
    public var look: LookRecipe
    /// The member look it stands in for.
    public var replaced: LookRecipe
    /// Member items with no free counterpart, which are left out: retouching and members' stickers.
    public var leftOut: [PremiumItem]
}

extension ExportGate {
    /// The closest free look to an edit's member look, or nil when no member
    /// look is in use. `nearestFree` in the catalogue is measured over real
    /// photos; see tools/generate_catalog.py.
    public static func freeAlternative(for document: EditDocument, catalog: LookCatalog) -> FreeAlternative? {
        let items = premiumItems(in: document, catalog: catalog)
        let lookIDs = Set(items.compactMap { item -> String? in
            if case .look(let id, _) = item { return id }
            return nil
        })
        var doc = document
        var stand: LookRecipe?
        var replaced: LookRecipe?
        for i in doc.operations.indices where doc.operations[i].isEnabled {
            guard case .look(var application) = doc.operations[i].kind, lookIDs.contains(application.lookID),
                  let member = catalog.look(id: application.lookID), let free = catalog.nearestFree(to: member) else { continue }
            application.lookID = free.id
            doc.operations[i].kind = .look(application)
            stand = free
            replaced = member
        }
        guard let stand, let replaced else { return nil }
        return FreeAlternative(
            document: strippingPremium(from: doc, catalog: catalog),
            look: stand,
            replaced: replaced,
            leftOut: items.filter { item in
                if case .look = item { return false }
                return true
            }
        )
    }
}

extension LookCatalog {
    /// The free look closest to `look`; the look itself when it is free.
    public func nearestFree(to look: LookRecipe) -> LookRecipe? {
        if look.tier == .free { return look }
        if let id = look.nearestFree, let near = self.look(id: id), near.tier == .free { return near }
        return looks.first { $0.collection == look.collection && $0.tier == .free } ?? looks.first { $0.tier == .free }
    }
}
