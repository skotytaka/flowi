@file:OptIn(ExperimentalMaterial3Api::class)

package app.flowi.ui.accounts

import app.flowi.ui.components.Text
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import app.flowi.ui.components.AlertDialog
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flowi.data.repository.TransferInput
import app.flowi.data.repository.TransferRepository
import app.flowi.domain.budget.normalizeDate
import app.flowi.domain.currency.Currencies
import app.flowi.domain.currency.formatRate
import app.flowi.domain.model.Money
import app.flowi.domain.model.Transfer
import app.flowi.ui.budget.BudgetViewModel
import app.flowi.ui.components.DateField
import app.flowi.ui.dialogs.CurrencyTag
import app.flowi.ui.rates.formatRateDate
import app.flowi.ui.strings.t
import app.flowi.ui.theme.AppThemeData
import app.flowi.ui.theme.kBad
import app.flowi.ui.theme.otfColors

/**
 * Move money between two accounts, or edit [existing]. With different
 * currencies both amounts are kept; the second one is prefilled from the
 * cached rate and either can be changed.
 */
@Composable
fun TransferDialog(
    existing: Transfer?,
    vm: BudgetViewModel,
    lang: String,
    th: AppThemeData,
    tr: Map<String, String>,
    onDismiss: () -> Unit,
) {
    val data by vm.data.collectAsState()
    val home by vm.home.collectAsState()
    val last by rememberEntryAccount(vm)
    var from by remember { mutableStateOf(existing?.fromAccountId) }
    var to by remember { mutableStateOf(existing?.toAccountId) }
    // defaults once the last used account is known: from it, to the next one
    LaunchedEffect(last, data.activeAccounts) {
        if (existing == null && from == null && last != null) from = last
        if (existing == null && to == null && from != null) to = data.activeAccounts.firstOrNull { it.id != from }?.id
    }
    var fromStr by remember { mutableStateOf(existing?.fromAmount?.toInputString() ?: "") }
    var toStr by remember { mutableStateOf(existing?.toAmount?.toInputString() ?: "") }
    var toEdited by remember { mutableStateOf(existing != null) }
    var date by remember { mutableStateOf(existing?.date ?: "") }
    var note by remember { mutableStateOf(existing?.note ?: "") }
    var error by remember { mutableStateOf<String?>(null) }

    val fromAcc = data.account(from)
    val toAcc = data.account(to)
    val same = fromAcc != null && toAcc != null && fromAcc.currency == toAcc.currency
    val fromAmt = Money.parse(fromStr)
    val rateDay = normalizeDate(date)
    val quote = if (fromAcc != null && toAcc != null && !same)
        home.converter.table.rate(fromAcc.currency, toAcc.currency, rateDay) else null

    // prefill the second amount from the rate until the user types it
    LaunchedEffect(fromStr, from, to, quote, same) {
        if (same || toEdited || fromAcc == null || toAcc == null) return@LaunchedEffect
        toStr = if (fromAmt != null && quote != null)
            home.converter.convert(fromAmt, fromAcc.currency, rateDay, target = toAcc.currency)?.amount?.toInputString() ?: ""
        else ""
    }
    val toAmt = if (same) fromAmt else Money.parse(toStr)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(t(tr, if (existing == null) "add_transfer" else "edit_transfer"), color = th.fg, fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(t(tr, "transfer_hint"), fontSize = 11.sp, color = th.fg.copy(alpha = 0.5f))
                val extra = listOfNotNull(existing?.let { data.account(it.fromAccountId) }, existing?.let { data.account(it.toAccountId) })
                AccountPicker(data, from, th, tr, label = t(tr, "transfer_from"), extra = extra.firstOrNull(), hideIfSingle = false) {
                    from = it; error = null; if (!toEdited) toStr = ""
                }
                OutlinedTextField(
                    value = fromStr, onValueChange = { fromStr = it; error = null },
                    label = { Text(t(tr, if (same) "amount" else "amount_sent")) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true, colors = otfColors(th), shape = RoundedCornerShape(12.dp),
                    trailingIcon = { CurrencyTag(fromAcc?.currency, th) },
                    isError = fromStr.isNotBlank() && (fromAmt == null || !fromAmt.isPositive),
                    modifier = Modifier.fillMaxWidth()
                )
                AccountPicker(data, to, th, tr, label = t(tr, "transfer_to"), extra = extra.lastOrNull(), hideIfSingle = false) {
                    to = it; error = null; if (!toEdited) toStr = ""
                }
                if (!same && toAcc != null) {
                    OutlinedTextField(
                        value = toStr, onValueChange = { toStr = it; toEdited = it.isNotBlank(); error = null },
                        label = { Text(t(tr, "amount_received")) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true, colors = otfColors(th), shape = RoundedCornerShape(12.dp),
                        trailingIcon = { CurrencyTag(toAcc.currency, th) },
                        isError = toStr.isNotBlank() && (toAmt == null || !toAmt.isPositive),
                        modifier = Modifier.fillMaxWidth()
                    )
                    val info = when {
                        fromAcc != null && fromAmt != null && toAmt != null && fromAmt.isPositive && toAmt.isPositive && toEdited ->
                            "1 ${fromAcc.currency} = ${formatRate(TransferRepository.effectiveRate(fromAmt, toAmt))} ${toAcc.currency}"
                        fromAcc != null && quote != null ->
                            "1 ${fromAcc.currency} = ${formatRate(quote.rate)} ${toAcc.currency} · " +
                                (if (quote.manual) t(tr, "rate_manual") + " · " else "") +
                                t(tr, "rate_date").replace("{date}", formatRateDate(quote.date, lang))
                        else -> t(tr, "transfer_no_rate")
                    }
                    Text(info, fontSize = 11.sp, color = th.fg.copy(alpha = 0.55f))
                }
                DateField(value = date, label = t(tr, "date"), langCode = lang, th = th, tr = tr) { date = it }
                OutlinedTextField(
                    value = note, onValueChange = { note = it }, label = { Text(t(tr, "note")) },
                    singleLine = true, colors = otfColors(th), shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                error?.let { Text(it, color = kBad, fontSize = 12.sp) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val f = from; val tt = to
                if (f == null || tt == null || f == tt) { error = t(tr, "transfer_same_account"); return@TextButton }
                if (fromAmt == null || !fromAmt.isPositive || toAmt == null || !toAmt.isPositive) { error = t(tr, "transfer_invalid"); return@TextButton }
                val input = TransferInput(f, tt, fromAmt, toAmt, date, note)
                val done: (Boolean) -> Unit = { ok -> if (ok) onDismiss() else error = t(tr, "transfer_invalid") }
                if (existing == null) vm.addTransfer(input, done) else vm.updateTransfer(existing.id, input, done)
            }) { Text(t(tr, "ok"), color = th.accent, fontWeight = FontWeight.SemiBold) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(t(tr, "cancel"), color = th.fg.copy(alpha = 0.6f)) } },
        containerColor = th.cardBg, shape = RoundedCornerShape(24.dp)
    )
}

/** The arrow from the first to the second item, in reading direction. */
@Composable
fun flowArrow(): String = if (LocalLayoutDirection.current == LayoutDirection.Rtl) "←" else "→"

/** "100.00 $ → 93.38 €" (one amount when the currencies match). */
@Composable
fun Transfer.amountText(fromCurrency: String, toCurrency: String): String =
    if (fromCurrency == toCurrency) fromAmount.inCurrency(fromCurrency)
    else "${fromAmount.inCurrency(fromCurrency)} ${flowArrow()} ${toAmount.inCurrency(toCurrency)}"
