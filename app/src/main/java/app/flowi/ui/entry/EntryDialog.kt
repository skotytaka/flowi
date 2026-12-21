package app.flowi.ui.entry

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flowi.domain.budget.BudgetCalculator
import app.flowi.domain.budget.BudgetPeriod
import app.flowi.domain.model.BudgetData
import app.flowi.domain.model.Category
import app.flowi.domain.model.EntryDraft
import app.flowi.domain.model.EntryExtras
import app.flowi.domain.model.Money
import app.flowi.domain.model.QuickTemplate
import app.flowi.domain.model.TxnType
import app.flowi.domain.model.extras
import app.flowi.domain.model.with
import app.flowi.ui.accounts.AccountPicker
import app.flowi.ui.accounts.rememberEntryAccount
import app.flowi.ui.budget.BudgetViewModel
import app.flowi.ui.components.AlertDialog
import app.flowi.ui.components.DateField
import app.flowi.ui.components.SegmentedToggle
import app.flowi.ui.components.Text
import app.flowi.ui.components.shakeOnTrigger
import app.flowi.ui.components.shown
import app.flowi.ui.dialogs.AmountError
import app.flowi.ui.dialogs.CurrencyTag
import app.flowi.ui.dialogs.InMainLine
import app.flowi.ui.dialogs.spendOptions
import app.flowi.ui.icons.FlowiIcons
import app.flowi.ui.strings.t
import app.flowi.ui.theme.AppThemeData
import app.flowi.ui.theme.kBad
import app.flowi.ui.theme.kWarn
import app.flowi.ui.theme.otfColors
import app.flowi.ui.theme.spendStatusColor

/** What is typed into an entry. Kept when the type is switched. */
@Stable
class EntryForm(income: Boolean, target: Long?, draft: EntryDraft?) {
    var income by mutableStateOf(income)
    var target by mutableStateOf(target)
    var amountStr by mutableStateOf(draft?.amount?.toInputString() ?: "")
    var text by mutableStateOf(draft?.text ?: "")
    /** "" = today. */
    var date by mutableStateOf(draft?.date ?: "")
    var extras by mutableStateOf(draft?.extras ?: EntryExtras())
    var amountError by mutableStateOf(false)
    var shakeTick by mutableIntStateOf(0)
    val amount: Money get() = Money.parse(amountStr) ?: Money.ZERO
}

/** How the entered amount fits the chosen category: 0 fits, 1 over with overdraft, 2 not allowed. */
private class SpendCheck(val remaining: Money, val inMain: Money?, val status: Int)

private fun spendCheck(form: EntryForm, account: Long?, period: BudgetPeriod, vm: BudgetViewModel, data: BudgetData): SpendCheck {
    val target = form.target ?: return SpendCheck(Money.ZERO, null, 0)
    val remaining = vm.summary(period).remaining(target)
    val overdraft = data.budgetCategory(target)?.let { !it.isUnallocated && it.overdraft } ?: false
    // budgets are in the main currency: compare the amount converted at the entry date's rate
    val inMain = vm.toMain(form.amount, account, form.date)
    return SpendCheck(remaining, inMain, if (inMain == null) 0 else BudgetCalculator.spendStatus(remaining, inMain, overdraft))
}

/**
 * One window for an expense and an income, with a switch on top. The switch
 * is left out when the type is given: a category's own button ([fixedTarget]),
 * a favourite or a recurring date.
 */
@Composable
fun EntryDialog(
    vm: BudgetViewModel, lang: String, tr: Map<String, String>, th: AppThemeData, sym: String,
    income: Boolean = false,
    switchable: Boolean = true,
    /** The category is given: the button on a category card. */
    fixedTarget: Long? = null,
    /** Preselected, but can be changed. */
    suggested: Long? = null,
    period: BudgetPeriod = BudgetPeriod.ALL,
    /** Prefilled values (favourite, recurring date); null = empty. */
    draft: EntryDraft? = null,
    title: String? = null,
    /** Instead of adding the entry: hand the entered values back (e.g. confirm a recurring date). */
    onSubmit: ((EntryDraft) -> Unit)? = null,
    onSplit: (() -> Unit)? = null,
    onTransfer: (() -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val data by vm.data.collectAsState()
    val options = remember { spendOptions(vm) }
    val prefilled = (draft?.categoryId ?: suggested)?.takeIf { id -> data.category(id)?.isArchived == false }
    val form = remember { EntryForm(income, fixedTarget ?: prefilled ?: options.firstOrNull()?.id, draft) }
    var account by rememberEntryAccount(vm, draft?.accountId)
    val haptic = LocalHapticFeedback.current

    fun refuse() {
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        form.shakeTick++
    }

    fun save() {
        val target = form.target
        if (!form.income && (target == null || spendCheck(form, account, period, vm, data).status == 2)) return refuse()
        if (!form.amount.isPositive) { form.amountError = true; return }
        val type = if (form.income) TxnType.INCOME else TxnType.EXPENSE
        when {
            onSubmit != null -> onSubmit(
                (draft ?: EntryDraft()).copy(
                    type = type, amount = form.amount, categoryId = if (form.income) null else target, accountId = account, text = form.text, date = form.date,
                ).with(form.extras)
            )
            form.income -> vm.addIncome(form.text, form.amount, form.date, account, form.extras)
            else -> vm.addExpense(target!!, form.amount, form.text, form.date, account, form.extras)
        }
        onDismiss()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                title ?: when {
                    fixedTarget != null -> "${t(tr, "spend_from")}: ${catPath(data, fixedTarget, tr)}"
                    switchable -> t(tr, "add_entry")
                    else -> t(tr, if (form.income) "add_income" else "add_expense")
                },
                color = th.fg, fontWeight = FontWeight.Bold,
            )
        },
        text = {
            Column(Modifier.shakeOnTrigger(form.shakeTick).verticalScroll(rememberScrollState())) {
                EntryContent(
                    form, account, { account = it }, vm, data, options, lang, tr, th, sym, period,
                    switchable = switchable && fixedTarget == null, pickCategory = fixedTarget == null, focusAmount = draft?.amount == null,
                    onSplit = onSplit, onTransfer = onTransfer,
                )
            }
        },
        confirmButton = { TextButton(onClick = { save() }) { Text(t(tr, "ok"), color = th.accent, fontWeight = FontWeight.SemiBold) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(t(tr, "cancel"), color = th.fg.copy(alpha = 0.6f)) } },
        containerColor = th.cardBg, shape = RoundedCornerShape(24.dp),
    )
}

