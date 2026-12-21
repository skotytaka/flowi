@file:OptIn(ExperimentalMaterial3Api::class)

package app.flowi.ui.stats

import app.flowi.ui.components.Text
import app.flowi.ui.components.shown
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import app.flowi.ui.components.AlertDialog
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.flowi.AppContainer
import app.flowi.data.ai.Ai
import app.flowi.data.ai.kAiProviders
import app.flowi.domain.budget.BudgetPeriod
import app.flowi.domain.budget.PeriodFilter
import app.flowi.domain.model.AppSettings
import app.flowi.domain.model.BudgetData
import app.flowi.domain.currency.InMain
import app.flowi.domain.currency.MainCurrency
import app.flowi.domain.currency.MoneyConverter
import kotlinx.coroutines.flow.combine
import app.flowi.domain.model.Money
import app.flowi.domain.model.sumMoney
import app.flowi.ui.components.AnimatedBarChart
import app.flowi.ui.components.AnimatedDonutChart
import app.flowi.ui.components.EmptyState
import app.flowi.ui.components.LegendRow
import app.flowi.ui.components.PeriodChips
import app.flowi.ui.components.SegmentedToggle
import app.flowi.ui.dialogs.catDisplay
import app.flowi.ui.entry.catPath
import app.flowi.ui.strings.plural
import app.flowi.ui.strings.t
import app.flowi.ui.theme.AppThemeData
import app.flowi.ui.theme.kChartColors
import app.flowi.domain.insight.Insights
import app.flowi.domain.insight.InsightsData
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn

/** Stats screen data and the AI analysis request. */
class StatsViewModel(private val c: AppContainer) : ViewModel() {
    val clock = c.clock
    val settings: StateFlow<AppSettings> =
        c.settings.observe().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppSettings())

    /** Entries in the main currency, each at the rate of its date. Stats never include transfers. */
    val inMain: StateFlow<InMain> =
        combine(c.budget.observe(), c.settings.observe(), c.rates.observe()) { d, s, fx -> MainCurrency.of(d, MoneyConverter(s.currency, fx)) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), InMain(BudgetData(), emptyList(), "USD"))

    /** Entries as they were entered, for amounts that must not depend on an exchange rate. */
    val raw: StateFlow<BudgetData> = c.budget.observe().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), BudgetData())

    val insights: StateFlow<InsightsData?> =
        combine(inMain, raw, settings, c.recurring.observeEntriesOfRules(), c.today) { m, r, s, rules, today ->
            Insights.all(m.data, r, rules.values, s.monthResetDay, today)
        }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    suspend fun apiKey(): String = c.settings.apiKey().trim()

    /** Sends the localized prompt plus the budget summary (in the main currency) to the chosen provider. */
    suspend fun analyze(apiKey: String, prompt: String, sym: String): Result<String> {
        val d = c.budget.snapshot()
        val s = c.settings.observe().first()
        val conv = MoneyConverter(s.currency, c.rates.table())
        return Ai.analyze(s.aiProvider, apiKey, prompt + "\n\n" + Ai.buildDataSummary(d, s, sym, clock, conv))
    }
}

