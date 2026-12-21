@file:OptIn(ExperimentalMaterial3Api::class)

package app.flowi.ui.rates

import app.flowi.ui.icons.FlowiIcons
import app.flowi.ui.components.Text
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import app.flowi.ui.components.AlertDialog
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flowi.domain.currency.Currencies
import app.flowi.domain.currency.MoneyConverter
import app.flowi.domain.currency.formatRate
import app.flowi.domain.model.Money
import app.flowi.ui.components.shown
import app.flowi.ui.strings.t
import app.flowi.ui.theme.AppThemeData
import app.flowi.ui.theme.kBad
import app.flowi.ui.theme.kGood
import app.flowi.ui.theme.otfColors

/** The converter: any amount between two currencies, with cached or manual rates. */
@Composable
fun ConverterDialog(vm: RatesViewModel, th: AppThemeData, tr: Map<String, String>, onDismiss: () -> Unit) {
    val table by vm.table.collectAsState()
    val st by vm.settings.collectAsState()
    val refreshing by vm.refreshing.collectAsState()
    var from by remember { mutableStateOf(Currencies.codes.first { it != st.currency }) }
    var to by remember { mutableStateOf(st.currency) }
    var amountStr by remember { mutableStateOf("100") }
    val amount = Money.parse(amountStr)
    val converted = amount?.let { MoneyConverter(to, table).convert(it, from) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(t(tr, "converter"), color = th.fg, fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = amountStr, onValueChange = { amountStr = it }, label = { Text(t(tr, "amount")) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true, colors = otfColors(th), shape = RoundedCornerShape(12.dp),
                    isError = amountStr.isNotBlank() && amount == null,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    CurrencyDropdown(from, t(tr, "rate_from"), th, Modifier.weight(1f)) { from = it }
                    TextButton(onClick = { val f = from; from = to; to = f }) { Icon(FlowiIcons.Swap, t(tr, "rate_to"), tint = th.accent, modifier = Modifier.size(22.dp)) }
                    CurrencyDropdown(to, t(tr, "rate_to"), th, Modifier.weight(1f)) { to = it }
                }
                when {
                    amount == null -> {}
                    converted == null -> Text(t(tr, "rate_missing_long"), color = kBad, fontSize = 13.sp)
                    else -> {
                        Text(
                            "${amount.shown(Currencies.symbol(from))} ${if (converted.rate != null) "≈" else "="} ${converted.amount.shown(Currencies.symbol(to))}",
                            color = th.fg, fontWeight = FontWeight.Bold, fontSize = 18.sp
                        )
                        converted.rate?.let { q ->
                            Text(
                                "1 $from = ${formatRate(q.rate)} $to · " +
                                    (if (q.manual) t(tr, "rate_manual") + " · " else "") +
                                    t(tr, "rate_date").replace("{date}", formatRateDate(q.date, st.language)),
                                color = th.fg.copy(alpha = 0.55f), fontSize = 12.sp
                            )
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { vm.refresh() }, enabled = !refreshing) {
                        Text(t(tr, "rates_refresh"), color = th.accent)
                    }
                    if (refreshing) CircularProgressIndicator(Modifier.size(18.dp), color = th.accent, strokeWidth = 2.dp)
                }
                refreshText(vm.result.collectAsState().value, tr)?.let { (msg, ok) -> Text(msg, fontSize = 12.sp, color = if (ok) kGood else kBad) }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(t(tr, "ok"), color = th.accent, fontWeight = FontWeight.SemiBold) } },
        containerColor = th.cardBg, shape = RoundedCornerShape(24.dp)
    )
}
