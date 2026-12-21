@file:OptIn(ExperimentalMaterial3Api::class)

package app.flowi.ui.plan

import androidx.compose.foundation.layout.size
import app.flowi.ui.icons.FlowiIcons
import androidx.compose.material3.Icon
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import app.flowi.ui.components.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.OutlinedTextField
import app.flowi.ui.components.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flowi.data.repository.DebtInput
import app.flowi.domain.currency.Currencies
import app.flowi.domain.model.BudgetData
import app.flowi.domain.model.Category
import app.flowi.domain.model.CategoryKind
import app.flowi.domain.model.Money
import app.flowi.domain.plan.CategoryPlan
import app.flowi.domain.plan.Debt
import app.flowi.domain.plan.DebtTotals
import app.flowi.domain.plan.Forecast
import app.flowi.domain.plan.GoalProgress
import app.flowi.domain.plan.RolloverMode
import app.flowi.domain.plan.SafeToSpend
import app.flowi.ui.accounts.AccountPicker
import app.flowi.ui.accounts.inCurrency
import app.flowi.ui.budget.BudgetViewModel
import app.flowi.ui.components.DateField
import app.flowi.ui.components.SegmentedToggle
import app.flowi.ui.components.shown
import app.flowi.ui.dialogs.ConfirmDialog
import app.flowi.ui.dialogs.catDisplay
import app.flowi.ui.rates.CurrencyDropdown
import app.flowi.ui.rates.formatRateDate
import app.flowi.ui.components.SwitchRow
import app.flowi.ui.strings.t
import app.flowi.ui.theme.AppThemeData
import app.flowi.ui.theme.kBad
import app.flowi.ui.theme.kGood
import app.flowi.ui.theme.kWarn
import app.flowi.ui.theme.otfColors

/** Everything the Plan card and the goals need, in the main currency. */
data class PlanUiState(
    val safe: SafeToSpend,
    val forecast: Forecast,
    val goals: Map<Long, GoalProgress>,
    val debts: DebtTotals,
    /** A recurring expense or debt has no exchange rate yet and is left out. */
    val missingRate: Boolean,
)

/** Home: what can be spent per day, where the month is heading, debts. */
@Composable
fun PlanCard(vm: BudgetViewModel, lang: String, th: AppThemeData, tr: Map<String, String>, sym: String) {
    val plan by vm.plan.collectAsState()
    val data by vm.data.collectAsState()
    val p = plan ?: return
    var showForecast by remember { mutableStateOf(false) }
    var showDebts by remember { mutableStateOf(false) }
    val faint = th.fg.copy(alpha = 0.55f)
    Card(
        shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = th.cardBg),
        elevation = CardDefaults.cardElevation(0.dp)
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text(t(tr, "safe_title"), color = faint, fontSize = 12.sp)
            Text(p.safe.perDay.shown(sym), color = if (p.safe.remaining.isNegative) kBad else th.fg, fontSize = 24.sp, fontWeight = FontWeight.Bold)
            Text(
                t(tr, if (p.safe.remaining.isNegative) "safe_over" else "safe_left")
                    .replace("{amount}", p.safe.remaining.shown(sym)).replace("{n}", "${p.safe.daysLeft}"),
                color = faint, fontSize = 12.sp, lineHeight = 16.sp
            )
            if (p.safe.planned.isPositive) {
                Text(t(tr, "safe_planned").replace("{amount}", p.safe.planned.shown(sym)), color = faint, fontSize = 12.sp, lineHeight = 16.sp)
            }
            Spacer(Modifier.height(6.dp))
            val over = p.forecast.lines.count { it.isOver }
            PlanRow(t(tr, "forecast"), p.forecast.expected.shown(sym), th, if (over > 0) kWarn else th.fg,
                note = if (over > 0) t(tr, "forecast_over").replace("{n}", "$over") else null) { showForecast = true }
            val open = data.debts.count { it.isOpen }
            PlanRow(
                t(tr, "debts"),
                if (open == 0) "+" else listOfNotNull(
                    p.debts.iOwe.takeIf { it.isPositive }?.let { t(tr, "debt_i_owe_short").replace("{amount}", it.shown(sym)) },
                    p.debts.owedToMe.takeIf { it.isPositive }?.let { t(tr, "debt_owed_short").replace("{amount}", it.shown(sym)) },
                ).joinToString("\n").ifEmpty { "$open" },
                th, if (open == 0) th.accent else th.fg,
            ) { showDebts = true }
            if (p.missingRate) Text(t(tr, "plan_missing_rate"), color = kWarn, fontSize = 11.sp, lineHeight = 15.sp)
        }
    }
    if (showForecast) ForecastDialog(p.forecast, data, th, tr, sym) { showForecast = false }
    if (showDebts) DebtsDialog(vm, lang, th, tr) { showDebts = false }
}

