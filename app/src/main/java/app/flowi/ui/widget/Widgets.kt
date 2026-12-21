package app.flowi.ui.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.Preferences
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.LinearProgressIndicator
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.color.ColorProvider
import androidx.glance.currentState
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextAlign
import androidx.glance.text.TextStyle
import app.flowi.FlowiApplication
import app.flowi.R
import app.flowi.data.notify.OpenTarget
import app.flowi.domain.currency.Currencies
import app.flowi.domain.model.Money
import app.flowi.ui.components.AmountMasker
import app.flowi.ui.components.Spoken
import app.flowi.ui.strings.Formats
import app.flowi.ui.strings.kT
import app.flowi.ui.strings.t
import app.flowi.ui.theme.AppThemeData
import app.flowi.ui.theme.kBad
import app.flowi.ui.theme.kGood
import app.flowi.ui.theme.kThemes
import kotlinx.coroutines.flow.first

/** Theme, texts and numbers for one widget. */
class WidgetScope(val s: WidgetState, val th: AppThemeData, val tr: Map<String, String>, /** The app reads the other way than the phone. */ val mirrored: Boolean) {
    fun money(m: Money, currency: String = s.settings.currency): String {
        val text = AmountMasker.text(m, Currencies.symbol(currency), s.masked, s.settings.language)
        return if (s.settings.language == "ar") "\u2066$text\u2069" else text
    }
}

/** A fixed color, whatever the phone's own light or dark mode is: widgets follow Flowi's theme. */
private fun fixed(c: Color) = ColorProvider(day = c, night = c)

private fun GlanceModifier.shape(drawable: Int, color: Color) = background(ImageProvider(drawable), colorFilter = ColorFilter.tint(fixed(color)))

/** Base of all widgets: loads the numbers and keeps them current while the widget is composed. */
abstract class FlowiWidget : GlanceAppWidget() {
    override val sizeMode: SizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val app = context.applicationContext as FlowiApplication
        val flow = WidgetState.observe(app.container, app.lock)
        val first = flow.first()
        provideContent {
            val s by remember { flow }.collectAsState(first)
            Themed(s) { Content() }
        }
    }

    @Composable abstract fun WidgetScope.Content()

    @Composable
    fun Themed(s: WidgetState, content: @Composable WidgetScope.() -> Unit) {
        val rtlPhone = LocalContext.current.resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
        WidgetScope(
            s, kThemes[s.settings.theme] ?: kThemes.getValue("black"), kT[s.settings.language] ?: kT.getValue("en"),
            mirrored = rtlPhone != (s.settings.language == "ar"),
        ).content()
    }
}

@Composable
private fun WidgetScope.Card(open: Intent, content: @Composable () -> Unit) {
    Column(
        GlanceModifier.fillMaxSize().shape(R.drawable.widget_card, th.cardBg).padding(horizontal = 14.dp, vertical = 8.dp).clickable(actionStartActivity(open)),
        verticalAlignment = Alignment.CenterVertically, horizontalAlignment = if (mirrored) Alignment.End else Alignment.Start,
    ) { content() }
}

@Composable
private fun WidgetScope.Line(text: String, size: TextUnit, color: Color = th.fg, bold: Boolean = false, lines: Int = 1, modifier: GlanceModifier = GlanceModifier) =
    // the isolate keeps Arabic sentences right to left on a phone that is not
    Text(if (s.settings.language == "ar") "\u2067$text\u2069" else text, Spoken.of(text, s.settings.language)?.let { said -> modifier.semantics { contentDescription = said } } ?: modifier, TextStyle(fixed(color), size, if (bold) FontWeight.Bold else FontWeight.Normal, textAlign = if (mirrored) TextAlign.End else TextAlign.Start), maxLines = lines)

