@file:OptIn(ExperimentalMaterial3Api::class)

package app.flowi.ui.rates

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flowi.data.repository.RefreshResult
import app.flowi.domain.currency.Currencies
import app.flowi.domain.currency.FxTable
import app.flowi.domain.currency.MoneyConverter
import app.flowi.domain.currency.formatRate
import app.flowi.domain.currency.parseRate
import app.flowi.domain.model.Money
import app.flowi.ui.accounts.SmallIconButton
import app.flowi.ui.components.AccordionSection
import app.flowi.ui.components.shown
import app.flowi.ui.strings.t
import app.flowi.ui.theme.AppThemeData
import app.flowi.ui.theme.kBad
import app.flowi.ui.theme.kGood
import app.flowi.ui.theme.otfColors
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/** "20 Dec 2026, 14:05" in the app language. */
fun formatTime(ms: Long, language: String): String =
    DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
        .withLocale(Locale.forLanguageTag(language)).format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))

/** "20 Dec 2026" for a yyyy-MM-dd rate date. */
fun formatRateDate(date: String, language: String): String = runCatching {
    DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(Locale.forLanguageTag(language))
        .format(java.time.LocalDate.parse(date))
}.getOrDefault(date)

/** Currency dropdown: "EUR  €". */
@Composable
fun CurrencyDropdown(value: String, label: String, th: AppThemeData, modifier: Modifier = Modifier, onSelect: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        OutlinedTextField(
            value = "$value  ${Currencies.symbol(value)}", onValueChange = {}, readOnly = true, singleLine = true,
            label = { Text(label) }, colors = otfColors(th), shape = RoundedCornerShape(12.dp),
            trailingIcon = { Icon(Icons.Default.ArrowDropDown, null, tint = th.fg, modifier = Modifier.clickable(role = Role.Button, onClickLabel = label) { open = true }) },
            modifier = Modifier.fillMaxWidth()
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, modifier = Modifier.background(th.cardBg)) {
            Currencies.all.forEach { c ->
                DropdownMenuItem(text = { Text("${c.code}  ${c.symbol}", color = th.fg) }, onClick = { onSelect(c.code); open = false })
            }
        }
    }
}

@Composable
internal fun refreshText(r: RefreshResult?, tr: Map<String, String>): Pair<String, Boolean>? = when (r) {
    null -> null
    RefreshResult.Updated -> t(tr, "rates_refreshed") to true
    RefreshResult.TooSoon -> t(tr, "rates_too_soon") to true
    RefreshResult.NotNeeded -> t(tr, "rates_refreshed") to true
    is RefreshResult.Failed -> t(tr, "rates_failed").replace("{error}", r.error) to false
}