@Composable
private fun PlanRow(
    label: String, value: String, th: AppThemeData, valueColor: androidx.compose.ui.graphics.Color = th.fg, note: String? = null, onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(role = Role.Button, onClick = onClick).heightIn(min = 48.dp).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, color = th.fg, fontSize = 14.sp)
            note?.let { Text(it, color = th.fg.copy(alpha = 0.55f), fontSize = 12.sp, lineHeight = 16.sp) }
        }
        Spacer(Modifier.width(8.dp))
        Text(value, color = valueColor, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun ForecastContent(f: Forecast, data: BudgetData, th: AppThemeData, tr: Map<String, String>, sym: String) {
    val faint = th.fg.copy(alpha = 0.55f)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(t(tr, "forecast_hint"), color = faint, fontSize = 12.sp, lineHeight = 16.sp)
        Text(
            t(tr, "forecast_total").replace("{spent}", f.spent.shown(sym)).replace("{planned}", f.planned.shown(sym)).replace("{amount}", f.expected.shown(sym)),
            color = th.fg, fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold
        )
        if (f.lines.isEmpty()) Text(t(tr, "forecast_empty"), color = faint, fontSize = 13.sp)
        f.lines.forEach { l ->
            Row(Modifier.fillMaxWidth()) {
                Column(Modifier.weight(1f)) {
                    Text(catDisplay(data.category(l.categoryId), tr), color = th.fg, fontSize = 14.sp)
                    if (l.budget.isPositive) Text(t(tr, "forecast_of").replace("{amount}", l.budget.shown(sym)), color = faint, fontSize = 12.sp)
                }
                Text(l.expected.shown(sym), color = if (l.isOver) kBad else th.fg, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun ForecastDialog(f: Forecast, data: BudgetData, th: AppThemeData, tr: Map<String, String>, sym: String, onDismiss: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(t(tr, "forecast"), color = th.fg, fontWeight = FontWeight.Bold) },
    text = { Column(Modifier.verticalScroll(rememberScrollState())) { ForecastContent(f, data, th, tr, sym) } },
    confirmButton = { TextButton(onClick = onDismiss) { Text(t(tr, "ok"), color = th.accent, fontWeight = FontWeight.SemiBold) } },
    containerColor = th.cardBg, shape = RoundedCornerShape(24.dp)
)

/** Progress of a savings goal, inside its category card. */
@Composable
fun GoalLine(g: GoalProgress, lang: String, th: AppThemeData, tr: Map<String, String>, sym: String) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(FlowiIcons.Target, null, tint = kGood, modifier = Modifier.size(15.dp))
        Text(
            t(tr, "goal_progress").replace("{saved}", g.saved.shown(sym)).replace("{target}", g.target.shown(sym)),
            color = th.fg.copy(alpha = 0.75f), fontSize = 12.sp, lineHeight = 16.sp
        )
        }
        Box(Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(50)).background(th.fg.copy(alpha = 0.08f))) {
            if (g.fraction > 0f) Box(Modifier.fillMaxWidth(g.fraction).height(5.dp).background(kGood))
        }
        val text = when {
            g.isReached -> t(tr, "goal_reached")
            g.isLate -> t(tr, "goal_late").replace("{date}", formatRateDate(g.deadline!!, lang)).replace("{amount}", g.left.shown(sym))
            g.perMonth != null -> t(tr, "goal_per_month").replace("{amount}", g.perMonth.shown(sym)).replace("{date}", formatRateDate(g.deadline!!, lang))
            else -> t(tr, "goal_left").replace("{amount}", g.left.shown(sym))
        }
        Text(text, color = if (g.isLate) kWarn else th.fg.copy(alpha = 0.55f), fontSize = 12.sp, lineHeight = 16.sp)
    }
}