@Composable
fun StatsScreen(vm: StatsViewModel, th: AppThemeData, tr: Map<String, String>, sym: String) {
    var period    by remember { mutableStateOf("month") }
    var chartMode by remember { mutableStateOf("pie") }
    var byChild   by remember { mutableStateOf(false) }   // subcategories one by one
    var aiConfirm by remember { mutableStateOf(false) }   // v0.9.1: ask first
    var aiOpen    by remember { mutableStateOf(false) }

    val main     by vm.inMain.collectAsState()
    val data     = main.data
    val settings by vm.settings.collectAsState()
    val insights by vm.insights.collectAsState()
    val raw      by vm.raw.collectAsState()
    val filtered = remember(data, period, settings.monthResetDay) {
        val f = PeriodFilter(BudgetPeriod.of(period), settings.monthResetDay, vm.clock)
        data.expenses.filter { it.date in f }
    }
    // Grouped by the shown name, as in 0.9.7: an archived category and a new
    // one with the same name appear as one slice.
    val hasChildren = remember(data) { data.categories.any { it.isChild } }
    val catSums = remember(filtered, data, byChild) {
        filtered.groupBy { if (byChild) catPath(data, it.categoryId, tr) else catDisplay(data.budgetCategory(it.categoryId), tr) }
            .map { (cat, list) -> cat to list.sumMoney { it.amount } }
            .sortedByDescending { it.second }
    }
    val total = Money.sum(catSums.map { it.second })

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp)
            .padding(top = 6.dp, bottom = 96.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        PeriodChips(
            listOf(
                "month" to t(tr,"period_month"),
                "year"  to t(tr,"period_year"),
                "all"   to t(tr,"period_all")
            ),
            period, th
        ) { period = it }

        if (!main.isComplete) {
            Text(
                plural(tr, "stats_unconverted", main.unconverted.size),
                color = th.fg.copy(alpha = 0.6f), fontSize = 12.sp, lineHeight = 16.sp
            )
        }

        if (filtered.isEmpty()) {
            EmptyState(
                t(tr,"no_expenses_period"), th,
                Modifier.fillMaxWidth().padding(top = 90.dp)
            )
        } else {
            SegmentedToggle(
                options = listOf(
                    t(tr,"expenses_by_category"),
                    if (period == "year") t(tr,"by_month") else t(tr,"by_day")
                ),
                selectedIndex = if (chartMode == "pie") 0 else 1,
                th = th
            ) { chartMode = if (it == 0) "pie" else "bar" }

            Crossfade(targetState = chartMode, label = "chartMode") { mode ->
                if (mode == "pie") {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        if (hasChildren) SegmentedToggle(
                            listOf(t(tr, "stats_level_parent"), t(tr, "stats_level_child")), if (byChild) 1 else 0, th
                        ) { byChild = it == 1 }
                        AnimatedDonutChart(
                            entries     = catSums,
                            centerLabel = t(tr,"expenses_lbl"),
                            centerValue = "${total.shown(sym)}",
                            th          = th
                        )
                        Column(Modifier.fillMaxWidth()) {
                            catSums.forEachIndexed { i, (cat, amt) ->
                                LegendRow(
                                    color = kChartColors[i % kChartColors.size],
                                    label = cat,
                                    value = "${amt.shown(sym)}",
                                    share = "${if (total.isPositive) Math.round(amt.minor * 100.0 / total.minor) else 0}%",
                                    th    = th
                                )
                            }
                        }
                    }
                } else {
                    val barData: List<Pair<String, Money>> = if (period == "year") {
                        val map = (1..12).associate { "%02d".format(it) to Money.ZERO }.toMutableMap()
                        filtered.forEach { e ->
                            val m = e.date.drop(5).take(2)
                            map[m] = (map[m] ?: Money.ZERO) + e.amount
                        }
                        map.toSortedMap().toList()
                    } else {
                        val map = mutableMapOf<String, Money>()
                        filtered.forEach { e ->
                            val d = e.date.takeLast(2)
                            map[d] = (map[d] ?: Money.ZERO) + e.amount
                        }
                        map.toSortedMap().toList()
                    }
                    AnimatedBarChart(barData, th, sym)
                }
            }
        }

        insights?.let { InsightCards(it, data, raw, settings.language, th, tr, sym) }

        // v0.9: AI analysis of the whole budget (month + all time + by day)
        Spacer(Modifier.height(4.dp))
        Button(
            onClick   = { aiConfirm = true },
            modifier  = Modifier.fillMaxWidth().heightIn(min = 50.dp),
            colors    = ButtonDefaults.buttonColors(containerColor = th.accent, contentColor = th.bg),
            shape     = RoundedCornerShape(14.dp),
            elevation = ButtonDefaults.buttonElevation(0.dp)
        ) {
            Text(
                "✨  ${t(tr,"ai_analysis")}",
                fontSize   = 14.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }

    // v0.9.1: double-ask before sending anything to the AI provider
    if (aiConfirm) {
        AlertDialog(
            onDismissRequest = { aiConfirm = false },
            title = { Text("✨ ${t(tr, "ai_analysis")}", color = th.fg, fontWeight = FontWeight.Bold) },
            text  = {
                Text(
                    t(tr, "ai_confirm_text")
                        .replace("{provider}", kAiProviders[settings.aiProvider] ?: settings.aiProvider),
                    color = th.fg, fontSize = 14.sp, lineHeight = 20.sp
                )
            },
            confirmButton = {
                TextButton(onClick = { aiConfirm = false; aiOpen = true }) {
                    Text(t(tr, "yes"), color = th.accent, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { aiConfirm = false }) {
                    Text(t(tr, "cancel"), color = th.fg.copy(alpha = 0.6f))
                }
            },
            containerColor = th.cardBg,
            shape          = RoundedCornerShape(24.dp)
        )
    }
    if (aiOpen) AiAnalysisDialog(vm, th, tr, sym) { aiOpen = false }
}
