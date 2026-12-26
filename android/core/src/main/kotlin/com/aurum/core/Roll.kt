package com.aurum.core

/**
 * Printing the rest of the roll: one edit's look on other photos. The looks
 * and adjustments carry over. The crop, text, stickers and retouching belong
 * to the photo they were made on and stay there.
 */
object Roll {
    /** Frames a free user can print at a time; members have no limit. */
    const val FREE_FRAMES = 3

    fun limit(entitlement: Entitlement): Int? = if (entitlement == Entitlement.member) null else FREE_FRAMES

    /** The operations that carry over to other photos. */
    fun carried(document: EditDocument): List<EditOperation> = document.operations.filter { op ->
        op.isEnabled && when (val k = op.kind) {
            is OperationKind.Look -> k.look.intensity > 0
            is OperationKind.Adjust -> !k.adjust.isNeutral
            is OperationKind.Retouch -> false
        }
    }

    /** False when the edit has nothing to carry, for example only a crop. */
    fun canContinue(document: EditDocument): Boolean = carried(document).isNotEmpty()

    /** A new edit of [source] that wears [document]'s look. */
    fun frame(document: EditDocument, source: SourceAsset): EditDocument = EditDocument(
        source = source,
        operations = carried(document).map { EditOperation(kind = it.kind) },
    )
}
