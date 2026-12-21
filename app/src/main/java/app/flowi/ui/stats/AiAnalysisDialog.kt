package app.flowi.ui.stats

import android.content.ClipData
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import app.flowi.data.ai.Analysis
import app.flowi.data.ai.Finding
import app.flowi.data.ai.Tone
import app.flowi.data.ai.kAiProviders
import app.flowi.ui.components.Text
import app.flowi.ui.components.shown
import app.flowi.ui.icons.FlowiIcons
import app.flowi.ui.icons.IconBadge
import app.flowi.ui.strings.t
import app.flowi.ui.tags.Pill
import app.flowi.ui.theme.AppThemeData
import app.flowi.ui.theme.kBad
import app.flowi.ui.theme.kGood
import app.flowi.ui.theme.kWarn
import kotlinx.coroutines.launch

// The analysis has a window of its own. The data leaves the phone only after
// the button in it was pressed, and only to the provider chosen in Settings.

@Composable
fun AiAnalysisDialog(vm: StatsViewModel, th: AppThemeData, tr: Map<String, String>, sym: String, onDismiss: () -> Unit) = Dialog(
    onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
) {
    // the window covers the status bar too: its icons must be seen on the theme's background
    val window = (LocalView.current.parent as? DialogWindowProvider)?.window
    val light = th.bg.luminance() > 0.5f
    if (window != null) SideEffect {
        WindowCompat.getInsetsController(window, window.decorView).run { isAppearanceLightStatusBars = light; isAppearanceLightNavigationBars = light }
    }
    val state by vm.analysis.collectAsState()
    val facts by vm.monthFacts.collectAsState()
    val settings by vm.settings.collectAsState()
    Column(Modifier.fillMaxSize().background(th.bg).safeDrawingPadding()) {
        Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 6.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(t(tr, "ai_analysis"), color = th.fg, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f).semantics { heading() })
            IconButton(onClick = onDismiss) { Icon(FlowiIcons.Close, t(tr, "close"), tint = th.fg.copy(alpha = 0.7f)) }
        }
        AnalysisContent(
            state, facts, kAiProviders[settings.aiProvider] ?: settings.aiProvider, th, tr, sym, Modifier.weight(1f),
            onRun = { vm.analyze(sym) }, onAgain = vm::resetAnalysis,
        )
    }
}

/** The inside of the window, for every step: what it does, waiting, the result or what went wrong. */
@Composable
fun AnalysisContent(
    state: AnalysisState, facts: MonthFacts?, provider: String, th: AppThemeData, tr: Map<String, String>, sym: String, modifier: Modifier = Modifier,
    onRun: () -> Unit, onAgain: () -> Unit,
) = Box(modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
    Column(
        Modifier.widthIn(max = 640.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (facts != null) FactsCard(facts, th, tr, sym)
        when (state) {
            AnalysisState.Intro -> {
                Part(FlowiIcons.Spark, t(tr, "ai_what"), th) {
                    Text(t(tr, "ai_intro"), color = th.fg, fontSize = 14.sp, lineHeight = 21.sp)
                }
                Text(t(tr, "ai_confirm_text").replace("{provider}", provider), color = th.fg.copy(alpha = 0.7f), fontSize = 13.sp, lineHeight = 19.sp, modifier = Modifier.padding(horizontal = 4.dp))
                BigButton(FlowiIcons.Spark, t(tr, "ai_run"), th, onRun)
            }
            AnalysisState.Loading -> Column(
                Modifier.fillMaxWidth().padding(vertical = 56.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                CircularProgressIndicator(color = th.accent)
                Text(t(tr, "ai_loading"), color = th.fg.copy(alpha = 0.7f), fontSize = 14.sp)
            }
            is AnalysisState.Failed -> {
                Part(FlowiIcons.Warning, t(tr, "ai_error"), th, kBad) {
                    Text(t(tr, state.reason ?: "ai_err_answer"), color = th.fg, fontSize = 14.sp, lineHeight = 21.sp)
                    // the provider's own words, for what is not explained above
                    state.detail?.let { Text(it, color = th.fg.copy(alpha = 0.55f), fontSize = 11.sp, lineHeight = 15.sp) }
                }
                BigButton(FlowiIcons.Refresh, t(tr, "retry"), th, onRun)
            }
            is AnalysisState.Done -> Result(state.result, state.provider, th, tr, onAgain)
        }
    }
}

/** The whole result as plain text, for the clipboard. */
internal fun plainText(a: Analysis, tr: Map<String, String>): String = buildString {
    appendLine(a.verdict)
    listOf("period_month" to a.month, "ai_sec_patterns" to a.patterns, "forecast" to a.forecast).filter { it.second.isNotEmpty() }.forEach { (key, list) ->
        appendLine().appendLine(t(tr, key))
        list.forEach { appendLine("- ${it.text}") }
    }
    if (a.tips.isNotEmpty()) appendLine().appendLine(t(tr, "ai_sec_tips"))
    a.tips.forEachIndexed { i, tip -> appendLine("${i + 1}. " + listOf(tip.title, tip.text).filter { it.isNotEmpty() }.joinToString(": ")) }
}.trim()

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Result(a: Analysis, provider: String, th: AppThemeData, tr: Map<String, String>, onAgain: () -> Unit) {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var copied by remember(a) { mutableStateOf(false) }

    SelectionContainer {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (a.verdict.isNotEmpty()) Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(toneColor(a.tone, th).copy(alpha = 0.13f)).padding(16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(
                    when (a.tone) { Tone.GOOD -> FlowiIcons.Check; Tone.NEUTRAL -> FlowiIcons.Spark; else -> FlowiIcons.Warning },
                    null, tint = toneColor(a.tone, th), modifier = Modifier.size(24.dp),
                )
                // an answer without parts is one long text
                val long = a.verdict.length > 220
                Text(
                    a.verdict, color = th.fg, fontSize = if (long) 14.sp else 17.sp, lineHeight = if (long) 21.sp else 24.sp,
                    fontWeight = if (long) FontWeight.Normal else FontWeight.SemiBold, modifier = Modifier.weight(1f),
                )
            }
            Findings(FlowiIcons.Calendar, t(tr, "period_month"), a.month, th)
            Findings(FlowiIcons.Search, t(tr, "ai_sec_patterns"), a.patterns, th)
            Findings(FlowiIcons.Invest, t(tr, "forecast"), a.forecast, th)
            if (a.tips.isNotEmpty()) Part(FlowiIcons.Bulb, t(tr, "ai_sec_tips"), th) {
                a.tips.forEachIndexed { i, tip ->
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("${i + 1}", color = th.accent, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            if (tip.title.isNotEmpty()) Text(tip.title, color = th.fg, fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold)
                            if (tip.text.isNotEmpty()) Text(tip.text, color = th.fg.copy(alpha = 0.8f), fontSize = 14.sp, lineHeight = 20.sp)
                        }
                    }
                }
            }
        }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Pill(t(tr, "ai_again"), false, th, FlowiIcons.Refresh, onClick = onAgain)
        Pill(t(tr, if (copied) "ai_copied" else "ai_copy"), false, th, if (copied) FlowiIcons.Check else FlowiIcons.Copy) {
            scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("Flowi", plainText(a, tr)))); copied = true }
        }
    }
    Text(t(tr, "ai_note").replace("{provider}", provider), color = th.fg.copy(alpha = 0.55f), fontSize = 11.sp, lineHeight = 16.sp, modifier = Modifier.padding(horizontal = 4.dp))
}

