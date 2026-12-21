@file:OptIn(ExperimentalMaterial3Api::class)

package app.flowi.ui.recurring

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flowi.data.repository.RuleInput
import app.flowi.domain.budget.normalizeDate
import app.flowi.domain.budget.todayIso
import app.flowi.domain.model.BudgetData
import app.flowi.domain.model.Money
import app.flowi.domain.model.PendingOccurrence
import app.flowi.domain.model.RecurringRule
import app.flowi.domain.model.TxnType
import app.flowi.domain.recurring.Frequency
import app.flowi.domain.recurring.RuleMode
import app.flowi.domain.recurring.Schedule
import app.flowi.ui.accounts.AccountPicker
import app.flowi.ui.accounts.inCurrency
import app.flowi.ui.accounts.rememberEntryAccount
import app.flowi.ui.budget.BudgetViewModel
import app.flowi.ui.components.AccordionSection
import app.flowi.ui.components.DateField
import app.flowi.ui.components.SegmentedToggle
import app.flowi.ui.dialogs.CurrencyTag
import app.flowi.ui.dialogs.IncomeDialog
import app.flowi.ui.dialogs.SpendDialog
import app.flowi.ui.dialogs.catDisplay
import app.flowi.ui.rates.formatRateDate
import app.flowi.ui.strings.t
import app.flowi.ui.theme.AppThemeData
import app.flowi.ui.theme.kBad
import app.flowi.ui.theme.otfColors
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

/** "Every 2 months on day 30", "Weekly on Mon", "Yearly on 29 Feb" — in the app language. */
fun scheduleText(s: Schedule, tr: Map<String, String>, language: String): String {
    val locale = Locale.forLanguageTag(language)
    val unit = when (s.frequency) {
        Frequency.DAILY -> if (s.interval == 1) t(tr, "rec_daily") else t(tr, "rec_every_n_days").replace("{n}", "${s.interval}")
        Frequency.WEEKLY -> (if (s.interval == 1) t(tr, "rec_weekly") else t(tr, "rec_every_n_weeks").replace("{n}", "${s.interval}")) +
            " · " + DayOfWeek.of(s.weekday).getDisplayName(TextStyle.SHORT, locale)
        Frequency.MONTHLY -> (if (s.interval == 1) t(tr, "rec_monthly") else t(tr, "rec_every_n_months").replace("{n}", "${s.interval}")) +
            " · " + t(tr, "rec_on_day").replace("{n}", "${s.monthDay}")
        Frequency.YEARLY -> (if (s.interval == 1) t(tr, "rec_yearly") else t(tr, "rec_every_n_years").replace("{n}", "${s.interval}")) +
            " · " + s.start.month.getDisplayName(TextStyle.SHORT, locale) + " " + s.start.dayOfMonth
    }
    return unit
}

private fun ruleTitle(r: RecurringRule, data: BudgetData, tr: Map<String, String>): String =
    if (r.type == TxnType.INCOME) r.source.ifBlank { t(tr, "rec_type_income") }
    else r.description.ifBlank { catDisplay(data.category(r.categoryId), tr) }

/** Settings: the list of recurring entries, with pause and add. */
@Composable
fun RecurringSection(vm: BudgetViewModel, language: String, th: AppThemeData, tr: Map<String, String>) {
    val rules by vm.rules.collectAsState()
    val data by vm.data.collectAsState()
    var expanded by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<RecurringRule?>(null) }
    var creating by remember { mutableStateOf(false) }
    AccordionSection(
        title = t(tr, "recurring"),
        subtitle = if (rules.isEmpty()) t(tr, "recurring_none") else t(tr, "recurring_count").replace("{n}", "${rules.size}"),
        expanded = expanded, th = th, onToggle = { expanded = !expanded }
    ) {
        Text(t(tr, "recurring_hint"), fontSize = 12.sp, color = th.fg.copy(alpha = 0.5f), lineHeight = 16.sp)
        Spacer(Modifier.height(6.dp))
        rules.forEach { r -> RuleRow(r, data, language, th, tr, onPause = { vm.setRulePaused(r.id, it) }) { editing = r } }
        TextButton(onClick = { creating = true }) {
            Icon(Icons.Default.Add, null, tint = th.accent, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(t(tr, "add_recurring"), color = th.accent, fontWeight = FontWeight.SemiBold)
        }
    }
    if (creating) RuleDialog(null, vm, language, th, tr) { creating = false }
    editing?.let { r -> RuleDialog(r, vm, language, th, tr) { editing = null } }
}

