@file:OptIn(ExperimentalMaterial3Api::class)

package app.flowi.ui.dialogs

import app.flowi.ui.components.shown
import androidx.compose.foundation.background
import app.flowi.domain.budget.BudgetCalculator
import app.flowi.domain.budget.BudgetPeriod
import app.flowi.domain.model.Category
import app.flowi.domain.model.CategoryKind
import app.flowi.domain.model.CategoryMode
import app.flowi.domain.model.Money
import app.flowi.domain.model.Percent
import app.flowi.domain.model.Txn
import app.flowi.domain.model.EntryDraft
import app.flowi.domain.model.EntryExtras
import app.flowi.domain.model.extras
import app.flowi.domain.model.with
import app.flowi.ui.entry.EntryExtrasFields
import app.flowi.domain.model.TxnType
import app.flowi.ui.budget.BudgetViewModel
import app.flowi.domain.currency.Currencies
import app.flowi.ui.accounts.AccountPicker
import app.flowi.ui.accounts.rememberEntryAccount
import app.flowi.ui.components.DateField
import app.flowi.ui.components.SquareSegmented
import app.flowi.ui.components.shakeOnTrigger
import app.flowi.ui.strings.t
import app.flowi.ui.theme.AppThemeData
import app.flowi.ui.theme.kBad
import app.flowi.ui.theme.kWarn
import app.flowi.ui.theme.otfColors
import app.flowi.ui.theme.spendStatusColor
import java.math.BigDecimal
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// ── Dialogs ───────────────────────────────────────────────────────────────────
// Every dialog owns its inputs and commits changes through BudgetViewModel;
// amounts are parsed straight into exact cents. v0.9: dates are picked with the calendar
// (DateField), never typed; the category mode selector is the new square
// segmented control; the quick-add expense dialog lists categories in the
// user's own order and preselects the top one.

/** The currency symbol next to an amount field ("" while the account is loading). */
@Composable
fun CurrencyTag(code: String?, th: AppThemeData) {
    if (code != null) Text(Currencies.symbol(code), color = th.accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
}

/**
 * Under an amount in another currency than the main one: what it is in the
 * main currency (rate of the entry's date), or that there is no rate yet.
 */
@Composable
fun InMainLine(vm: BudgetViewModel, account: Long?, amount: Money, inMain: Money?, sym: String, tr: Map<String, String>, th: AppThemeData) {
    if (!vm.isForeign(account) || !amount.isPositive) return
    Text(
        if (inMain != null) "≈ ${inMain.shown(sym)}" else t(tr, "no_rate_not_checked"),
        fontSize = 11.sp, color = th.fg.copy(alpha = 0.55f)
    )
}

/** Display name of a category; the Unallocated row is shown translated. */
fun catDisplay(c: Category?, tr: Map<String, String>): String =
    when {
        c == null        -> "?"
        c.isUnallocated  -> t(tr, "unallocated")
        else             -> c.name
    }

/**
 * Categories an expense can go to: active ones in the user's order, plus
 * Unallocated when it has money (or when there are no categories at all).
 */
fun spendOptions(vm: BudgetViewModel): List<Category> {
    val data = vm.data.value
    val named = data.active
    val unalloc = data.unallocated
    val unallocAll = vm.summary(BudgetPeriod.ALL).unallocated?.allocated ?: Money.ZERO
    return if (unalloc != null && (unallocAll.isPositive || named.isEmpty())) named + unalloc else named
}

@Composable
fun IncomeDialog(
    vm: BudgetViewModel, lang: String, tr: Map<String, String>, th: AppThemeData,
    /** Prefilled values (favourite, recurring date); null = empty. */
    draft: EntryDraft? = null,
    title: String? = null,
    /** Instead of adding the income: hand the entered values back (e.g. confirm a recurring date). */
    onSubmit: ((EntryDraft) -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    var source    by remember { mutableStateOf(draft?.text ?: "") }
    var amountStr by remember { mutableStateOf(draft?.amount?.toInputString() ?: "") }
    var dateStr   by remember { mutableStateOf(draft?.date ?: "") }          // "" = today
    var extras    by remember { mutableStateOf(draft?.extras ?: EntryExtras()) }
    val data by vm.data.collectAsState()
    var account by rememberEntryAccount(vm, draft?.accountId)
    AlertDialog(
        onDismissRequest = onDismiss,
        title  = { Text(title ?: t(tr,"add_income"), color = th.fg, fontWeight = FontWeight.Bold) },
        text   = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                AccountPicker(data, account, th, tr) { account = it }
                OutlinedTextField(
                    value = amountStr, onValueChange = { amountStr = it },
                    label  = { Text(t(tr,"income_amount")) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true, colors = otfColors(th),
                    shape = RoundedCornerShape(12.dp),
                    trailingIcon = { CurrencyTag(data.account(account)?.currency, th) }
                )
                OutlinedTextField(
                    value = source, onValueChange = { source = it },
                    label = { Text(t(tr,"income_source")) },
                    singleLine = true, colors = otfColors(th),
                    shape = RoundedCornerShape(12.dp)
                )
                DateField(
                    value = dateStr, label = t(tr,"date"),
                    langCode = lang, th = th, tr = tr
                ) { dateStr = it }
                EntryExtrasFields(extras, vm, lang, th, tr) { extras = it }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val amt = Money.parse(amountStr) ?: Money.ZERO
                if (onSubmit != null) {
                    if (!amt.isPositive) return@TextButton
                    onSubmit((draft ?: EntryDraft()).copy(type = TxnType.INCOME, amount = amt, categoryId = null,
                        accountId = account, text = source, date = dateStr).with(extras))
                } else vm.addIncome(source, amt, dateStr, account, extras)  // ignored unless positive; "" = today
                onDismiss()
            }) { Text(t(tr,"ok"), color = th.accent, fontWeight = FontWeight.SemiBold) }
        },
        dismissButton  = {
            TextButton(onClick = onDismiss) { Text(t(tr,"cancel"), color = th.fg.copy(alpha = 0.6f)) }
        },
        containerColor = th.cardBg,
        shape          = RoundedCornerShape(24.dp)
    )
}

