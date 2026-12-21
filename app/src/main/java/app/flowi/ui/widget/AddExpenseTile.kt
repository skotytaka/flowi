package app.flowi.ui.widget

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import app.flowi.FlowiApplication
import app.flowi.data.notify.OpenTarget
import app.flowi.ui.strings.kT
import app.flowi.ui.strings.t
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Quick Settings: "Add expense". Asks to unlock the phone first; Flowi's own lock comes after that. */
class AddExpenseTile : TileService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onStartListening() {
        scope.launch {
            val language = runCatching { (application as FlowiApplication).container.settings.observe().first().language }.getOrDefault("en")
            // the tile may have gone again by now
            qsTile?.apply {
                state = Tile.STATE_INACTIVE          // a button, not something that is on or off
                label = t(kT[language] ?: kT.getValue("en"), "add_expense")
                updateTile()
            }
        }
    }

    override fun onDestroy() { scope.cancel(); super.onDestroy() }

    override fun onClick() {
        if (isLocked) unlockAndRun { open() } else open()
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")     // the only way before Android 14
    private fun open() {
        val intent = OpenTarget.intent(this, OpenTarget.ADD_EXPENSE)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, REQUEST, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        } else {
            @Suppress("DEPRECATION") startActivityAndCollapse(intent)
        }
    }

    private companion object { const val REQUEST = 9001 }
}
