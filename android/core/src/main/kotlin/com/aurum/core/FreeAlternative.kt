package com.aurum.core

/**
 * What a free user can save when an edit uses member items: the same edit with
 * each member look swapped for the free look closest to it.
 */
data class FreeAlternative(
    val document: EditDocument,
    /** The free look that stands in for the topmost member look. */
    val look: LookRecipe,
    /** The member look it stands in for. */
    val replaced: LookRecipe,
    /** Member items with no free counterpart, which are left out: retouching and members' stickers. */
    val leftOut: List<PremiumItem>,
)

/**
 * The closest free look to an edit's member look, or null when no member look
 * is in use. `nearestFree` in the catalogue is measured over real photos; see
 * tools/generate_catalog.py.
 */
fun ExportGate.freeAlternative(document: EditDocument, catalog: LookCatalog): FreeAlternative? {
    val items = premiumItems(document, catalog)
    val lookIDs = items.mapNotNull { (it as? PremiumItem.Look)?.id }.toSet()
    var stand: LookRecipe? = null
    var replaced: LookRecipe? = null
    val operations = document.operations.map { op ->
        val application = (op.kind as? OperationKind.Look)?.look ?: return@map op
        if (!op.isEnabled || application.lookID !in lookIDs) return@map op
        val member = catalog.look(application.lookID) ?: return@map op
        val free = catalog.nearestFree(member) ?: return@map op
        stand = free
        replaced = member
        op.copy(kind = OperationKind.Look(application.copy(lookID = free.id)))
    }
    val look = stand ?: return null
    return FreeAlternative(
        document = strippingPremium(document.copy(operations = operations), catalog),
        look = look,
        replaced = replaced!!,
        leftOut = items.filter { it !is PremiumItem.Look },
    )
}

/** The free look closest to [look]; the look itself when it is free. */
fun LookCatalog.nearestFree(look: LookRecipe): LookRecipe? {
    if (look.tier == Tier.free) return look
    return look.nearestFree?.let(::look)?.takeIf { it.tier == Tier.free }
        ?: looks.firstOrNull { it.collection == look.collection && it.tier == Tier.free }
        ?: looks.firstOrNull { it.tier == Tier.free }
}