/** Create a category, or edit [existing]. */
@Composable
fun CategoryDialog(
    existing: Category?,
    vm: BudgetViewModel,
    tr: Map<String, String>,
    th: AppThemeData,
    sym: String,
    onDismiss: () -> Unit
) {
    var name      by remember { mutableStateOf(existing?.name ?: "") }
    var valueStr  by remember {
        mutableStateOf(
            when {
                existing == null                              -> ""
                existing.mode == CategoryMode.PERCENTAGE      -> Percent.format(existing.valueBps)
                else                                          -> existing.fixedAmount.toInputString()
            }
        )
    }
    var mode      by remember { mutableStateOf(existing?.mode?.key ?: "percentage") }
    var overdraft by remember { mutableStateOf(existing?.overdraft ?: false) }
    var kind      by remember { mutableStateOf(existing?.kind?.key ?: "spending") }   // v0.9.2
    var pctError  by remember { mutableStateOf(false) }                           // v0.9.5
    var shakeTick by remember { mutableIntStateOf(0) }                             // v0.9.6
    val haptic = LocalHapticFeedback.current

    AlertDialog(
        onDismissRequest = onDismiss,
        title  = {
            Text(
                if (existing != null) t(tr,"edit_category") else t(tr,"add_category"),
                color = th.fg, fontWeight = FontWeight.Bold
            )
        },
        text   = {
            Column(
                Modifier.shakeOnTrigger(shakeTick),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = name, onValueChange = { name = it },
                    label = { Text(t(tr,"category_name")) },
                    singleLine = true, colors = otfColors(th),
                    shape = RoundedCornerShape(12.dp)
                )
                Text(t(tr,"mode"), fontSize = 12.sp, color = th.fg.copy(alpha = 0.6f))
                SquareSegmented(
                    options = listOf(
                        "percentage" to t(tr,"percentage"),
                        "monthly"    to t(tr,"monthly"),
                        "annual"     to t(tr,"annual")
                    ),
                    selectedKey = mode,
                    th = th
                ) { mode = it; pctError = false }
                if (mode == "percentage") {
                    Text(t(tr,"pct_hint"), fontSize = 11.sp, color = th.fg.copy(alpha = 0.45f))
                }
                // v0.9.2: what this category IS — normal spending or set-aside savings
                Text(t(tr,"category_kind"), fontSize = 12.sp, color = th.fg.copy(alpha = 0.6f))
                SquareSegmented(
                    options = listOf(
                        "spending" to t(tr,"kind_spending"),
                        "saving"   to t(tr,"kind_saving")
                    ),
                    selectedKey = kind,
                    th = th
                ) { kind = it }
                if (kind == "saving") {
                    Text(t(tr,"kind_hint"), fontSize = 11.sp, color = th.fg.copy(alpha = 0.45f))
                }
                OutlinedTextField(
                    value = valueStr, onValueChange = { valueStr = it; pctError = false },
                    label = { Text(t(tr,"category_value")) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true, colors = otfColors(th),
                    shape = RoundedCornerShape(12.dp),
                    isError = pctError,
                    trailingIcon = {
                        Text(
                            if (mode == "percentage") "%" else sym,
                            color = if (pctError) kBad else th.accent,
                            fontSize = 14.sp, fontWeight = FontWeight.SemiBold
                        )
                    }
                )
                if (pctError) {
                    val usedBps = BudgetCalculator.percentSumExcluding(vm.data.value.categories, existing?.id)
                    val left = (Percent.FULL_BPS - usedBps).coerceAtLeast(0)
                    Text(
                        t(tr,"pct_limit_error").replace("{left}", "%.2f".format(BigDecimal.valueOf(left.toLong(), 2))),
                        fontSize = 11.sp, color = kBad
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked         = overdraft,
                        onCheckedChange = { overdraft = it },
                        colors          = CheckboxDefaults.colors(checkedColor = th.accent)
                    )
                    Text(t(tr,"allow_overdraft"), color = th.fg, fontSize = 13.sp)
                }
            }
        },
        confirmButton  = {
            TextButton(onClick = {
                val m = CategoryMode.of(mode)
                val bps = if (m == CategoryMode.PERCENTAGE) Percent.parseBps(valueStr) ?: 0 else 0
                val fixed = if (m.isFixed) Money.parse(valueStr) ?: Money.ZERO else Money.ZERO
                // v0.9.5: hard 100% ceiling for percentage categories (exact, in basis points)
                if (m == CategoryMode.PERCENTAGE &&
                    !BudgetCalculator.fitsPercentCap(vm.data.value.categories, existing?.id, bps)) {
                    pctError = true
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    shakeTick++          // no-no
                    return@TextButton
                }
                vm.saveCategory(existing?.id, name, m, bps, fixed, overdraft, CategoryKind.of(kind))
                onDismiss()
            }) { Text(t(tr,"ok"), color = th.accent, fontWeight = FontWeight.SemiBold) }
        },
        dismissButton  = {
            TextButton(onClick = onDismiss) { Text(t(tr,"cancel"), color = th.fg.copy(alpha = 0.6f)) }
        },
        containerColor = th.cardBg,
        shape          = RoundedCornerShape(24.dp)
    )
}

