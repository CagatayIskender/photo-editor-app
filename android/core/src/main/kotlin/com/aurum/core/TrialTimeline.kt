package com.aurum.core

import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * A free trial laid out day by day: today, the reminder, the day membership
 * starts. The paywall draws it and the reminder is scheduled from it, so what
 * is promised and what happens come from the same dates.
 */
data class TrialTimeline(val startsAt: Instant, val days: Int, val zone: ZoneId) {
    /** When the store starts charging, unless the trial was cancelled. */
    val endsAt: Instant = startsAt.plus(Duration.ofDays(days.toLong()))

    /** When to remind, or null when the trial is too short for a useful reminder. */
    val reminderAt: Instant? = if (days < MIN_DAYS_FOR_REMINDER) null else reminderAt(endsAt, zone)

    /** Calendar days after the start on which the reminder comes. */
    val reminderDay: Int? = reminderAt?.let { ChronoUnit.DAYS.between(startsAt.atZone(zone).toLocalDate(), it.atZone(zone).toLocalDate()).toInt() }

    companion object {
        const val LEAD_DAYS = 2
        const val MIN_DAYS_FOR_REMINDER = 3
        private val EARLIEST = LocalTime.of(10, 0)
        private val LATEST = LocalTime.of(20, 0)

        /**
         * Two days before the trial ends, moved into waking hours of the same
         * day. That leaves at least a day and a half, more than the 24 hours
         * the App Store asks for to cancel a trial.
         */
        fun reminderAt(endsAt: Instant, zone: ZoneId): Instant {
            val local = endsAt.atZone(zone).minusDays(LEAD_DAYS.toLong())
            val time = local.toLocalTime()
            return when {
                time < EARLIEST -> local.with(EARLIEST)
                time > LATEST -> local.with(LATEST)
                else -> local
            }.toInstant()
        }
    }
}