/** What the planning part of the category dialog holds while it is edited. */
data class PlanDraft(
    val rollover: RolloverMode, val target: Long?, val negative: Boolean,
    val goal: String, val before: String, val deadline: String,
) {
    /** Null when a goal amount cannot be read. */
    fun toPlan(kind: CategoryKind): CategoryPlan? {
        val wantsGoal = kind == CategoryKind.SAVING && goal.isNotBlank()
        val g = if (wantsGoal) Money.parse(goal)?.takeIf { it.isPositive } ?: return null else null
        val b = if (wantsGoal && before.isNotBlank()) Money.parse(before)?.takeIf { !it.isNegative } ?: return null else Money.ZERO
        return CategoryPlan(rollover, target, negative, null, g, deadline.ifBlank { null }, b)
    }

    companion object {
        fun of(p: CategoryPlan?) = PlanDraft(
            p?.rollover ?: RolloverMode.RESET, p?.rolloverTarget, p?.rolloverNegative ?: false,
            p?.goalTarget?.toInputString() ?: "", p?.goalBefore?.takeIf { it.isPositive }?.toInputString() ?: "", p?.goalDeadline ?: "",
        )
    }
}

/** Category dialog: money left at the end of a month, and the savings goal. */
@Composable
fun PlanFields(
    d: PlanDraft, category: Category?, kind: CategoryKind, data: BudgetData, th: AppThemeData, tr: Map<String, String>, lang: String, sym: String,
    onChange: (PlanDraft) -> Unit,
) {
    val hint = th.fg.copy(alpha = 0.5f)
    val savings = data.active.filter { it.kind == CategoryKind.SAVING && it.id != category?.id }
    Text(t(tr, "rollover"), fontSize = 12.sp, color = th.fg.copy(alpha = 0.6f))
    val modes = if (savings.isEmpty()) listOf(RolloverMode.RESET, RolloverMode.CARRY) else RolloverMode.entries.toList()
    SegmentedToggle(modes.map { t(tr, "rollover_${it.key}") }, modes.indexOf(d.rollover).coerceAtLeast(0), th) {
        onChange(d.copy(rollover = modes[it], target = d.target ?: savings.firstOrNull()?.id))
    }
    Text(t(tr, "rollover_${d.rollover.key}_hint"), fontSize = 11.sp, color = hint, lineHeight = 15.sp)
    if (d.rollover == RolloverMode.SAVE) {
        app.flowi.ui.entry.CategoryPicker(data, d.target, savings, th, tr, label = t(tr, "rollover_target")) { onChange(d.copy(target = it)) }
    }
    if (d.rollover != RolloverMode.RESET) {
        SwitchRow(t(tr, "rollover_negative"), t(tr, "rollover_negative_hint"), d.negative, th) { onChange(d.copy(negative = it)) }
    }
    if (kind == CategoryKind.SAVING) {
        AmountField(d.goal, t(tr, "goal_target"), sym, th) { onChange(d.copy(goal = it)) }
        if (d.goal.isNotBlank()) {
            AmountField(d.before, t(tr, "goal_before"), sym, th) { onChange(d.copy(before = it)) }
            OptionalDate(d.deadline, t(tr, "goal_deadline"), lang, th, tr) { onChange(d.copy(deadline = it)) }
        }
    }
}

@Composable
private fun AmountField(value: String, label: String, sym: String, th: AppThemeData, error: Boolean = false, onChange: (String) -> Unit) = OutlinedTextField(
    value = value, onValueChange = onChange, label = { Text(label) },
    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
    singleLine = true, colors = otfColors(th), shape = RoundedCornerShape(12.dp), isError = error,
    trailingIcon = { Text(sym, color = th.accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold) },
    modifier = Modifier.fillMaxWidth()
)