/** Quieter text; mixed with the background because a widget text has no transparency of its own. */
private val WidgetScope.soft: Color get() = Color(
    th.fg.red * 0.7f + th.cardBg.red * 0.3f, th.fg.green * 0.7f + th.cardBg.green * 0.3f, th.fg.blue * 0.7f + th.cardBg.blue * 0.3f,
)
private val WidgetScope.track: Color get() = Color(
    th.fg.red * 0.15f + th.cardBg.red * 0.85f, th.fg.green * 0.15f + th.cardBg.green * 0.85f, th.fg.blue * 0.15f + th.cardBg.blue * 0.85f,
)

@Composable private fun isTall() = LocalSize.current.height >= 80.dp

@Composable
private fun WidgetScope.Bar(fraction: Float, color: Color) {
    Spacer(GlanceModifier.height(6.dp))
    // a progress bar fills from the phone's reading side
    LinearProgressIndicator(fraction.coerceIn(0f, 1f), GlanceModifier.fillMaxWidth().height(5.dp), color = fixed(color), backgroundColor = fixed(track))
}

// ── Total money ──

class BalanceWidget : FlowiWidget() {
    @Composable override fun WidgetScope.Content() = Card(OpenTarget.intent(LocalContext.current, OpenTarget.HOME)) {
        Line(t(tr, "total_money"), 12.sp, soft)
        Line((if (s.total.isApproximate) "≈ " else "") + money(s.total.amount), 20.sp, th.accent, bold = true)
        if (!s.total.isComplete && isTall()) Line(t(tr, "total_incomplete").replace("{accounts}", s.total.missing.joinToString(", ") { it.name }), 11.sp, soft, lines = 2)
    }
}

// ── Safe to spend per day ──

class SafeWidget : FlowiWidget() {
    @Composable override fun WidgetScope.Content() = Card(OpenTarget.intent(LocalContext.current, OpenTarget.HOME)) {
        val over = s.safe.remaining.isNegative
        Line(t(tr, "safe_title"), 12.sp, soft)
        Line(money(s.safe.perDay), 20.sp, if (over) kBad else th.accent, bold = true)
        if (isTall()) Line(
            t(tr, if (over) "safe_over" else "safe_left").replace("{amount}", money(s.safe.remaining.abs())).replace("{n}", "${s.safe.daysLeft}"), 11.sp, soft, lines = 2,
        )
    }
}

// ── One savings goal ──

class GoalWidget : FlowiWidget() {
    @Composable override fun WidgetScope.Content() {
        val id = currentState<Preferences>()[WIDGET_CATEGORY]
        val g = s.goals[id]
        val name = s.line(id)?.category?.name
        if (g == null || name == null) return Choose()
        Card(OpenTarget.intent(LocalContext.current, OpenTarget.HOME)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (!mirrored) Image(ImageProvider(R.drawable.ic_widget_target), null, GlanceModifier.size(16.dp), colorFilter = ColorFilter.tint(fixed(kGood)))
                Line(name, 13.sp, bold = true, modifier = GlanceModifier.padding(horizontal = 5.dp))
                if (mirrored) Image(ImageProvider(R.drawable.ic_widget_target), null, GlanceModifier.size(16.dp), colorFilter = ColorFilter.tint(fixed(kGood)))
            }
            Line(t(tr, "goal_progress").replace("{saved}", money(g.saved)).replace("{target}", money(g.target)), 12.sp, soft)
            Bar(g.fraction, kGood)
            if (isTall()) Line(
                when {
                    g.isReached -> t(tr, "goal_reached")
                    g.perMonth != null && !g.isLate -> t(tr, "goal_per_month").replace("{amount}", money(g.perMonth)).replace("{date}", Formats.date(g.deadline.orEmpty(), s.settings.language))
                    else -> t(tr, "goal_left").replace("{amount}", money(g.left))
                }, 11.sp, soft, lines = 2, modifier = GlanceModifier.padding(top = 4.dp),
            )
        }
    }
}

// ── What is left in one category ──