@Composable
private fun RuleRow(r: RecurringRule, data: BudgetData, language: String, th: AppThemeData, tr: Map<String, String>, onPause: (Boolean) -> Unit, onEdit: () -> Unit) {
    val account = data.account(r.accountId)
    val next = r.generatedUntil?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        ?.let { r.schedule.nextAfter(it) } ?: r.schedule.dates().firstOrNull()
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(onClickLabel = t(tr, "edit"), onClick = onEdit).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                ruleTitle(r, data, tr) + " · " + (if (r.type == TxnType.INCOME) "+" else "−") + r.amount.inCurrency(account?.currency ?: "USD"),
                color = if (r.paused) th.fg.copy(alpha = 0.45f) else th.fg, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis
            )
            Text(
                scheduleText(r.schedule, tr, language) + " · " +
                    (if (r.mode == RuleMode.ASK) t(tr, "rec_mode_ask_short") else t(tr, "rec_mode_auto_short")) +
                    (if (!r.paused && next != null) " · " + t(tr, "rec_next").replace("{date}", formatRateDate(next.toString(), language)) else "") +
                    (if (!r.paused && next == null) " · " + t(tr, "rec_finished") else ""),
                color = th.fg.copy(alpha = 0.55f), fontSize = 12.sp, lineHeight = 16.sp
            )
        }
        Switch(
            checked = !r.paused, onCheckedChange = { onPause(!it) },
            colors = SwitchDefaults.colors(checkedThumbColor = th.bg, checkedTrackColor = th.accent)
        )
    }
}

/** Home: recurring dates waiting for "confirm", "edit" or "skip". */
@Composable
fun InboxCard(vm: BudgetViewModel, language: String, th: AppThemeData, tr: Map<String, String>, sym: String) {
    val pending by vm.pending.collectAsState()
    val data by vm.data.collectAsState()
    if (pending.isEmpty()) return
    var editing by remember { mutableStateOf<PendingOccurrence?>(null) }
    var failed by remember { mutableStateOf(false) }
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = th.cardBg),
        elevation = CardDefaults.cardElevation(0.dp)
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(t(tr, "inbox_title").replace("{n}", "${pending.size}"), color = th.fg, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            if (failed) Text(t(tr, "inbox_failed"), color = kBad, fontSize = 12.sp)
            pending.take(5).forEach { p ->
                val account = data.account(p.rule.accountId)
                Column {
                    Text(
                        formatRateDate(p.date, language) + " · " + ruleTitle(p.rule, data, tr) + " · " +
                            (if (p.rule.type == TxnType.INCOME) "+" else "−") + p.rule.amount.inCurrency(account?.currency ?: "USD"),
                        color = th.fg, fontSize = 14.sp
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = { vm.confirmOccurrence(p.id) { ok -> failed = !ok; if (!ok) editing = p } }) {
                            Icon(Icons.Default.Check, null, tint = th.accent, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(t(tr, "inbox_confirm"), color = th.accent, fontWeight = FontWeight.SemiBold)
                        }
                        TextButton(onClick = { editing = p }) {
                            Text(t(tr, "inbox_edit"), color = th.fg.copy(alpha = 0.75f))
                        }
                        TextButton(onClick = { vm.skipOccurrence(p.id) }) {
                            Text(t(tr, "inbox_skip"), color = th.fg.copy(alpha = 0.55f))
                        }
                    }
                }
            }
            if (pending.size > 5) Text(t(tr, "inbox_more").replace("{n}", "${pending.size - 5}"), color = th.fg.copy(alpha = 0.55f), fontSize = 12.sp)
        }
    }
    editing?.let { p ->
        val draft = app.flowi.domain.model.EntryDraft(
            type = p.rule.type, amount = p.rule.amount, categoryId = p.rule.categoryId, accountId = p.rule.accountId,
            text = p.rule.text, date = p.date, note = p.rule.note, tags = p.rule.tags,
        )
        val title = t(tr, "inbox_edit_title").replace("{date}", formatRateDate(p.date, language))
        val submit: (app.flowi.domain.model.EntryDraft) -> Unit = { d -> vm.confirmOccurrence(p.id, d) { ok -> failed = !ok } }
        if (p.rule.type == TxnType.INCOME) IncomeDialog(vm, language, tr, th, draft = draft, title = title, onSubmit = submit) { editing = null }
        else SpendDialog(null, vm, language, tr, th, sym, draft = draft, title = title, onSubmit = submit) { editing = null }
    }
}