/** A date that may stay empty. */
@Composable
private fun OptionalDate(value: String, label: String, lang: String, th: AppThemeData, tr: Map<String, String>, onChange: (String) -> Unit) {
    DateField(value, label, lang, th, tr, emptyText = t(tr, "date_none"), onChange = onChange)
    if (value.isNotBlank()) TextButton(onClick = { onChange("") }) { Text(t(tr, "date_clear"), color = th.fg.copy(alpha = 0.6f)) }
}

// ── Debts ──

private fun debtTitle(d: Debt, tr: Map<String, String>) =
    t(tr, if (d.iOwe) "debt_line_owe" else "debt_line_owed").replace("{person}", d.person)

/** All debts: open ones first, then settled and closed ones. */
@Composable
fun DebtsDialog(vm: BudgetViewModel, lang: String, th: AppThemeData, tr: Map<String, String>, onDismiss: () -> Unit) {
    val data by vm.data.collectAsState()
    var adding by remember { mutableStateOf(false) }
    var openId by remember { mutableStateOf<Long?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(t(tr, "debts"), color = th.fg, fontWeight = FontWeight.Bold) },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) { DebtList(data.debts, lang, th, tr, onAdd = { adding = true }) { openId = it.id } } },
        confirmButton = { TextButton(onClick = onDismiss) { Text(t(tr, "ok"), color = th.accent, fontWeight = FontWeight.SemiBold) } },
        containerColor = th.cardBg, shape = RoundedCornerShape(24.dp)
    )
    if (adding) DebtDialog(null, vm, lang, th, tr) { adding = false }
    data.debts.firstOrNull { it.id == openId }?.let { d -> DebtDetailsDialog(d, vm, lang, th, tr) { openId = null } }
}

@Composable
fun DebtList(debts: List<Debt>, lang: String, th: AppThemeData, tr: Map<String, String>, onAdd: () -> Unit, onOpen: (Debt) -> Unit) {
    val faint = th.fg.copy(alpha = 0.55f)
    Text(t(tr, "debts_hint"), color = faint, fontSize = 12.sp, lineHeight = 16.sp)
    val (open, done) = debts.partition { it.isOpen }
    (open.sortedWith(compareBy(nullsLast()) { it.dueDate }) + done.sortedByDescending { it.date }).forEach { d ->
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(role = Role.Button) { onOpen(d) }.heightIn(min = 48.dp).padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(debtTitle(d, tr), color = if (d.isOpen) th.fg else faint, fontSize = 14.sp)
                val sub = when {
                    !d.isOpen -> t(tr, if (d.left.isZero) "debt_settled" else "debt_closed")
                    d.dueDate != null -> t(tr, "debt_due_on").replace("{date}", formatRateDate(d.dueDate, lang))
                    else -> d.note
                }
                if (sub.isNotBlank()) Text(sub, color = faint, fontSize = 12.sp)
            }
            Spacer(Modifier.width(8.dp))
            Text((if (d.isOpen) d.left else d.amount).inCurrency(d.currency), color = if (!d.isOpen) faint else if (d.iOwe) kBad else kGood,
                fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        }
    }
    TextButton(onClick = onAdd) { Text("+ " + t(tr, "debt_add"), color = th.accent, fontWeight = FontWeight.SemiBold) }
}