class CategoryWidget : FlowiWidget() {
    @Composable override fun WidgetScope.Content() {
        val line = s.line(currentState<Preferences>()[WIDGET_CATEGORY]) ?: return Choose()
        val context = LocalContext.current
        val left = line.remaining
        Card(OpenTarget.intent(context, OpenTarget.ADD_EXPENSE, line.category.id)) {
            Line(line.category.name, 13.sp, bold = true)
            Line("${t(tr, "remaining")}: ${money(left)}", 12.sp, if (left.isNegative) kBad else th.accent, bold = true)
            Bar(if (line.budget.isPositive) (line.spent.minor.toDouble() / line.budget.minor).toFloat() else if (line.spent.isPositive) 1f else 0f, if (left.isNegative) kBad else th.accent)
            if (isTall()) Line("${t(tr, "spent")}: ${money(line.spent)} / ${money(line.budget)}", 11.sp, soft, lines = 2, modifier = GlanceModifier.padding(top = 4.dp))
        }
    }
}

/** Nothing chosen yet, or the category is gone: a tap opens the choice. */
@Composable
private fun WidgetScope.Choose() {
    val context = LocalContext.current
    val id = GlanceAppWidgetManager(context).getAppWidgetId(androidx.glance.LocalGlanceId.current)
    Card(Intent(context, WidgetConfigActivity::class.java).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) {
        Line(t(tr, "widget_choose"), 13.sp, soft, lines = 2)
    }
}

// ── Quick add ──

class AddWidget : FlowiWidget() {
    @Composable override fun WidgetScope.Content() {
        val context = LocalContext.current
        val buttons = listOf(Triple(R.drawable.ic_widget_expense, "add_expense", OpenTarget.ADD_EXPENSE), Triple(R.drawable.ic_widget_income, "add_income", OpenTarget.ADD_INCOME), Triple(R.drawable.ic_widget_spark, "smart_title", OpenTarget.ADD_TEXT))
        Row(GlanceModifier.fillMaxSize().shape(R.drawable.widget_card, th.cardBg).padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
            (if (mirrored) buttons.reversed() else buttons).forEach { (icon, key, target) ->
                Column(
                    GlanceModifier.defaultWeight().fillMaxHeight().clickable(actionStartActivity(OpenTarget.intent(context, target))).semantics { contentDescription = t(tr, key) },
                    verticalAlignment = Alignment.CenterVertically, horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(GlanceModifier.size(32.dp).shape(R.drawable.widget_dot, th.accent), contentAlignment = Alignment.Center) {
                        Image(ImageProvider(icon), null, GlanceModifier.size(18.dp), colorFilter = ColorFilter.tint(fixed(th.bg)))
                    }
                    if (isTall()) Text(t(tr, key), GlanceModifier.padding(top = 4.dp), TextStyle(fixed(th.fg), 11.sp, textAlign = TextAlign.Center), maxLines = 2)
                }
            }
        }
    }
}

class BalanceWidgetReceiver : GlanceAppWidgetReceiver() { override val glanceAppWidget: GlanceAppWidget = BalanceWidget() }
class SafeWidgetReceiver : GlanceAppWidgetReceiver() { override val glanceAppWidget: GlanceAppWidget = SafeWidget() }
class GoalWidgetReceiver : GlanceAppWidgetReceiver() { override val glanceAppWidget: GlanceAppWidget = GoalWidget() }
class CategoryWidgetReceiver : GlanceAppWidgetReceiver() { override val glanceAppWidget: GlanceAppWidget = CategoryWidget() }
class AddWidgetReceiver : GlanceAppWidgetReceiver() { override val glanceAppWidget: GlanceAppWidget = AddWidget() }

/** Redraws every widget on the home screen; cheap when there is none. */
suspend fun updateWidgets(context: Context) {
    listOf(BalanceWidget(), SafeWidget(), GoalWidget(), CategoryWidget(), AddWidget()).forEach { it.updateAll(context) }
}
