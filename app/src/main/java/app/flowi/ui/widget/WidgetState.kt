package app.flowi.ui.widget

import androidx.datastore.preferences.core.longPreferencesKey
import app.flowi.AppContainer
import app.flowi.data.security.LockManager
import app.flowi.data.security.SecurityConfig
import app.flowi.domain.budget.BudgetCalculator
import app.flowi.domain.budget.BudgetPeriod
import app.flowi.domain.budget.CategoryLine
import app.flowi.domain.budget.PeriodFilter
import app.flowi.domain.currency.AccountTotals
import app.flowi.domain.currency.FxTable
import app.flowi.domain.currency.MainCurrency
import app.flowi.domain.currency.MoneyConverter
import app.flowi.domain.currency.MoneyTotal
import app.flowi.domain.model.AppSettings
import app.flowi.domain.model.BudgetData
import app.flowi.domain.plan.GoalProgress
import app.flowi.domain.plan.Planning
import app.flowi.domain.plan.SafeToSpend
import app.flowi.domain.model.PendingOccurrence
import app.flowi.domain.model.RecurringRule
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import java.time.LocalDate

/** The category a goal or category widget shows, kept per widget. */
val WIDGET_CATEGORY = longPreferencesKey("category")

/** Everything the widgets show; the same numbers as on Home, for the current budget month. */
data class WidgetState(
    val settings: AppSettings,
    /** Amounts are shown as ••••. */
    val masked: Boolean,
    val total: MoneyTotal,
    val safe: SafeToSpend,
    /** Active categories in the user's order. */
    val lines: List<CategoryLine>,
    val goals: Map<Long, GoalProgress>,
) {
    fun line(id: Long?): CategoryLine? = lines.firstOrNull { it.category.id == id }

    companion object {
        /**
         * Anyone holding the phone sees its home screen. So with the app lock
         * on, amounts stay hidden there unless the user allowed them.
         */
        fun masked(settings: AppSettings, lock: SecurityConfig): Boolean =
            settings.hideAmounts || (lock.lockEnabled && !lock.amountsInWidgets)

        fun of(
            d: BudgetData, s: AppSettings, fx: FxTable, rules: List<RecurringRule>, pending: List<PendingOccurrence>, lock: SecurityConfig, today: LocalDate,
        ): WidgetState {
            val conv = MoneyConverter(s.currency, fx)
            val main = MainCurrency.of(d, conv).data
            val filter = PeriodFilter(BudgetPeriod.MONTH, s.monthResetDay, today)
            val month = BudgetCalculator.summarize(main, filter)
            val upcoming = Planning.upcoming(rules, pending.map { it.date to it.rule }, d, conv, filter, today)
            return WidgetState(
                s, masked(s, lock), AccountTotals.home(d, conv),
                Planning.safeToSpend(month, filter, today, Planning.ofSpending(upcoming, d)),
                d.active.mapNotNull { c -> month.line(c.id) },
                d.active.mapNotNull { c -> Planning.goal(c, main, s.monthResetDay, today)?.let { c.id to it } }.toMap(),
            )
        }

        fun observe(c: AppContainer, lock: LockManager): Flow<WidgetState> =
            combine(c.budget.observe(), c.settings.observe(), c.rates.observe(), combine(c.recurring.observeRules(), c.recurring.observePending(), ::Pair), lock.config) { d, s, fx, (rules, pending), cfg ->
                of(d, s, fx, rules, pending, cfg, LocalDate.now(c.clock))
            }.flowOn(Dispatchers.Default)
    }
}
