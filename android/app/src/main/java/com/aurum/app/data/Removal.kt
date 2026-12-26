package com.aurum.app.data

import java.util.UUID

/** Something the user deleted a moment ago and can still take back. Until then it is hidden, not deleted. */
data class Removal(
    val kind: Kind,
    val id: UUID,
    /** The edit that goes with a print. */
    val edit: UUID? = null,
) {
    enum class Kind { draft, preset, print }

    fun encoded(): String = listOfNotNull(kind.name, id, edit).joinToString(" ")

    companion object {
        fun decode(text: String): Removal? = runCatching {
            val parts = text.split(' ')
            Removal(Kind.valueOf(parts[0]), UUID.fromString(parts[1]), parts.getOrNull(2)?.let(UUID::fromString))
        }.getOrNull()
    }
}
