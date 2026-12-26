package com.aurum.app.reminders

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.aurum.app.MainActivity
import com.aurum.app.R
import com.aurum.app.billing.TrialState
import com.aurum.app.container
import com.aurum.app.l10n.tr
import com.aurum.core.TrialTimeline
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * One local notification, two days before a free trial ends. It is cancelled
 * as soon as the app learns the trial was cancelled, and the store is asked
 * once more just before it would show.
 */
class TrialReminder(private val context: Context) {

    fun sync(trial: TrialState) {
        when (trial) {
            TrialState.Unknown -> Unit
            TrialState.None -> cancel()
            is TrialState.Active -> if (trial.renews) schedule(trial.endsAt) else cancel()
        }
    }

    private fun schedule(endsAt: Instant) {
        val delay = Duration.between(Instant.now(), TrialTimeline.reminderAt(endsAt, ZoneId.systemDefault()))
        // Already shown, or the trial is too short for a reminder.
        if (delay.isNegative) return
        val request = OneTimeWorkRequestBuilder<TrialReminderWorker>()
            .setInitialDelay(delay)
            .setInputData(workDataOf(KEY_ENDS_AT to endsAt.epochSecond))
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(WORK, ExistingWorkPolicy.REPLACE, request)
    }

    private fun cancel() {
        WorkManager.getInstance(context).cancelUniqueWork(WORK)
    }

    enum class Permission { granted, canAsk, refused }

    /** Whether a reminder can be promised. [canExplain] is the activity's `shouldShowRequestPermissionRationale`. */
    fun permission(canExplain: Boolean): Permission {
        val needsGrant = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
        if (needsGrant && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            return if (canExplain || !context.container.prefs.hasAskedForNotifications) Permission.canAsk else Permission.refused
        }
        return if (canNotify(context)) Permission.granted else Permission.refused
    }

    companion object {
        const val CHANNEL = "membership"
        internal const val KEY_ENDS_AT = "endsAt"
        internal const val WORK = "trial-reminder"
        internal const val NOTIFICATION_ID = 1

        internal fun canNotify(context: Context): Boolean {
            val manager = NotificationManagerCompat.from(context)
            if (!manager.areNotificationsEnabled()) return false
            return manager.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
        }
    }
}

class TrialReminderWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    @SuppressLint("MissingPermission") // checked by canNotify
    override suspend fun doWork(): Result {
        val context = applicationContext
        val endsAt = Instant.ofEpochSecond(inputData.getLong(TrialReminder.KEY_ENDS_AT, 0))
        // The phone was off past the end: too late to be of use.
        if (!Instant.now().isBefore(endsAt) || !TrialReminder.canNotify(context)) return Result.success()
        val membership = context.container.membership
        withTimeoutOrNull(STORE_TIMEOUT_MILLIS) { membership.refresh() }
        // Without an answer from the store the reminder still goes out: it was promised, and its text stays true.
        val trial = membership.trial.value
        if (trial == TrialState.None || (trial is TrialState.Active && !trial.renews)) return Result.success()

        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(TrialReminder.CHANNEL, context.tr("Membership"), NotificationManager.IMPORTANCE_DEFAULT),
        )
        val day = endsAt.atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("d MMMM", context.resources.configuration.locales[0]))
        val text = context.tr("If you'd rather not continue, cancel in Google Play before then and you won't be charged.")
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), flags)
        val manage = PendingIntent.getActivity(
            context, 1,
            Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/account/subscriptions?package=${context.packageName}")), flags,
        )
        val notification = NotificationCompat.Builder(context, TrialReminder.CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.tr("Your free trial ends on %@", day))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .addAction(0, context.tr("Manage membership"), manage)
            .setAutoCancel(true)
            .build()
        NotificationManagerCompat.from(context).notify(TrialReminder.NOTIFICATION_ID, notification)
        return Result.success()
    }

    private companion object {
        const val STORE_TIMEOUT_MILLIS = 20_000L
    }
}