/** Settings → Exchange rates. */
@Composable
fun RatesSection(vm: RatesViewModel, th: AppThemeData, tr: Map<String, String>, onOpenConverter: (() -> Unit)? = null) {
    val table by vm.table.collectAsState()
    val updated by vm.lastUpdated.collectAsState()
    val st by vm.settings.collectAsState()
    val refreshing by vm.refreshing.collectAsState()
    val result by vm.result.collectAsState()
    var expanded by remember { mutableStateOf(false) }
    var setRate by remember { mutableStateOf(false) }

    AccordionSection(
        title = t(tr, "exchange_rates"),
        subtitle = updated?.let { t(tr, "rates_updated").replace("{date}", formatTime(it, st.language)) } ?: t(tr, "rates_never"),
        expanded = expanded, th = th, onToggle = { expanded = !expanded }
    ) {
        Text(t(tr, "rates_source"), fontSize = 12.sp, color = th.fg.copy(alpha = 0.5f), lineHeight = 16.sp)
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { vm.refresh() }, enabled = !refreshing) {
                Icon(Icons.Default.Refresh, null, tint = th.accent, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(t(tr, "rates_refresh"), color = th.accent, fontWeight = FontWeight.SemiBold)
            }
            if (refreshing) CircularProgressIndicator(Modifier.size(18.dp), color = th.accent, strokeWidth = 2.dp)
        }
        refreshText(result, tr)?.let { (msg, ok) -> Text(msg, fontSize = 12.sp, color = if (ok) kGood else kBad) }
        onOpenConverter?.let { open ->
            TextButton(onClick = open) { Text(t(tr, "converter"), color = th.accent, fontWeight = FontWeight.SemiBold) }
        }

        // Rates of the main currency, and the manual ones
        val main = st.currency
        Spacer(Modifier.height(4.dp))
        Currencies.codes.filter { it != main }.forEach { code ->
            val q = table.rate(code, main)
            Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("1 $code", color = th.fg, fontSize = 13.sp, modifier = Modifier.width(72.dp))
                Text(
                    q?.let { "= ${formatRate(it.rate)} $main" } ?: t(tr, "rate_missing"),
                    color = if (q == null) th.fg.copy(alpha = 0.4f) else th.fg, fontSize = 13.sp, modifier = Modifier.weight(1f)
                )
                q?.let {
                    Text(
                        (if (it.manual) t(tr, "rate_manual") + " · " else "") + formatRateDate(it.date, st.language),
                        color = th.fg.copy(alpha = 0.45f), fontSize = 11.sp
                    )
                }
            }
        }
        val manual = table.manualRates()
        if (manual.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Text(t(tr, "manual_rates"), fontSize = 12.sp, color = th.fg.copy(alpha = 0.6f))
            manual.forEach { r ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("1 ${r.base} = ${formatRate(r.rate)} ${r.quote}", color = th.fg, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    SmallIconButton(Icons.Default.Close, "${t(tr, "clear_manual_rate")}: ${r.base}/${r.quote}", th.fg.copy(alpha = 0.6f)) {
                        vm.clearManual(r.base, r.quote)
                    }
                }
            }
        }
        TextButton(onClick = { setRate = true }) { Text(t(tr, "set_manual_rate"), color = th.accent, fontWeight = FontWeight.SemiBold) }
    }
    if (setRate) ManualRateDialog(vm, table, st.currency, th, tr) { setRate = false }
}

/** Enter a rate by hand; it wins over downloaded rates for the pair until cleared. */
@Composable
fun ManualRateDialog(vm: RatesViewModel, table: FxTable, main: String, th: AppThemeData, tr: Map<String, String>, onDismiss: () -> Unit) {
    var base by remember { mutableStateOf(Currencies.codes.first { it != main }) }
    var quote by remember { mutableStateOf(main) }
    var rateStr by remember(base, quote) { mutableStateOf(table.rate(base, quote)?.let { formatRate(it.rate) } ?: "") }
    val parsed = parseRate(rateStr)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(t(tr, "set_manual_rate"), color = th.fg, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(t(tr, "manual_rate_hint"), fontSize = 12.sp, color = th.fg.copy(alpha = 0.55f))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CurrencyDropdown(base, t(tr, "rate_from"), th, Modifier.weight(1f)) { base = it }
                    CurrencyDropdown(quote, t(tr, "rate_to"), th, Modifier.weight(1f)) { quote = it }
                }
                OutlinedTextField(
                    value = rateStr, onValueChange = { rateStr = it },
                    label = { Text("1 $base = ? $quote") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true, colors = otfColors(th), shape = RoundedCornerShape(12.dp),
                    isError = rateStr.isNotBlank() && parsed == null
                )
            }
        },
        confirmButton = {
            TextButton(enabled = parsed != null && base != quote, onClick = {
                parsed?.let { vm.setManual(base, quote, it) }; onDismiss()
            }) { Text(t(tr, "ok"), color = th.accent, fontWeight = FontWeight.SemiBold) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(t(tr, "cancel"), color = th.fg.copy(alpha = 0.6f)) } },
        containerColor = th.cardBg, shape = RoundedCornerShape(24.dp)
    )
}
