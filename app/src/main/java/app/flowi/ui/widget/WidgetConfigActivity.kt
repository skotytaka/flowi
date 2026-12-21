package app.flowi.ui.widget

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.state.getAppWidgetState
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import app.flowi.FlowiApplication
import app.flowi.domain.model.Category
import app.flowi.ui.FlowiThemed
import app.flowi.ui.components.SquareOptionRow
import app.flowi.ui.lock.LockScreen
import app.flowi.ui.strings.t
import app.flowi.ui.theme.AppThemeData
import kotlinx.coroutines.launch

/** Asks which goal or category a new widget shows. Behind the app lock, like the app itself. */
class WidgetConfigActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val widgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        val result = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
        setResult(Activity.RESULT_CANCELED, result)      // leaving without a choice adds no widget
        val provider = AppWidgetManager.getInstance(this).getAppWidgetInfo(widgetId)?.provider?.className
        if (provider == null) { finish(); return }
        val goals = provider == GoalWidgetReceiver::class.java.name
        val app = application as FlowiApplication
        val state = WidgetState.observe(app.container, app.lock)

        setContent {
            val s by state.collectAsStateWithLifecycle(null)
            val locked by app.lock.locked.collectAsStateWithLifecycle()
            val current by produceState<Long?>(null) {
                value = runCatching {
                    getAppWidgetState(this@WidgetConfigActivity, PreferencesGlanceStateDefinition, GlanceAppWidgetManager(this@WidgetConfigActivity).getGlanceIdBy(widgetId))[WIDGET_CATEGORY]
                }.getOrNull()
            }
            val now = s ?: return@setContent
            FlowiThemed(now.settings) { th, tr ->
                if (locked) LockScreen(app.lock, now.settings.theme, th, tr, onForgot = null)
                else WidgetChoice(now.lines.map { it.category }.filter { !goals || it.id in now.goals }, goals, current, th, tr) { id ->
                    lifecycleScope.launch {
                        val glanceId = GlanceAppWidgetManager(this@WidgetConfigActivity).getGlanceIdBy(widgetId)
                        updateAppWidgetState(this@WidgetConfigActivity, glanceId) { it[WIDGET_CATEGORY] = id }
                        (if (goals) GoalWidget() else CategoryWidget()).update(this@WidgetConfigActivity, glanceId)
                        setResult(Activity.RESULT_OK, result)
                        finish()
                    }
                }
            }
        }
    }
}

@Composable
fun WidgetChoice(options: List<Category>, goals: Boolean, current: Long?, th: AppThemeData, tr: Map<String, String>, onPick: (Long) -> Unit) {
    Column(Modifier.fillMaxSize().background(th.bg).safeDrawingPadding().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(t(tr, "widget_choose"), color = th.fg, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        if (options.isEmpty()) Text(t(tr, if (goals) "widget_no_goals" else "no_items"), color = th.fg.copy(alpha = 0.7f), fontSize = 14.sp, lineHeight = 20.sp)
        options.forEach { c -> SquareOptionRow(c.name, c.id == current, th) { onPick(c.id) } }
    }
}
