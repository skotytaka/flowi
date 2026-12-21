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
import app.flowi.ui.icons.FlowiIcons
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
import app.flowi.data.ai.AiHttpException
import app.flowi.data.ai.Analysis
import app.flowi.data.ai.aiErrorHintKey
import app.flowi.domain.budget.budgetMonthRange
import app.flowi.domain.model.Txn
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
import app.flowi.ui.theme.shades
import app.flowi.domain.insight.Insights
import app.flowi.domain.insight.InsightsData
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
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

    /** This budget month, counted on the phone. */
    val monthFacts: StateFlow<MonthFacts?> = combine(inMain, settings, c.today) { m, s, today -> MonthFacts.of(m.data, s.monthResetDay, today) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Kept while the app is open, so a closed window does not lose a paid answer. Never stored. */
    val analysis = MutableStateFlow<AnalysisState>(AnalysisState.Intro)

    fun resetAnalysis() { analysis.value = AnalysisState.Intro }

    /** A window opened again starts fresh after a failure: the key or the connection may be fine by now. */
    fun openAnalysis() { if (analysis.value is AnalysisState.Failed) resetAnalysis() }

    /** Sends the budget summary (in the main currency) to the chosen provider. */
    fun analyze(sym: String) {
        if (analysis.value == AnalysisState.Loading) return
        analysis.value = AnalysisState.Loading
        viewModelScope.launch {
            // whatever goes wrong ends in Failed, never in an endless Loading
            analysis.value = try {
                val key = apiKey()
                if (key.isBlank()) AnalysisState.Failed("ai_no_key", null)
                else {
                    val s = c.settings.observe().first()
                    val summary = withContext(Dispatchers.Default) { Ai.buildDataSummary(c.budget.snapshot(), s, sym, clock, MoneyConverter(s.currency, c.rates.table())) }
                    AnalysisState.Done(Ai.analyze(s.aiProvider, key, s.language, summary).getOrThrow(), kAiProviders[s.aiProvider] ?: s.aiProvider)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AnalysisState.Failed(aiErrorHintKey(e), (e as? AiHttpException)?.message?.take(200))
            }
        }
    }
}

/** What the analysis window shows. */
sealed interface AnalysisState {
    data object Intro : AnalysisState
    data object Loading : AnalysisState
    /** [reason]: a translation key, null when it is not known. */
    data class Failed(val reason: String?, val detail: String?) : AnalysisState
    data class Done(val result: Analysis, val provider: String) : AnalysisState
}

/** Income and spending of the running budget month, and which of its days it is. */
data class MonthFacts(val income: Money, val spent: Money, val day: Int, val days: Int) {
    companion object {
        fun of(data: BudgetData, resetDay: Int, today: LocalDate): MonthFacts {
            val (start, end) = budgetMonthRange(resetDay, today)
            fun sum(l: List<Txn>) = l.filter { it.date >= start.toString() && it.date < end.toString() }.sumMoney { it.amount }
            return MonthFacts(sum(data.incomes), sum(data.expenses), ChronoUnit.DAYS.between(start, today).toInt() + 1, ChronoUnit.DAYS.between(start, end).toInt())
        }
    }
}

@Composable
fun StatsScreen(vm: StatsViewModel, th: AppThemeData, tr: Map<String, String>, sym: String) {
    var period    by remember { mutableStateOf("month") }
    var chartMode by remember { mutableStateOf("pie") }
    var byChild   by remember { mutableStateOf(false) }   // subcategories one by one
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
                        val shades = remember(th) { th.shades() }
                        Column(Modifier.fillMaxWidth()) {
                            catSums.forEachIndexed { i, (cat, amt) ->
                                LegendRow(
                                    color = shades[i % shades.size],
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
            onClick   = { vm.openAnalysis(); aiOpen = true },
            modifier  = Modifier.fillMaxWidth().heightIn(min = 50.dp),
            colors    = ButtonDefaults.buttonColors(containerColor = th.accent, contentColor = th.bg),
            shape     = RoundedCornerShape(14.dp),
            elevation = ButtonDefaults.buttonElevation(0.dp)
        ) {
            Icon(FlowiIcons.Spark, null, Modifier.padding(end = 8.dp).size(20.dp))
            Text(
                t(tr,"ai_analysis"),
                fontSize   = 14.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }

    if (aiOpen) AiAnalysisDialog(vm, th, tr, sym) { aiOpen = false }
}
