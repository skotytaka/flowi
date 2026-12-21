package app.flowi.data.recurring

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.flowi.FlowiApplication
import app.flowi.ui.widget.updateWidgets
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.util.concurrent.TimeUnit

/**
 * Once a day, shortly after midnight (no network needed): adds the recurring
 * entries that are due, fills the inbox, and posts the day's notifications.
 * Catch-up is idempotent, so a late, repeated or missed run (phone off) is
 * harmless: the next run, or the next app start, adds what is missing.
 */
class RecurringWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val c = (applicationContext as FlowiApplication).container
        runCatching { c.recurring.catchUp() }
            .onSuccess { Log.i("Flowi", "Recurring: $it") }
            .onFailure { Log.e("Flowi", "Recurring catch-up failed", it) }
        runCatching { c.plan.updateRollovers() }
            .onFailure { Log.e("Flowi", "Rollover failed", it) }
        runCatching { c.notifier.daily() }
            .onFailure { Log.e("Flowi", "Notifications failed", it) }
        // a new day: other "days left", maybe a new budget month
        runCatching { updateWidgets(applicationContext) }
            .onFailure { Log.e("Flowi", "Widgets were not updated", it) }
        return Result.success()
    }

    companion object {
        private const val PERIODIC = "flowi_recurring"

        fun schedule(context: Context) {
            val now = LocalDateTime.now()
            val next = LocalDate.now().plusDays(1).atTime(LocalTime.of(0, 5))
            val request = PeriodicWorkRequestBuilder<RecurringWorker>(1, TimeUnit.DAYS)
                .setInitialDelay(Duration.between(now, next).toMinutes().coerceAtLeast(1), TimeUnit.MINUTES)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}