/** Create a recurring entry, or edit [existing] (changes apply to dates from today on). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RuleDialog(existing: RecurringRule?, vm: BudgetViewModel, language: String, th: AppThemeData, tr: Map<String, String>, onDismiss: () -> Unit) {
    val data by vm.data.collectAsState()
    val today = remember { todayIso() }
    var type by remember { mutableStateOf(existing?.type ?: TxnType.EXPENSE) }
    var amountStr by remember { mutableStateOf(existing?.amount?.toInputString() ?: "") }
    var account by rememberEntryAccount(vm, existing?.accountId)
    val categories = data.active + listOfNotNull(data.unallocated)
    var category by remember { mutableStateOf(existing?.categoryId ?: data.active.firstOrNull()?.id ?: data.unallocated?.id) }
    var text by remember { mutableStateOf(existing?.text ?: "") }
    var note by remember { mutableStateOf(existing?.note ?: "") }
    var tags by remember { mutableStateOf(existing?.tags ?: emptyList()) }
    var frequency by remember { mutableStateOf(existing?.schedule?.frequency ?: Frequency.MONTHLY) }
    var intervalStr by remember { mutableStateOf("${existing?.schedule?.interval ?: 1}") }
    var startStr by remember { mutableStateOf(existing?.schedule?.start?.toString() ?: today) }
    val start = normalizeDate(startStr)?.let { LocalDate.parse(it) } ?: LocalDate.parse(today)
    var weekday by remember { mutableStateOf(existing?.schedule?.weekday ?: start.dayOfWeek.value) }
    var monthDayStr by remember { mutableStateOf("${existing?.schedule?.monthDay ?: start.dayOfMonth}") }
    // 0 = never ends, 1 = on a date, 2 = after a number of times
    var endKind by remember { mutableStateOf(when { existing?.schedule?.end != null -> 1; existing?.schedule?.maxCount != null -> 2; else -> 0 }) }
    var endStr by remember { mutableStateOf(existing?.schedule?.end?.toString() ?: "") }
    var countStr by remember { mutableStateOf(existing?.schedule?.maxCount?.toString() ?: "12") }
    var mode by remember { mutableStateOf(existing?.mode ?: RuleMode.AUTO) }
    var catOpen by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }

    val amount = Money.parse(amountStr)
    val interval = intervalStr.toIntOrNull()?.takeIf { it in 1..Schedule.MAX_INTERVAL }
    val monthDay = monthDayStr.toIntOrNull()?.takeIf { it in 1..31 }
    val end = if (endKind == 1) normalizeDate(endStr.ifBlank { today }) else null
    val count = if (endKind == 2) countStr.toIntOrNull()?.takeIf { it >= 1 } else null
    val input = if (amount != null && amount.isPositive && interval != null && monthDay != null && account != null &&
        (endKind != 2 || count != null) && (type == TxnType.INCOME || category != null)) RuleInput(
        type = type, amount = amount, accountId = account!!, categoryId = if (type == TxnType.EXPENSE) category else null,
        text = text, note = note, frequency = frequency, interval = interval, weekday = weekday, monthDay = monthDay,
        startDate = start.toString(), endDate = end, maxCount = count, mode = mode,
        tags = tags,
    ) else null
    val preview = input?.let { i ->
        runCatching {
            Schedule(i.frequency, start, i.interval, i.weekday, i.monthDay, end?.let { LocalDate.parse(it) }, i.maxCount)
        }.getOrNull()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(t(tr, if (existing == null) "add_recurring" else "edit_recurring"), color = th.fg, fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (existing == null) {
                    SegmentedToggle(listOf(t(tr, "rec_type_expense"), t(tr, "rec_type_income")), if (type == TxnType.EXPENSE) 0 else 1, th) {
                        type = if (it == 0) TxnType.EXPENSE else TxnType.INCOME
                    }
                } else if (existing.generatedUntil != null) {
                    Text(t(tr, "rec_edit_future"), fontSize = 12.sp, color = th.fg.copy(alpha = 0.55f), lineHeight = 16.sp)
                }
                AccountPicker(data, account, th, tr) { account = it }
                OutlinedTextField(
                    value = amountStr, onValueChange = { amountStr = it }, label = { Text(t(tr, "amount")) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true,
                    colors = otfColors(th), shape = RoundedCornerShape(12.dp),
                    trailingIcon = { CurrencyTag(data.account(account)?.currency, th) }
                )
                if (type == TxnType.EXPENSE) {
                    Box {
                        OutlinedTextField(
                            value = catDisplay(data.category(category), tr), onValueChange = {}, readOnly = true,
                            label = { Text(t(tr, "category")) }, singleLine = true, colors = otfColors(th), shape = RoundedCornerShape(12.dp),
                            trailingIcon = { Icon(Icons.Default.ArrowDropDown, t(tr, "category"), tint = th.fg, modifier = Modifier.clickable { catOpen = true }) },
                            modifier = Modifier.fillMaxWidth()
                        )
                        DropdownMenu(expanded = catOpen, onDismissRequest = { catOpen = false }, modifier = Modifier.background(th.cardBg)) {
                            categories.forEach { c ->
                                DropdownMenuItem(text = { Text(catDisplay(c, tr), color = th.fg) }, onClick = { category = c.id; catOpen = false })
                            }
                        }
                    }
                }
                OutlinedTextField(
                    value = text, onValueChange = { text = it },
                    label = { Text(t(tr, if (type == TxnType.INCOME) "income_source" else "description")) },
                    singleLine = true, colors = otfColors(th), shape = RoundedCornerShape(12.dp)
                )
                OutlinedTextField(
                    value = note, onValueChange = { note = it }, label = { Text(t(tr, "note")) },
                    colors = otfColors(th), shape = RoundedCornerShape(12.dp), maxLines = 3
                )

                app.flowi.ui.tags.TagPicker(tags, vm, th, tr) { tags = it }

                Text(t(tr, "rec_repeat"), fontSize = 12.sp, color = th.fg.copy(alpha = 0.6f))
                SegmentedToggle(
                    listOf(t(tr, "rec_unit_day"), t(tr, "rec_unit_week"), t(tr, "rec_unit_month"), t(tr, "rec_unit_year")),
                    Frequency.entries.indexOf(frequency), th
                ) { frequency = Frequency.entries[it] }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(t(tr, "rec_every"), color = th.fg, fontSize = 14.sp)
                    OutlinedTextField(
                        value = intervalStr, onValueChange = { intervalStr = it.filter(Char::isDigit).take(3) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true,
                        colors = otfColors(th), shape = RoundedCornerShape(12.dp), modifier = Modifier.width(84.dp),
                        isError = interval == null
                    )
                    Text(t(tr, when (frequency) {
                        Frequency.DAILY -> "rec_units_days"; Frequency.WEEKLY -> "rec_units_weeks"
                        Frequency.MONTHLY -> "rec_units_months"; Frequency.YEARLY -> "rec_units_years"
                    }), color = th.fg, fontSize = 14.sp)
                }
                when (frequency) {
                    Frequency.WEEKLY -> FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        (1..7).forEach { d ->
                            val sel = d == weekday
                            Box(
                                Modifier.clip(RoundedCornerShape(10.dp))
                                    .background(if (sel) th.accent else th.fg.copy(alpha = 0.06f))
                                    .clickable(role = Role.RadioButton) { weekday = d }
                                    .semantics { selected = sel }
                                    .padding(horizontal = 10.dp, vertical = 8.dp)
                            ) {
                                Text(DayOfWeek.of(d).getDisplayName(TextStyle.SHORT, Locale.forLanguageTag(language)),
                                    color = if (sel) th.bg else th.fg, fontSize = 13.sp)
                            }
                        }
                    }
                    Frequency.MONTHLY -> {
                        OutlinedTextField(
                            value = monthDayStr, onValueChange = { monthDayStr = it.filter(Char::isDigit).take(2) },
                            label = { Text(t(tr, "rec_month_day")) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true,
                            colors = otfColors(th), shape = RoundedCornerShape(12.dp), isError = monthDay == null
                        )
                        if ((monthDay ?: 0) > 28) Text(t(tr, "rec_month_day_hint"), fontSize = 11.sp, color = th.fg.copy(alpha = 0.55f), lineHeight = 15.sp)
                    }
                    else -> {}
                }
                DateField(value = startStr, label = t(tr, "rec_start"), langCode = language, th = th, tr = tr) { startStr = it }
                if (existing == null && start.toString() < today) {
                    Text(t(tr, "rec_past_start"), fontSize = 11.sp, color = th.fg.copy(alpha = 0.55f), lineHeight = 15.sp)
                }

                Text(t(tr, "rec_ends"), fontSize = 12.sp, color = th.fg.copy(alpha = 0.6f))
                SegmentedToggle(listOf(t(tr, "rec_end_never"), t(tr, "rec_end_on"), t(tr, "rec_end_after")), endKind, th) { endKind = it }
                when (endKind) {
                    1 -> DateField(value = endStr, label = t(tr, "rec_end_date"), langCode = language, th = th, tr = tr) { endStr = it }
                    2 -> OutlinedTextField(
                        value = countStr, onValueChange = { countStr = it.filter(Char::isDigit).take(4) },
                        label = { Text(t(tr, "rec_end_count")) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true,
                        colors = otfColors(th), shape = RoundedCornerShape(12.dp), isError = count == null
                    )
                }

                Text(t(tr, "rec_mode"), fontSize = 12.sp, color = th.fg.copy(alpha = 0.6f))
                SegmentedToggle(listOf(t(tr, "rec_mode_auto"), t(tr, "rec_mode_ask")), if (mode == RuleMode.AUTO) 0 else 1, th) {
                    mode = if (it == 0) RuleMode.AUTO else RuleMode.ASK
                }
                preview?.let { s ->
                    val next = s.dates().firstOrNull { !it.isBefore(LocalDate.parse(today)) }
                    Text(
                        scheduleText(s, tr, language) + (next?.let { " · " + t(tr, "rec_next").replace("{date}", formatRateDate(it.toString(), language)) } ?: ""),
                        fontSize = 12.sp, color = th.accent, lineHeight = 16.sp
                    )
                }
                if (error) Text(t(tr, "rec_invalid"), fontSize = 12.sp, color = kBad)
                if (existing != null) {
                    TextButton(onClick = { confirmDelete = true }) { Text(t(tr, "delete_recurring"), color = kBad) }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val i = input
                if (i == null || (end != null && end < start.toString())) { error = true; return@TextButton }
                vm.saveRule(existing?.id, i) { ok -> if (ok) onDismiss() else error = true }
            }) { Text(t(tr, "ok"), color = th.accent, fontWeight = FontWeight.SemiBold) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(t(tr, "cancel"), color = th.fg.copy(alpha = 0.6f)) } },
        containerColor = th.cardBg,
        shape = RoundedCornerShape(24.dp)
    )
    if (confirmDelete && existing != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            text = { Text(t(tr, "confirm_delete_recurring"), color = th.fg) },
            confirmButton = { TextButton(onClick = { vm.deleteRule(existing.id); confirmDelete = false; onDismiss() }) { Text(t(tr, "delete"), color = kBad) } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(t(tr, "cancel"), color = th.fg.copy(alpha = 0.6f)) } },
            containerColor = th.cardBg
        )
    }
}
