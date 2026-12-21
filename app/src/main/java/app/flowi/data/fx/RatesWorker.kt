package app.flowi.data.fx

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.flowi.FlowiApplication
import java.util.concurrent.TimeUnit

/**
 * Once a day, with a network connection: download exchange rates if an
 * account uses another currency than the main one. Otherwise does nothing
 * (and sends nothing).
 */
class RatesWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val c = (applicationContext as FlowiApplication).container
        val result = runCatching { c.rates.refresh(automatic = true) }
            .onFailure { Log.e("Flowi", "Exchange-rate update crashed", it) }.getOrNull()
        Log.i("Flowi", "Exchange rates: $result")
        runCatching { app.flowi.ui.widget.updateWidgets(applicationContext) }
            .onFailure { Log.e("Flowi", "Widgets were not updated", it) }
        // A failure keeps the cached rates; tomorrow's run tries again.
        return Result.success()
    }

    companion object {
        private const val PERIODIC = "flowi_fx_rates"

        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<RatesWorker>(1, TimeUnit.DAYS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}
