package com.aurum.core

import kotlinx.serialization.Serializable
import java.time.Instant

/** A seasonal drop: a limited-time bundle of looks, templates and stickers. */
@Serializable
data class Drop(
    val id: String,
    val title: String,
    @Serializable(with = InstantSerializer::class) val startsAt: Instant,
    /** Exclusive. */
    @Serializable(with = InstantSerializer::class) val endsAt: Instant,
    val lookIDs: List<String> = emptyList(),
    val templateIDs: List<String> = emptyList(),
    val stickerIDs: List<String> = emptyList(),
    val tier: Tier = Tier.free,
) {
    fun isActive(at: Instant) = !startsAt.isAfter(at) && at.isBefore(endsAt)

    companion object {
        fun of(id: String, title: String, startsAt: Instant, endsAt: Instant, lookIDs: List<String> = emptyList(), templateIDs: List<String> = emptyList(), stickerIDs: List<String> = emptyList(), tier: Tier = Tier.free) =
            Drop(id, title, startsAt.wholeSeconds, endsAt.wholeSeconds, lookIDs, templateIDs, stickerIDs, tier)
    }
}

/** The drop calendar, Content/drops.json. */
@Serializable
data class DropSchedule(val drops: List<Drop>) {
    sealed class ValidationError(message: String) : Exception(message) {
        data class DuplicateID(val id: String) : ValidationError("Duplicate drop $id")
        data class EndsBeforeStart(val id: String) : ValidationError("Drop $id ends before it starts")
    }

    fun validate() {
        val seen = HashSet<String>()
        for (drop in drops) {
            if (!seen.add(drop.id)) throw ValidationError.DuplicateID(drop.id)
            if (!drop.endsAt.isAfter(drop.startsAt)) throw ValidationError.EndsBeforeStart(drop.id)
        }
    }

    /** Drops running at [date], most recently started first. */
    fun active(date: Instant): List<Drop> = drops.filter { it.isActive(date) }
        .sortedWith(compareByDescending<Drop> { it.startsAt }.thenBy { it.id })

    /** Drops not started by [date], soonest first. */
    fun upcoming(date: Instant): List<Drop> = drops.filter { it.startsAt.isAfter(date) }
        .sortedWith(compareBy<Drop> { it.startsAt }.thenBy { it.id })

    fun encoded(): String = AurumJson.encodeCanonical(serializer(), this)

    companion object {
        fun decode(json: String): DropSchedule {
            val s = AurumJson.format.decodeFromString(serializer(), json)
            s.validate()
            return s
        }
    }
}