@Composable
private fun FactsCard(f: MonthFacts, th: AppThemeData, tr: Map<String, String>, sym: String) = Column(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(th.cardBg).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        listOf(Triple("income_lbl", f.income, kGood), Triple("expenses_lbl", f.spent, th.fg)).forEach { (key, amount, color) ->
            Column(Modifier.weight(1f)) {
                Text(t(tr, key), color = th.fg.copy(alpha = 0.6f), fontSize = 12.sp)
                Text(amount.shown(sym), color = color, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
    Box(Modifier.fillMaxWidth().height(5.dp).clip(CircleShape).background(th.fg.copy(alpha = 0.08f))) {
        Box(Modifier.fillMaxWidth((f.day.toFloat() / f.days).coerceIn(0f, 1f)).height(5.dp).background(th.accent, CircleShape))
    }
    Text(t(tr, "period_month") + " · " + t(tr, "ai_day_of").replace("{n}", "${f.day}").replace("{total}", "${f.days}"), color = th.fg.copy(alpha = 0.6f), fontSize = 12.sp)
}

@Composable
private fun Findings(icon: ImageVector, title: String, list: List<Finding>, th: AppThemeData) {
    if (list.isEmpty()) return
    Part(icon, title, th) {
        list.forEach { f ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.padding(top = 7.dp).size(7.dp).background(if (f.tone == Tone.NEUTRAL) th.fg.copy(alpha = 0.35f) else toneColor(f.tone, th), CircleShape))
                Text(f.text, color = th.fg, fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun Part(icon: ImageVector, title: String, th: AppThemeData, color: Color = th.accent, content: @Composable ColumnScope.() -> Unit) = Column(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(th.cardBg).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        IconBadge(icon, color, size = 32.dp)
        Text(title, color = th.fg, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() })
    }
    content()
}

@Composable
private fun BigButton(icon: ImageVector, label: String, th: AppThemeData, onClick: () -> Unit) = Button(
    onClick = onClick, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp), shape = RoundedCornerShape(16.dp),
    colors = ButtonDefaults.buttonColors(containerColor = th.accent, contentColor = th.bg),
) {
    Icon(icon, null, Modifier.padding(end = 8.dp).size(20.dp))
    Text(label, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
}

private fun toneColor(t: Tone, th: AppThemeData): Color = when (t) {
    Tone.GOOD -> kGood
    Tone.WATCH -> kWarn
    Tone.BAD -> kBad
    Tone.NEUTRAL -> th.accent
}