/** One debt: repayments so far, a new repayment, edit, close and delete. */
@Composable
private fun DebtDetailsDialog(d: Debt, vm: BudgetViewModel, lang: String, th: AppThemeData, tr: Map<String, String>, onDismiss: () -> Unit) {
    var editing by remember { mutableStateOf(false) }
    var paying by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val faint = th.fg.copy(alpha = 0.55f)
    val data by vm.data.collectAsState()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(debtTitle(d, tr), color = th.fg, fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(t(tr, "debt_left").replace("{left}", d.left.inCurrency(d.currency)).replace("{amount}", d.amount.inCurrency(d.currency)),
                    color = th.fg, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Text(listOfNotNull(
                    formatRateDate(d.date, lang), data.account(d.accountId)?.name,
                    d.dueDate?.let { t(tr, "debt_due_on").replace("{date}", formatRateDate(it, lang)) }, d.note.ifBlank { null },
                ).joinToString(" · "), color = faint, fontSize = 12.sp, lineHeight = 16.sp)
                d.payments.forEach { p ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(listOfNotNull(formatRateDate(p.date, lang), data.account(p.accountId)?.name, p.note.ifBlank { null }).joinToString(" · "),
                            color = th.fg, fontSize = 13.sp, modifier = Modifier.weight(1f))
                        Text(p.amount.inCurrency(d.currency), color = th.fg, fontSize = 13.sp)
                        TextButton(onClick = { vm.deleteDebtPayment(p.id) }) { Text(t(tr, "delete"), color = kBad, fontSize = 12.sp) }
                    }
                }
                if (d.isOpen) TextButton(onClick = { paying = true }) { Text("+ " + t(tr, "debt_payment_add"), color = th.accent, fontWeight = FontWeight.SemiBold) }
                TextButton(onClick = { editing = true }) { Text(t(tr, "edit"), color = th.accent) }
                if (d.isOpen) TextButton(onClick = { vm.setDebtClosed(d.id, true); onDismiss() }) { Text(t(tr, "debt_close"), color = th.accent) }
                else if (d.closedAt != 0L) TextButton(onClick = { vm.setDebtClosed(d.id, false) }) { Text(t(tr, "debt_reopen"), color = th.accent) }
                TextButton(onClick = { confirmDelete = true }) { Text(t(tr, "delete"), color = kBad) }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(t(tr, "ok"), color = th.accent, fontWeight = FontWeight.SemiBold) } },
        containerColor = th.cardBg, shape = RoundedCornerShape(24.dp)
    )
    if (editing) DebtDialog(d, vm, lang, th, tr) { editing = false }
    if (paying) PaymentDialog(d, vm, lang, th, tr) { paying = false }
    if (confirmDelete) ConfirmDialog(t(tr, if (d.accountId != null || d.payments.any { it.accountId != null }) "debt_delete_text_account" else "debt_delete_text"), tr, th) { ok ->
        confirmDelete = false
        if (ok) { vm.deleteDebt(d.id); onDismiss() }
    }
}

/** An account, or none. */
@Composable
private fun OptionalAccount(data: BudgetData, selected: Long?, currency: String?, th: AppThemeData, tr: Map<String, String>, onSelect: (Long?) -> Unit) {
    val options = data.activeAccounts.filter { currency == null || it.currency == currency }
    SwitchRow(t(tr, "debt_account"), t(tr, "debt_account_hint"), selected != null, th, enabled = options.isNotEmpty() || selected != null) { on ->
        onSelect(if (on) options.firstOrNull()?.id else null)
    }
    if (selected != null) AccountPicker(data.copy(accounts = options + listOfNotNull(data.account(selected))).let { d -> d.copy(accounts = d.accounts.distinctBy { it.id }) },
        selected, th, tr, hideIfSingle = false) { onSelect(it) }
}

@Composable
private fun DebtDialog(existing: Debt?, vm: BudgetViewModel, lang: String, th: AppThemeData, tr: Map<String, String>, onDismiss: () -> Unit) {
    var save by remember { mutableStateOf({}) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(t(tr, if (existing == null) "debt_add" else "debt_edit"), color = th.fg, fontWeight = FontWeight.Bold) },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) { DebtFields(existing, vm, lang, th, tr, { save = it }, onDismiss) } },
        confirmButton = { TextButton(onClick = { save() }) { Text(t(tr, "ok"), color = th.accent, fontWeight = FontWeight.SemiBold) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(t(tr, "cancel"), color = th.fg.copy(alpha = 0.6f)) } },
        containerColor = th.cardBg, shape = RoundedCornerShape(24.dp)
    )
}

