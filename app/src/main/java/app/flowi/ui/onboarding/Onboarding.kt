package app.flowi.ui.onboarding

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.OutlinedTextField
import app.flowi.ui.components.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flowi.data.repository.FirstSteps
import app.flowi.data.repository.StarterCategory
import app.flowi.domain.currency.Currencies
import app.flowi.domain.model.AppSettings
import app.flowi.domain.model.CategoryKind
import app.flowi.domain.model.Money
import app.flowi.ui.components.SquareOptionRow
import app.flowi.ui.rates.CurrencyDropdown
import app.flowi.ui.strings.kLanguageNames
import app.flowi.ui.strings.t
import app.flowi.ui.theme.AppThemeData
import app.flowi.ui.theme.kThemes
import app.flowi.ui.theme.otfColors

/** Suggested categories: text key, percent of the income, kind. Together 90 %, so some money stays free. */
private val STARTERS = listOf(
    Triple("start_cat_home", 30, CategoryKind.SPENDING),
    Triple("start_cat_food", 25, CategoryKind.SPENDING),
    Triple("start_cat_transport", 10, CategoryKind.SPENDING),
    Triple("start_cat_health", 5, CategoryKind.SPENDING),
    Triple("start_cat_fun", 10, CategoryKind.SPENDING),
    Triple("start_cat_savings", 10, CategoryKind.SAVING),
)

const val ONBOARDING_PAGES = 4

/**
 * Shown once, on a fresh install without any data. Every page can be skipped;
 * nothing is written before the last button except language and theme.
 */
@Composable
fun Onboarding(
    settings: AppSettings, accountName: String, th: AppThemeData, tr: Map<String, String>,
    onLanguage: (String) -> Unit, onTheme: (String) -> Unit,
    /** null = skipped; true = go on to Settings, to import a backup. */
    onFinish: (FirstSteps?, Boolean) -> Unit,
) {
    var page by rememberSaveable { mutableIntStateOf(0) }
    var currency by rememberSaveable { mutableStateOf(settings.currency) }
    var name by rememberSaveable(accountName) { mutableStateOf(accountName) }
    var balance by rememberSaveable { mutableStateOf("") }
    var chosen by rememberSaveable { mutableStateOf(STARTERS.map { it.first }) }
    val amount = if (balance.isBlank()) Money.ZERO else Money.parse(balance)
    BackHandler(page > 0) { page-- }
    val valid = page != 1 || (name.isNotBlank() && amount != null)

    Column(Modifier.fillMaxSize().background(th.bg).safeDrawingPadding().imePadding().padding(horizontal = 20.dp)) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(top = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(t(tr, "start_title_$page"), color = th.fg, fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() })
            Text(t(tr, "start_text_$page"), color = th.fg.copy(alpha = 0.7f), fontSize = 14.sp, lineHeight = 20.sp)
            when (page) {
                0 -> {
                    kLanguageNames.forEach { (code, label) -> SquareOptionRow(label, settings.language == code, th) { onLanguage(code) } }
                    Text(t(tr, "theme"), color = th.fg, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    kThemes.keys.forEach { k -> SquareOptionRow(t(tr, "theme_$k", k), settings.theme == k, th) { onTheme(k) } }
                    TextButton(onClick = { onFinish(null, true) }) { Text(t(tr, "start_have_backup"), color = th.accent) }
                }
                1 -> {
                    CurrencyDropdown(currency, t(tr, "main_currency"), th, Modifier.fillMaxWidth()) { currency = it }
                    OutlinedTextField(name, { name = it }, label = { Text(t(tr, "account_name")) }, singleLine = true, isError = name.isBlank(),
                        colors = otfColors(th), shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(balance, { balance = it }, label = { Text(t(tr, "starting_balance")) }, singleLine = true, isError = amount == null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), trailingIcon = { Text(Currencies.symbol(currency), color = th.accent) },
                        colors = otfColors(th), shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth())
                    Text(t(tr, "starting_balance_hint"), color = th.fg.copy(alpha = 0.6f), fontSize = 12.sp, lineHeight = 16.sp)
                }
                2 -> STARTERS.forEach { (key, percent, _) ->
                    val on = key in chosen
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(on, role = Role.Checkbox) { chosen = if (it) chosen + key else chosen - key },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(on, null, colors = CheckboxDefaults.colors(checkedColor = th.accent, checkmarkColor = th.bg, uncheckedColor = th.fg.copy(alpha = 0.6f)))
                        Text(t(tr, key), color = th.fg, fontSize = 15.sp, modifier = Modifier.weight(1f).padding(horizontal = 10.dp))
                        Text("$percent%", color = th.accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                else -> listOf("start_tip_add", "start_tip_lock", "start_tip_backup").forEach { k ->
                    Box(Modifier.fillMaxWidth().background(th.cardBg, RoundedCornerShape(16.dp)).padding(14.dp)) {
                        Text(t(tr, k), color = th.fg, fontSize = 14.sp, lineHeight = 20.sp)
                    }
                }
            }
        }
        Text("\u2066${page + 1} / $ONBOARDING_PAGES\u2069", color = th.fg.copy(alpha = 0.6f), fontSize = 12.sp, modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 8.dp))
        Row(Modifier.fillMaxWidth().padding(vertical = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { if (page == 0) onFinish(null, false) else page-- }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                Text(t(tr, if (page == 0) "start_skip" else "start_back"), color = th.fg.copy(alpha = 0.7f))
            }
            Button(
                enabled = valid,
                onClick = {
                    if (page < ONBOARDING_PAGES - 1) page++
                    else onFinish(
                        FirstSteps(currency, name.trim(), amount ?: Money.ZERO,
                            STARTERS.filter { it.first in chosen }.map { (key, percent, kind) -> StarterCategory(t(tr, key), percent * 100, kind) }), false,
                    )
                },
                modifier = Modifier.weight(1f).heightIn(min = 48.dp), shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = th.accent, contentColor = th.bg, disabledContainerColor = th.fg.copy(alpha = 0.1f), disabledContentColor = th.fg.copy(alpha = 0.4f)),
            ) { Text(t(tr, if (page < ONBOARDING_PAGES - 1) "next" else "start_done"), fontWeight = FontWeight.SemiBold) }
        }
    }
}
