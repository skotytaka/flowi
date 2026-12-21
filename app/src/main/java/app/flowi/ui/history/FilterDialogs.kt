package app.flowi.ui.history

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flowi.data.repository.SavedFilter
import app.flowi.domain.budget.normalizeDate
import app.flowi.domain.budget.todayIso
import app.flowi.domain.model.Money
import app.flowi.domain.search.TxnFilter
import app.flowi.ui.budget.BudgetViewModel
import app.flowi.ui.components.DateField
import app.flowi.ui.components.SegmentedToggle
import app.flowi.ui.entry.catPath
import app.flowi.ui.strings.t
import app.flowi.ui.tags.Pill
import app.flowi.ui.theme.AppThemeData
import app.flowi.ui.theme.kBad
import app.flowi.ui.theme.otfColors

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PillGroup(label: String, items: List<Pair<Long, String>>, chosen: Set<Long>, th: AppThemeData, onChange: (Set<Long>) -> Unit) {
    if (items.isEmpty()) return
    Text(label, fontSize = 12.sp, color = th.fg.copy(alpha = 0.6f))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        items.forEach { (id, text) -> Pill(text, id in chosen, th) { onChange(if (id in chosen) chosen - id else chosen + id) } }
    }
}

@Composable
private fun AmountBox(value: String, label: String, bad: Boolean, th: AppThemeData, modifier: Modifier, onChange: (String) -> Unit) =
    OutlinedTextField(
        value = value, onValueChange = onChange, label = { Text(label, fontSize = 12.sp) }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), isError = bad,
        colors = otfColors(th), shape = RoundedCornerShape(12.dp), modifier = modifier
    )

/** Amount, date, account, category and tag filters; also saves the filter under a name. */
@Composable
fun FilterDialog(vm: BudgetViewModel, lang: String, th: AppThemeData, tr: Map<String, String>, onDismiss: () -> Unit) {
    val data by vm.data.collectAsState()
    val start = remember { vm.historyFilter.value.existing(vm.data.value) }
    var min by remember { mutableStateOf(start.min?.toInputString() ?: "") }
    var max by remember { mutableStateOf(start.max?.toInputString() ?: "") }
    // 0 = any date, 1 = this budget month, 2 = range
    var dates by remember { mutableStateOf(when { start.thisMonth -> 1; start.from != null || start.to != null -> 2; else -> 0 }) }
    var from by remember { mutableStateOf(start.from ?: "") }
    var to by remember { mutableStateOf(start.to ?: "") }
    var accounts by remember { mutableStateOf(start.accounts) }
    var categories by remember { mutableStateOf(start.categories) }
    var tags by remember { mutableStateOf(start.tags) }
    var saving by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }

    val minM = Money.parse(min)
    val maxM = Money.parse(max)
    val badAmount = (min.isNotBlank() && minM == null) || (max.isNotBlank() && maxM == null) || (minM != null && maxM != null && minM > maxM)
    fun result(): TxnFilter {
        val a = normalizeDate(from) ?: todayIso()
        val b = normalizeDate(to) ?: todayIso()
        return start.copy(
            min = minM, max = maxM, thisMonth = dates == 1,
            from = if (dates == 2) minOf(a, b) else null, to = if (dates == 2) maxOf(a, b) else null,
            accounts = accounts, categories = categories, tags = tags,
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(t(tr, "filters"), color = th.fg, fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AmountBox(min, t(tr, "filter_min"), badAmount, th, Modifier.weight(1f)) { min = it }
                    AmountBox(max, t(tr, "filter_max"), badAmount, th, Modifier.weight(1f)) { max = it }
                }
                Text(t(tr, "date"), fontSize = 12.sp, color = th.fg.copy(alpha = 0.6f))
                SegmentedToggle(listOf(t(tr, "filter_any_date"), t(tr, "period_month"), t(tr, "filter_range")), dates, th) { dates = it }
                if (dates == 2) {
                    DateField(from, t(tr, "date_from"), lang, th, tr) { from = it }
                    DateField(to, t(tr, "date_to"), lang, th, tr) { to = it }
                }
                if (data.accounts.size > 1) PillGroup(t(tr, "accounts"), data.accounts.map { it.id to it.name }, accounts, th) { accounts = it }
                val used = remember(data) { data.expenses.mapNotNull { it.categoryId }.toSet() }
                val cats = data.spendable + listOfNotNull(data.unallocated) + data.categories.filter { it.isArchived && it.id in used }
                PillGroup(t(tr, "category"), cats.map { it.id to catPath(data, it.id, tr) }, categories, th) { categories = it }
                PillGroup(t(tr, "tags"), data.tags.map { it.id to "#${it.name}" }, tags, th) { tags = it }

                if (!saving) TextButton(onClick = { saving = true }, enabled = !badAmount) { Text(t(tr, "filter_save"), color = th.accent) }
                else {
                    OutlinedTextField(
                        value = name, onValueChange = { name = it }, label = { Text(t(tr, "filter_name")) }, singleLine = true,
                        colors = otfColors(th), shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()
                    )
                    Text(t(tr, "filter_save_hint"), fontSize = 11.sp, color = th.fg.copy(alpha = 0.5f), lineHeight = 15.sp)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (badAmount) return@TextButton
                val f = result()
                if (saving && name.isNotBlank()) vm.saveFilter(name, f)
                vm.historyFilter.value = f
                onDismiss()
            }) { Text(t(tr, "ok"), color = th.accent, fontWeight = FontWeight.SemiBold) }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { vm.historyFilter.value = TxnFilter(text = start.text, kind = start.kind); onDismiss() }) {
                    Text(t(tr, "filter_clear"), color = th.fg.copy(alpha = 0.7f))
                }
                TextButton(onClick = onDismiss) { Text(t(tr, "cancel"), color = th.fg.copy(alpha = 0.6f)) }
            }
        },
        containerColor = th.cardBg, shape = RoundedCornerShape(24.dp)
    )
}

