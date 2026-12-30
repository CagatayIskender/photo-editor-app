package com.aurum.app.data

import android.content.Context
import com.aurum.core.PrintFinish
import java.time.Instant
import java.time.YearMonth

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

    /** The newest month whose print the user has opened. */
    var seenMonthlySheet: YearMonth?
        get() = sp.getString(KEY_SEEN_MONTH, null)?.let { runCatching { YearMonth.parse(it) }.getOrNull() }
        set(value) = sp.edit().putString(KEY_SEEN_MONTH, value?.toString()).apply()

    /** What was deleted but can still be taken back, so an app closed meanwhile offers it again. */
    var removals: List<Removal>
        get() = sp.getString(KEY_REMOVALS, "")!!.lines().mapNotNull(Removal::decode)
        set(value) = sp.edit().putString(KEY_REMOVALS, value.joinToString("\n") { it.encoded() }).apply()

    /** The one-time note on the canvas that a double tap shows the photo at its actual size. */
    var hasSeenZoomHint: Boolean
        get() = sp.getBoolean(KEY_ZOOM_HINT, false)
        set(value) = sp.edit().putBoolean(KEY_ZOOM_HINT, value).apply()

    /** What the last photo was printed on, so the next save starts there. */
    var printFinish: PrintFinish
        get() = PrintFinish.entries.firstOrNull { it.name == sp.getString(KEY_FINISH, null) } ?: PrintFinish.plain
        set(value) = sp.edit().putString(KEY_FINISH, value.name).apply()

    /** Whether the last photo was saved with its date. */
    var stampsDate: Boolean
        get() = sp.getBoolean(KEY_STAMP, false)
        set(value) = sp.edit().putBoolean(KEY_STAMP, value).apply()

    /** Whether the Studio's dial ticks out loud. */
    var dialSound: Boolean
        get() = sp.getBoolean(KEY_DIAL_SOUND, false)
        set(value) = sp.edit().putBoolean(KEY_DIAL_SOUND, value).apply()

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
        const val KEY_SEEN_MONTH = "aurum.monthlySheet.seen"
        const val KEY_REMOVALS = "aurum.removals"
        const val KEY_DIAL_SOUND = "aurum.dialSound"
        const val KEY_FINISH = "aurum.printFinish"
        const val KEY_STAMP = "aurum.stampsDate"
        const val KEY_ZOOM_HINT = "aurum.zoomHint.seen"
        const val KEY_DEBUG_MEMBER = "aurum.debug.member"
    }
}
