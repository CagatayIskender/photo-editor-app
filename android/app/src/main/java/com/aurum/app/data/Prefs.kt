package com.aurum.app.data

import android.content.Context
import com.aurum.core.DayStamp
import com.aurum.core.Streak
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId

/** Small per-device preferences, the Android counterpart of the iOS `Preferences`. */
class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("aurum", Context.MODE_PRIVATE)

    var hasCompletedOnboarding: Boolean
        get() = sp.getBoolean(KEY_ONBOARDED, false)
        set(value) = sp.edit().putBoolean(KEY_ONBOARDED, value).apply()

    /** The collections of the looks kept on the six frames, the latest first. */
    var vibes: List<String>
        get() = sp.getString(KEY_VIBES, "")!!.split(',').filter { it.isNotEmpty() }
        set(value) = sp.edit().putString(KEY_VIBES, value.joinToString(",")).apply()

    /** Remembers the collection of a look the person kept, so the next photo's frames start from it. */
    fun learnTaste(collectionID: String) {
        vibes = (listOf(collectionID) + (vibes - collectionID)).take(MAX_VIBES)
    }

    var favouriteLookIDs: Set<String>
        get() = sp.getStringSet(KEY_FAVOURITES, emptySet())!!.toSet()
        set(value) = sp.edit().putStringSet(KEY_FAVOURITES, value).apply()

    var streak: Streak
        get() {
            val day = sp.getString(KEY_STREAK_DAY, null)?.split('-')?.mapNotNull { it.toIntOrNull() }
            val last = if (day != null && day.size == 3) DayStamp(day[0], day[1], day[2]) else null
            return Streak(last, sp.getInt(KEY_STREAK_LENGTH, 0), sp.getInt(KEY_STREAK_BEST, 0))
        }
        set(value) {
            sp.edit()
                .putString(KEY_STREAK_DAY, value.lastDay?.let { "${it.year}-${it.month}-${it.day}" })
                .putInt(KEY_STREAK_LENGTH, value.length)
                .putInt(KEY_STREAK_BEST, value.best)
                .apply()
        }

    fun recordCreation(now: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault()) {
        streak = streak.record(now, zone)
    }

    /** The newest month whose print the user has opened. */
    var seenMonthlySheet: YearMonth?
        get() = sp.getString(KEY_SEEN_MONTH, null)?.let { runCatching { YearMonth.parse(it) }.getOrNull() }
        set(value) = sp.edit().putString(KEY_SEEN_MONTH, value?.toString()).apply()

    /** Only used by the debug membership store. */
    var debugMember: Boolean
        get() = sp.getBoolean(KEY_DEBUG_MEMBER, false)
        set(value) = sp.edit().putBoolean(KEY_DEBUG_MEMBER, value).apply()

    /** Only used by the debug membership store. */
    var debugTrialEndsAt: Instant?
        get() = sp.getLong(KEY_DEBUG_TRIAL, 0).takeIf { it > 0 }?.let(Instant::ofEpochSecond)
        set(value) = sp.edit().putLong(KEY_DEBUG_TRIAL, value?.epochSecond ?: 0).apply()

    /**
     * Trial length of the offer last taken for a product. Google Play tells
     * the app when a membership was bought but not that it began with a trial.
     */
    fun trialDays(productId: String): Int = sp.getInt(KEY_TRIAL_DAYS + productId, 0)
    fun setTrialDays(productId: String, days: Int) = sp.edit().putInt(KEY_TRIAL_DAYS + productId, days).apply()

    /** True once the system has asked about notifications; Android does not ask again after a refusal. */
    var hasAskedForNotifications: Boolean
        get() = sp.getBoolean(KEY_ASKED_NOTIFICATIONS, false)
        set(value) = sp.edit().putBoolean(KEY_ASKED_NOTIFICATIONS, value).apply()

    private companion object {
        const val KEY_DEBUG_TRIAL = "aurum.debug.trialEndsAt"
        const val KEY_TRIAL_DAYS = "aurum.trialDays."
        const val KEY_ASKED_NOTIFICATIONS = "aurum.askedNotifications"
        const val MAX_VIBES = 3
        const val KEY_ONBOARDED = "aurum.onboarded"
        const val KEY_VIBES = "aurum.vibes"
        const val KEY_FAVOURITES = "aurum.favouriteLooks"
        const val KEY_STREAK_DAY = "aurum.streak.day"
        const val KEY_STREAK_LENGTH = "aurum.streak.length"
        const val KEY_STREAK_BEST = "aurum.streak.best"
        const val KEY_SEEN_MONTH = "aurum.monthlySheet.seen"
        const val KEY_DEBUG_MEMBER = "aurum.debug.member"
    }
}