/** The inside of [EntryDialog]: the amount first, then where it goes, then the rest. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EntryContent(
    form: EntryForm, account: Long?, onAccount: (Long) -> Unit, vm: BudgetViewModel, data: BudgetData, options: List<Category>,
    lang: String, tr: Map<String, String>, th: AppThemeData, sym: String, period: BudgetPeriod = BudgetPeriod.ALL,
    switchable: Boolean = true, pickCategory: Boolean = true, focusAmount: Boolean = false,
    onSplit: (() -> Unit)? = null, onTransfer: (() -> Unit)? = null,
) {
    val check = remember(data, form.income, form.target, form.amountStr, form.date, account, period) { spendCheck(form, account, period, vm, data) }
    val status = if (form.income) 0 else check.status
    val focus = remember { FocusRequester() }
    if (focusAmount) LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (switchable) Box(Modifier.background(th.fg.copy(alpha = 0.06f), RoundedCornerShape(14.dp))) {
            SegmentedToggle(listOf(t(tr, "rec_type_expense"), t(tr, "rec_type_income")), if (form.income) 1 else 0, th) {
                form.income = it == 1
                form.amountError = false
            }
        }
        OutlinedTextField(
            value = form.amountStr, onValueChange = { form.amountStr = it; form.amountError = false },
            label = { Text(t(tr, "amount")) }, textStyle = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.SemiBold),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, colors = otfColors(th), shape = RoundedCornerShape(12.dp),
            isError = status == 2 || form.amountError, trailingIcon = { CurrencyTag(data.account(account)?.currency, th) },
            modifier = Modifier.fillMaxWidth().focusRequester(focus),
        )
        AmountError(form.amountError, tr)
        if (!form.income) {
            when (status) {
                2 -> Text(t(tr, "over_error"), fontSize = 11.sp, color = kBad)
                1 -> Text(t(tr, "over_warn"), fontSize = 11.sp, color = kWarn)
            }
            InMainLine(vm, account, form.amount, check.inMain, sym, tr, th)
            if (pickCategory) CategoryPicker(data, form.target, options, th, tr) { form.target = it ?: form.target }
            Text(
                "${t(tr, "remaining")}: ${check.remaining.shown(sym)}", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = spendStatusColor(status, th),
                modifier = Modifier.background(spendStatusColor(status, th).copy(alpha = 0.1f), RoundedCornerShape(8.dp)).padding(horizontal = 10.dp, vertical = 5.dp),
            )
        }
        AccountPicker(data, account, th, tr, onSelect = onAccount)
        OutlinedTextField(
            value = form.text, onValueChange = { form.text = it }, label = { Text(t(tr, if (form.income) "income_source" else "description")) },
            singleLine = true, colors = otfColors(th), shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth(),
        )
        DateField(form.date, t(tr, "date"), lang, th, tr) { form.date = it }
        EntryExtrasFields(form.extras, vm, lang, th, tr, favourite = {
            QuickTemplate(0, if (form.income) TxnType.INCOME else TxnType.EXPENSE, Money.parse(form.amountStr), if (form.income) null else form.target, account, form.text, form.extras.tags)
        }) { form.extras = it }
        if (onSplit != null || onTransfer != null) FlowRow {
            if (onSplit != null && !form.income) QuietLink(FlowiIcons.Split, t(tr, "split_expense"), th, onSplit)
            if (onTransfer != null) QuietLink(FlowiIcons.Swap, t(tr, "add_transfer"), th, onTransfer)
        }
    }
}

@Composable
private fun QuietLink(icon: ImageVector, label: String, th: AppThemeData, onClick: () -> Unit) = TextButton(onClick = onClick) {
    Icon(icon, null, tint = th.fg.copy(alpha = 0.6f), modifier = Modifier.padding(end = 6.dp).size(17.dp))
    Text(label, color = th.fg.copy(alpha = 0.7f), fontSize = 13.sp)
}