/**
 * Record an expense. With [fixedTarget] the category is locked (spend button on
 * a category card); with null the user picks a category (quick-add FAB).
 * The preselected category is the TOP one of the user's own list order.
 */
@Composable
fun SpendDialog(
    fixedTarget: Long?,
    vm: BudgetViewModel,
    lang: String,
    tr: Map<String, String>,
    th: AppThemeData,
    sym: String,
    period: BudgetPeriod = BudgetPeriod.ALL,      // v0.9.3: limits follow the Budget screen filter
    /** Prefilled values (favourite, recurring date); null = empty. */
    draft: EntryDraft? = null,
    title: String? = null,
    /** Instead of adding the expense: hand the entered values back (e.g. confirm a recurring date). */
    onSubmit: ((EntryDraft) -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val data by vm.data.collectAsState()
    val options = remember { spendOptions(vm) }
    val prefilled = draft?.categoryId?.takeIf { id -> data.category(id)?.let { !it.isArchived } == true }
    if (fixedTarget == null && prefilled == null && options.isEmpty()) { LaunchedEffect(Unit) { onDismiss() }; return }
    var target    by remember { mutableStateOf(fixedTarget ?: prefilled ?: options.first().id) }
    var amountStr by remember { mutableStateOf(draft?.amount?.toInputString() ?: "") }
    var desc      by remember { mutableStateOf(draft?.text ?: "") }
    var dateStr   by remember { mutableStateOf(draft?.date ?: "") }          // "" = today
    var extras    by remember { mutableStateOf(draft?.extras ?: EntryExtras()) }
    var expanded  by remember { mutableStateOf(false) }
    var shakeTick by remember { mutableIntStateOf(0) }        // v0.9.6
    val haptic = LocalHapticFeedback.current
    var account by rememberEntryAccount(vm, draft?.accountId)

    // v0.9.6: live remaining + overdraft status for the chosen category
    val targetCat = data.category(target)
    val remaining = remember(data, target, period) { vm.summary(period).remaining(target) }
    val amtVal    = Money.parse(amountStr) ?: Money.ZERO
    val odOn      = targetCat?.let { !it.isUnallocated && it.overdraft } ?: false
    // budgets are in the main currency: compare the amount converted at the entry date's rate
    val amtMain   = vm.toMain(amtVal, account, dateStr)
    val status    = if (amtMain == null) 0 else BudgetCalculator.spendStatus(remaining, amtMain, odOn)

    AlertDialog(
        onDismissRequest = onDismiss,
        title  = {
            Text(
                title ?: "${t(tr,"spend_from")}: ${catDisplay(targetCat, tr)}",
                color = th.fg, fontWeight = FontWeight.Bold
            )
        },
        text   = {
            Column(
                Modifier.shakeOnTrigger(shakeTick).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Category picker — only for quick-add
                if (fixedTarget == null) {
                    Box {
                        OutlinedTextField(
                            value = catDisplay(targetCat, tr), onValueChange = {},
                            label = { Text(t(tr,"category")) },
                            readOnly = true, singleLine = true, colors = otfColors(th),
                            shape = RoundedCornerShape(12.dp),
                            trailingIcon = {
                                Icon(Icons.Default.ArrowDropDown, null, tint = th.fg,
                                    modifier = Modifier.clickable { expanded = true })
                            }
                        )
                        DropdownMenu(
                            expanded          = expanded,
                            onDismissRequest  = { expanded = false },
                            modifier          = Modifier.background(th.cardBg)
                        ) {
                            options.forEach { cat ->
                                DropdownMenuItem(
                                    text    = { Text(catDisplay(cat, tr), color = th.fg) },
                                    onClick = { target = cat.id; expanded = false }
                                )
                            }
                        }
                    }
                }
                // Info chip: remaining money, colored by overdraft status
                Box(
                    Modifier
                        .background(spendStatusColor(status, th).copy(alpha = 0.1f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                ) {
                    Text(
                        "${t(tr,"remaining")}: ${remaining.shown(sym)}",
                        fontSize = 12.sp,
                        color    = spendStatusColor(status, th),
                        fontWeight = FontWeight.Medium
                    )
                }
                AccountPicker(data, account, th, tr) { account = it }
                OutlinedTextField(
                    value = amountStr, onValueChange = { amountStr = it },
                    label = { Text(t(tr,"amount")) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true, colors = otfColors(th),
                    shape = RoundedCornerShape(12.dp),
                    isError = status == 2,
                    trailingIcon = { CurrencyTag(data.account(account)?.currency, th) }
                )
                when (status) {
                    2 -> Text(t(tr,"over_error"), fontSize = 11.sp, color = kBad)
                    1 -> Text(t(tr,"over_warn"), fontSize = 11.sp, color = kWarn)
                }
                InMainLine(vm, account, amtVal, amtMain, sym, tr, th)
                OutlinedTextField(
                    value = desc, onValueChange = { desc = it },
                    label = { Text(t(tr,"description")) },
                    singleLine = true, colors = otfColors(th),
                    shape = RoundedCornerShape(12.dp)
                )
                DateField(
                    value = dateStr, label = t(tr,"date"),
                    langCode = lang, th = th, tr = tr
                ) { dateStr = it }
                EntryExtrasFields(extras, vm, lang, th, tr) { extras = it }
            }
        },
        confirmButton  = {
            TextButton(onClick = {
                if (status == 2) {                   // overdraft off — not enough left
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    shakeTick++          // no-no
                    return@TextButton
                }
                if (onSubmit != null) {
                    if (!amtVal.isPositive) return@TextButton
                    onSubmit((draft ?: EntryDraft()).copy(type = TxnType.EXPENSE, amount = amtVal, categoryId = target,
                        accountId = account, text = desc, date = dateStr).with(extras))
                } else vm.addExpense(target, amtVal, desc, dateStr, account, extras)   // ignored unless positive
                onDismiss()
            }) { Text(t(tr,"ok"), color = th.accent, fontWeight = FontWeight.SemiBold) }
        },
        dismissButton  = {
            TextButton(onClick = onDismiss) { Text(t(tr,"cancel"), color = th.fg.copy(alpha = 0.6f)) }
        },
        containerColor = th.cardBg,
        shape          = RoundedCornerShape(24.dp)
    )
}

@Composable
fun EditExpenseDialog(
    expense: Txn,
    vm: BudgetViewModel,
    lang: String,
    tr: Map<String, String>,
    th: AppThemeData,
    sym: String,
    onDismiss: () -> Unit
) {
    val data by vm.data.collectAsState()
    val cats = remember {
        val d = vm.data.value
        (d.active + listOfNotNull(d.unallocated, d.category(expense.categoryId))).distinctBy { it.id }
    }
    var category  by remember { mutableStateOf(expense.categoryId ?: cats.first().id) }
    var amountStr by remember { mutableStateOf(expense.amount.toInputString()) }
    var desc      by remember { mutableStateOf(expense.description) }
    var date      by remember { mutableStateOf(expense.date) }
    var account   by remember { mutableStateOf(expense.accountId) }
    var extras    by remember { mutableStateOf(expense.extras) }
    var expanded  by remember { mutableStateOf(false) }
    var shakeTick by remember { mutableIntStateOf(0) }        // v0.9.6
    val haptic = LocalHapticFeedback.current

    // v0.9.6: overdraft check — the original amount returns to the pool first
    val categoryRow = data.category(category)
    // the original amount (as counted, in the main currency) returns to the pool first
    val remaining = remember(data, category) { vm.summary(BudgetPeriod.ALL).remaining(category) } +
        (if (category == expense.categoryId) vm.toMain(expense.amount, expense.accountId, expense.date) ?: Money.ZERO else Money.ZERO)
    val amtVal = Money.parse(amountStr) ?: Money.ZERO
    val odOn   = categoryRow?.let { !it.isUnallocated && it.overdraft } ?: false
    val amtMain = vm.toMain(amtVal, account, date.ifBlank { expense.date })
    val status = if (amtMain == null) 0 else BudgetCalculator.spendStatus(remaining, amtMain, odOn)

    AlertDialog(
        onDismissRequest = onDismiss,
        title  = { Text(t(tr,"edit_expense"), color = th.fg, fontWeight = FontWeight.Bold) },
        text   = {
            Column(
                Modifier.shakeOnTrigger(shakeTick).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box {
                    OutlinedTextField(
                        value = catDisplay(categoryRow, tr), onValueChange = {},
                        label = { Text(t(tr,"category")) },
                        readOnly = true, singleLine = true, colors = otfColors(th),
                        shape = RoundedCornerShape(12.dp),
                        trailingIcon = {
                            Icon(Icons.Default.ArrowDropDown, null, tint = th.fg,
                                modifier = Modifier.clickable { expanded = true })
                        }
                    )
                    DropdownMenu(
                        expanded          = expanded,
                        onDismissRequest  = { expanded = false },
                        modifier          = Modifier.background(th.cardBg)
                    ) {
                        cats.forEach { cat ->
                            DropdownMenuItem(
                                text    = { Text(catDisplay(cat, tr), color = th.fg) },
                                onClick = { category = cat.id; expanded = false }
                            )
                        }
                    }
                }
                AccountPicker(data, account, th, tr, extra = data.account(expense.accountId)) { account = it }
                OutlinedTextField(
                    value = amountStr, onValueChange = { amountStr = it }, label = { Text(t(tr,"amount")) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true, colors = otfColors(th), shape = RoundedCornerShape(12.dp),
                    trailingIcon = { CurrencyTag(data.account(account)?.currency, th) }
                )
                Text(
                    "${t(tr,"remaining")}: ${remaining.shown(sym)}",
                    fontSize = 11.sp,
                    color = if (status == 0) th.fg.copy(alpha = 0.45f) else spendStatusColor(status, th)
                )
                when (status) {
                    2 -> Text(t(tr,"over_error"), fontSize = 11.sp, color = kBad)
                    1 -> Text(t(tr,"over_warn"), fontSize = 11.sp, color = kWarn)
                }
                InMainLine(vm, account, amtVal, amtMain, sym, tr, th)
                OutlinedTextField(
                    value = desc, onValueChange = { desc = it }, label = { Text(t(tr,"description")) },
                    singleLine = true, colors = otfColors(th), shape = RoundedCornerShape(12.dp)
                )
                DateField(
                    value = date, label = t(tr,"date"),
                    langCode = lang, th = th, tr = tr
                ) { date = it }
                EntryExtrasFields(extras, vm, lang, th, tr) { extras = it }
            }
        },
        confirmButton  = {
            TextButton(onClick = {
                if (status == 2) {                   // overdraft off — not enough left
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    shakeTick++          // no-no
                    return@TextButton
                }
                vm.updateExpense(
                    expense.id, category,
                    Money.parse(amountStr) ?: expense.amount,
                    desc, date.ifBlank { expense.date }, account, extras
                )
                onDismiss()
            }) { Text(t(tr,"ok"), color = th.accent, fontWeight = FontWeight.SemiBold) }
        },
        dismissButton  = {
            TextButton(onClick = onDismiss) { Text(t(tr,"cancel"), color = th.fg.copy(alpha = 0.6f)) }
        },
        containerColor = th.cardBg,
        shape          = RoundedCornerShape(24.dp)
    )
}

@Composable
fun EditIncomeDialog(
    income: Txn,
    vm: BudgetViewModel,
    lang: String,
    tr: Map<String, String>,
    th: AppThemeData,
    onDismiss: () -> Unit
) {
    var source    by remember { mutableStateOf(income.source) }
    var amountStr by remember { mutableStateOf(income.amount.toInputString()) }
    var date      by remember { mutableStateOf(income.date) }
    var account   by remember { mutableStateOf(income.accountId) }
    var extras    by remember { mutableStateOf(income.extras) }
    val data by vm.data.collectAsState()

    AlertDialog(
        onDismissRequest = onDismiss,
        title  = { Text(t(tr,"edit_income"), color = th.fg, fontWeight = FontWeight.Bold) },
        text   = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = source, onValueChange = { source = it }, label = { Text(t(tr,"source")) },
                    singleLine = true, colors = otfColors(th), shape = RoundedCornerShape(12.dp)
                )
                AccountPicker(data, account, th, tr, extra = data.account(income.accountId)) { account = it }
                OutlinedTextField(
                    value = amountStr, onValueChange = { amountStr = it }, label = { Text(t(tr,"amount")) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true, colors = otfColors(th), shape = RoundedCornerShape(12.dp),
                    trailingIcon = { CurrencyTag(data.account(account)?.currency, th) }
                )
                DateField(
                    value = date, label = t(tr,"date"),
                    langCode = lang, th = th, tr = tr
                ) { date = it }
                EntryExtrasFields(extras, vm, lang, th, tr) { extras = it }
            }
        },
        confirmButton  = {
            TextButton(onClick = {
                vm.updateIncome(
                    income.id, source,
                    Money.parse(amountStr) ?: income.amount,
                    date.ifBlank { income.date }, account, extras
                )
                onDismiss()
            }) { Text(t(tr,"ok"), color = th.accent, fontWeight = FontWeight.SemiBold) }
        },
        dismissButton  = {
            TextButton(onClick = onDismiss) { Text(t(tr,"cancel"), color = th.fg.copy(alpha = 0.6f)) }
        },
        containerColor = th.cardBg,
        shape          = RoundedCornerShape(24.dp)
    )
}

@Composable
fun ConfirmDialog(message: String, tr: Map<String, String>, th: AppThemeData, onResult: (Boolean) -> Unit) {
    AlertDialog(
        onDismissRequest = { onResult(false) },
        text             = { Text(message, color = th.fg) },
        confirmButton    = {
            TextButton(onClick = { onResult(true) }) {
                Text(t(tr,"yes"), color = kBad, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton    = {
            TextButton(onClick = { onResult(false) }) { Text(t(tr,"no"), color = th.accent) }
        },
        containerColor   = th.cardBg,
        shape            = RoundedCornerShape(24.dp)
    )
}

/**
 * v0.9.3: split one purchase across several categories. Each part has its own
 * category + amount; description and date are shared; the total is computed
 * live so the user always sees what the parts add up to. Every part is stored
 * as a normal expense carrying a common splitId (marked ⇄ in History).
 */
@Composable
fun SplitExpenseDialog(
    vm: BudgetViewModel,
    lang: String,
    tr: Map<String, String>,
    th: AppThemeData,
    sym: String,
    onDismiss: () -> Unit
) {
    val data by vm.data.collectAsState()
    val options = remember { spendOptions(vm) }
    if (options.isEmpty()) { LaunchedEffect(Unit) { onDismiss() }; return }
    // part = category id to amount-text
    val parts = remember {
        mutableStateListOf(
            options.first().id to "",
            options.getOrElse(1) { options.first() }.id to ""
        )
    }
    var desc    by remember { mutableStateOf("") }
    var dateStr by remember { mutableStateOf("") }            // "" = today
    var extras  by remember { mutableStateOf(EntryExtras()) }
    var menuFor by remember { mutableStateOf<Int?>(null) }
    var shakeTick by remember { mutableIntStateOf(0) }        // v0.9.6
    val haptic = LocalHapticFeedback.current
    var account by rememberEntryAccount(vm)

    val amounts = parts.map { Money.parse(it.second) ?: Money.ZERO }
    val total   = Money.sum(amounts)

    // v0.9.6: remaining per category; parts hitting the SAME category are summed
    val summaryAll = remember(data) { vm.summary(BudgetPeriod.ALL) }
    val remainingByCat = parts.map { it.first }.distinct()
        .associateWith { summaryAll.remaining(it) }
    // budgets are in the main currency; without a rate the parts are not checked
    val enteredByCat = parts.groupBy { it.first }
        .mapValues { (_, l) -> Money.sum(l.map { Money.parse(it.second) ?: Money.ZERO }).let { vm.toMain(it, account, dateStr) ?: Money.ZERO } }
    fun statusOf(cat: Long): Int {
        val od = data.category(cat)?.let { !it.isUnallocated && it.overdraft } ?: false
        return BudgetCalculator.spendStatus(remainingByCat[cat] ?: Money.ZERO, enteredByCat[cat] ?: Money.ZERO, od)
    }
    // One status per category per recomposition — the rows below just look it up
    val statusByCat = remainingByCat.keys.associateWith { statusOf(it) }
    val anyBlocked  = statusByCat.values.any { it == 2 }

    AlertDialog(
        onDismissRequest = onDismiss,
        title  = { Text(t(tr,"split_expense"), color = th.fg, fontWeight = FontWeight.Bold) },
        text   = {
            Column(
                Modifier
                    .shakeOnTrigger(shakeTick)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                AccountPicker(data, account, th, tr) { account = it }
                parts.forEachIndexed { i, part ->
                    Row(
                        verticalAlignment     = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Column(Modifier.weight(1f)) {
                        Box {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .border(1.dp, th.fg.copy(alpha = 0.3f), RoundedCornerShape(12.dp))
                                    .clickable { menuFor = i }
                                    .padding(horizontal = 10.dp, vertical = 14.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment     = Alignment.CenterVertically
                            ) {
                                Text(
                                    catDisplay(data.category(part.first), tr),
                                    color = th.fg, fontSize = 13.sp,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Icon(Icons.Default.ArrowDropDown, null, tint = th.fg, modifier = Modifier.size(18.dp))
                            }
                            DropdownMenu(
                                expanded         = menuFor == i,
                                onDismissRequest = { menuFor = null },
                                modifier         = Modifier.background(th.cardBg)
                            ) {
                                options.forEach { cat ->
                                    DropdownMenuItem(
                                        text    = { Text(catDisplay(cat, tr), color = th.fg) },
                                        onClick = { parts[i] = cat.id to parts[i].second; menuFor = null }
                                    )
                                }
                            }
                        }
                        Text(
                            "${t(tr,"remaining")}: ${(remainingByCat[part.first] ?: Money.ZERO).shown(sym)}",
                            fontSize = 10.sp,
                            color = if ((statusByCat[part.first] ?: 0) == 0) th.fg.copy(alpha = 0.45f)
                                    else spendStatusColor(statusByCat[part.first] ?: 0, th),
                            modifier = Modifier.padding(start = 2.dp, top = 2.dp)
                        )
                        }
                        OutlinedTextField(
                            value = part.second,
                            onValueChange = { parts[i] = parts[i].first to it },
                            label = { Text(t(tr,"amount"), fontSize = 11.sp) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            singleLine = true, colors = otfColors(th),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.width(104.dp),
                            isError = (statusByCat[part.first] ?: 0) == 2
                        )
                        if (parts.size > 2) {
                            Box(
                                Modifier
                                    .size(26.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(kBad.copy(alpha = 0.12f))
                                    .clickable { parts.removeAt(i) },
                                contentAlignment = Alignment.Center
                            ) { Text("×", color = kBad, fontSize = 15.sp, fontWeight = FontWeight.Bold) }
                        }
                    }
                    when (statusByCat[part.first] ?: 0) {
                        2 -> Text(t(tr,"over_error"), fontSize = 10.sp, color = kBad)
                        1 -> Text(t(tr,"over_warn"), fontSize = 10.sp, color = kWarn)
                    }
                }

                if (parts.size < 6) {
                    TextButton(onClick = { parts.add(options.first().id to "") }) {
                        Text("+ ${t(tr,"category")}", color = th.accent, fontSize = 13.sp)
                    }
                }

                OutlinedTextField(
                    value = desc, onValueChange = { desc = it },
                    label = { Text(t(tr,"description")) },
                    singleLine = true, colors = otfColors(th),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                DateField(
                    value = dateStr, label = t(tr,"date"),
                    langCode = lang, th = th, tr = tr
                ) { dateStr = it }
                EntryExtrasFields(extras, vm, lang, th, tr) { extras = it }

                // Live total: "12.00 + 5.50 = 17.50 $"
                Box(
                    Modifier
                        .fillMaxWidth()
                        .background(th.accent.copy(alpha = 0.1f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 10.dp, vertical = 7.dp)
                ) {
                    Text(
                        "${t(tr,"split_total")}: " +
                            amounts.joinToString(" + ") { it.format() } +
                            " = ${total.format()} ${data.account(account)?.currency?.let { Currencies.symbol(it) } ?: sym}",
                        fontSize   = 12.sp,
                        color      = th.accent,
                        fontWeight = FontWeight.Medium
                    )
                }
                InMainLine(vm, account, total, vm.toMain(total, account, dateStr), sym, tr, th)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (amounts.any { !it.isPositive } || anyBlocked) {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    shakeTick++          // no-no
                    return@TextButton
                }
                vm.addSplitExpense(parts.mapIndexed { i, p -> p.first to amounts[i] }, desc, dateStr, account, extras)
                onDismiss()
            }) { Text(t(tr,"ok"), color = th.accent, fontWeight = FontWeight.SemiBold) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(t(tr,"cancel"), color = th.fg.copy(alpha = 0.6f)) }
        },
        containerColor = th.cardBg,
        shape          = RoundedCornerShape(24.dp)
    )
}