/** Rename, reorder and delete saved filters. */
@Composable
fun SavedFiltersDialog(vm: BudgetViewModel, th: AppThemeData, tr: Map<String, String>, onDismiss: () -> Unit) {
    val saved by vm.savedFilters.collectAsState()
    var renaming by remember { mutableStateOf<SavedFilter?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(t(tr, "saved_filters"), color = th.fg, fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                saved.forEachIndexed { i, f ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { renaming = f }, modifier = Modifier.weight(1f)) {
                            Text(f.name, color = th.fg, modifier = Modifier.fillMaxWidth())
                        }
                        IconButton(onClick = { vm.moveFilter(f.id, -1) }, enabled = i > 0) {
                            Icon(Icons.Default.KeyboardArrowUp, t(tr, "move_up"), tint = th.fg.copy(alpha = if (i > 0) 0.7f else 0.2f))
                        }
                        IconButton(onClick = { vm.moveFilter(f.id, 1) }, enabled = i < saved.lastIndex) {
                            Icon(Icons.Default.KeyboardArrowDown, t(tr, "move_down"), tint = th.fg.copy(alpha = if (i < saved.lastIndex) 0.7f else 0.2f))
                        }
                        IconButton(onClick = { vm.deleteFilter(f.id) }) { Icon(Icons.Default.Delete, t(tr, "delete"), tint = kBad) }
                    }
                }
                if (saved.isEmpty()) Text(t(tr, "no_items"), color = th.fg.copy(alpha = 0.6f))
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(t(tr, "ok"), color = th.accent, fontWeight = FontWeight.SemiBold) } },
        containerColor = th.cardBg, shape = RoundedCornerShape(24.dp)
    )
    renaming?.let { f -> RenameFilterDialog(f, vm, th, tr) { renaming = null } }
}

@Composable
private fun RenameFilterDialog(f: SavedFilter, vm: BudgetViewModel, th: AppThemeData, tr: Map<String, String>, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(f.name) }
    var bad by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        text = {
            OutlinedTextField(
                value = name, onValueChange = { name = it; bad = false }, label = { Text(t(tr, "filter_name")) }, singleLine = true,
                isError = bad, supportingText = if (bad) ({ Text(t(tr, "name_taken_or_empty"), color = kBad) }) else null,
                colors = otfColors(th), shape = RoundedCornerShape(12.dp)
            )
        },
        confirmButton = {
            TextButton(onClick = { vm.renameFilter(f.id, name) { ok -> if (ok) onDismiss() else bad = true } }) {
                Text(t(tr, "ok"), color = th.accent, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(t(tr, "cancel"), color = th.fg.copy(alpha = 0.6f)) } },
        containerColor = th.cardBg, shape = RoundedCornerShape(24.dp)
    )
}