/** The fields of the debt dialog; [onReady] gets the save action. */
@Composable
fun DebtFields(existing: Debt?, vm: BudgetViewModel, lang: String, th: AppThemeData, tr: Map<String, String>, onReady: (() -> Unit) -> Unit, onDone: () -> Unit) {
    val data by vm.data.collectAsState()
    val home by vm.home.collectAsState()
    var iOwe by remember { mutableStateOf(existing?.iOwe ?: true) }
    var person by remember { mutableStateOf(existing?.person ?: "") }
    var amount by remember { mutableStateOf(existing?.amount?.toInputString() ?: "") }
    var currency by remember { mutableStateOf(existing?.currency ?: home.currency) }
    var account by remember { mutableStateOf(existing?.accountId) }
    var date by remember { mutableStateOf(existing?.date ?: "") }
    var due by remember { mutableStateOf(existing?.dueDate ?: "") }
    var note by remember { mutableStateOf(existing?.note ?: "") }
    var remind by remember { mutableStateOf(existing?.remind ?: true) }
    var error by remember { mutableStateOf(false) }
    val hasPayments = existing?.payments?.isNotEmpty() == true
    val shownCurrency = data.account(account)?.currency ?: currency
    LaunchedEffect(Unit) {
        onReady {
            vm.saveDebt(existing?.id, DebtInput(iOwe, person, Money.parse(amount) ?: Money.ZERO, currency, date, due, note, account, remind)) { ok ->
                if (ok) onDone() else error = true
            }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SegmentedToggle(listOf(t(tr, "debt_i_owe"), t(tr, "debt_owed_to_me")), if (iOwe) 0 else 1, th) { iOwe = it == 0 }
        OutlinedTextField(value = person, onValueChange = { person = it; error = false }, label = { Text(t(tr, "debt_person")) },
            singleLine = true, colors = otfColors(th), shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth())
        AmountField(amount, t(tr, "amount"), Currencies.symbol(shownCurrency), th) { amount = it; error = false }
        // repayments are in the debt's currency, so it is fixed once there are any
        if (account == null && !hasPayments) CurrencyDropdown(currency, t(tr, "currency"), th, Modifier.fillMaxWidth()) { currency = it }
        OptionalAccount(data, account, if (hasPayments) existing.currency else null, th, tr) {
            if (it == null) currency = shownCurrency
            account = it
        }
        DateField(date, t(tr, "date"), lang, th, tr) { date = it }
        OptionalDate(due, t(tr, "debt_due"), lang, th, tr) { due = it }
        if (due.isNotBlank()) SwitchRow(t(tr, "debt_remind"), t(tr, "debt_remind_hint"), remind, th) { remind = it }
        OutlinedTextField(value = note, onValueChange = { note = it }, label = { Text(t(tr, "note")) },
            colors = otfColors(th), shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth())
        if (error) Text(t(tr, "debt_invalid"), color = kBad, fontSize = 12.sp)
    }
}

@Composable
private fun PaymentDialog(d: Debt, vm: BudgetViewModel, lang: String, th: AppThemeData, tr: Map<String, String>, onDismiss: () -> Unit) {
    val data by vm.data.collectAsState()
    var amount by remember { mutableStateOf(d.left.toInputString()) }
    var date by remember { mutableStateOf("") }
    var account by remember { mutableStateOf(d.accountId?.takeIf { id -> data.activeAccounts.any { it.id == id } }) }
    var error by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(t(tr, "debt_payment_add"), color = th.fg, fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                AmountField(amount, t(tr, "amount"), Currencies.symbol(d.currency), th, error) { amount = it; error = false }
                OptionalAccount(data, account, d.currency, th, tr) { account = it }
                DateField(date, t(tr, "date"), lang, th, tr) { date = it }
                if (error) Text(t(tr, "debt_payment_invalid").replace("{left}", d.left.inCurrency(d.currency)), color = kBad, fontSize = 12.sp)
            }
        },
        confirmButton = {
            TextButton(onClick = { vm.addDebtPayment(d.id, Money.parse(amount) ?: Money.ZERO, date, account) { ok -> if (ok) onDismiss() else error = true } }) {
                Text(t(tr, "ok"), color = th.accent, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(t(tr, "cancel"), color = th.fg.copy(alpha = 0.6f)) } },
        containerColor = th.cardBg, shape = RoundedCornerShape(24.dp)
    )
}
