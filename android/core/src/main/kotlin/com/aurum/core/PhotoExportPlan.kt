package com.aurum.core

/** A proof, its permitted output and the way to save for free describe one edit together. */
class PhotoExportPlan(val document: EditDocument, val entitlement: Entitlement, catalog: LookCatalog) {
    val decision = ExportGate.decision(document, entitlement, catalog)
    val marked = (decision as? ExportDecision.Allowed)?.watermark == true
    val alternative = if (decision is ExportDecision.RequiresMembership) ExportGate.freeAlternative(document, catalog) else null

    /** Recheck after a permission dialog, keeping an explicitly chosen free edit. */
    fun forSave(edit: EditDocument, current: Entitlement, catalog: LookCatalog): PhotoExportPlan =
        if (edit == document && current == entitlement) this else PhotoExportPlan(edit, current, catalog)
}
