@file:OptIn(ExperimentalMaterial3Api::class)

package app.flowi.ui.history

import app.flowi.ui.components.Text
import app.flowi.ui.components.shown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flowi.ui.icons.FlowiIcons
import app.flowi.ui.icons.picture
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import app.flowi.domain.model.Transfer
import app.flowi.domain.search.EntryKind
import app.flowi.domain.search.HistoryEntry
import app.flowi.domain.search.TxnFilter
import app.flowi.ui.tags.Pill
import app.flowi.ui.theme.otfColors
import app.flowi.domain.model.Txn
import app.flowi.ui.accounts.TransferDialog
import app.flowi.ui.accounts.amountText
import app.flowi.ui.accounts.flowArrow
import app.flowi.ui.accounts.inCurrency
import app.flowi.ui.budget.BudgetViewModel
import app.flowi.ui.components.EmptyState
import app.flowi.ui.components.HistoryRow
import app.flowi.ui.components.SegmentedToggle
import app.flowi.ui.dialogs.EditExpenseDialog
import app.flowi.ui.dialogs.EditIncomeDialog
import app.flowi.ui.entry.catPath
import app.flowi.ui.components.shownDate
import app.flowi.ui.strings.t
import app.flowi.ui.tags.tagText
import app.flowi.ui.theme.AppThemeData
import app.flowi.ui.theme.kBad
import app.flowi.ui.theme.kGood

private val kKinds = listOf(EntryKind.EXPENSE, EntryKind.INCOME, EntryKind.TRANSFER, null)

@Composable
fun HistoryScreen(vm: BudgetViewModel, lang: String, th: AppThemeData, tr: Map<String, String>, sym: String) {
    val ui by vm.history.collectAsState()
    val data = ui.data
    // the text field follows the typing at once, the list a moment later
    val filter by vm.historyFilter.collectAsState()
    val saved by vm.savedFilters.collectAsState()
    var chip      by remember { mutableStateOf<String?>(null) }   // quick chip: category, source or account
    var editExp   by remember { mutableStateOf<Txn?>(null) }
    var editInc   by remember { mutableStateOf<Txn?>(null) }
    var editTr    by remember { mutableStateOf<Transfer?>(null) }
    var filtering by remember { mutableStateOf(false) }
    var managing  by remember { mutableStateOf(false) }
    val multiAccount = data.accounts.size > 1
    fun accountCur(t: Txn) = data.account(t.accountId)?.currency ?: ""
    fun accountPrefix(t: Txn) = if (multiAccount) (data.account(t.accountId)?.name ?: "?") + " · " else ""
    fun tagSuffix(t: Txn) = tagText(t.tags, data.tags).let { if (it.isEmpty()) "" else " · $it" }
    fun placeSuffix(t: Txn) = if (t.place.isBlank()) "" else " · ${t.place}"
    fun noteSuffix(t: Txn) = if (t.note.isBlank()) "" else " · ${t.note.replace('\n', ' ')}"
    fun accName(id: Long) = data.account(id)?.name ?: "?"

    LaunchedEffect(filter.kind) { chip = null }

    // Quick chips by shown name, as in 0.9.7 (an archived category and a new
    // one with the same name are one chip)
    fun chipKeys(e: HistoryEntry): List<String> = when (e) {
        is HistoryEntry.Entry -> listOf(if (e.txn.isIncome) e.txn.source else catPath(data, e.txn.categoryId, tr))
        is HistoryEntry.Move -> listOf(accName(e.transfer.fromAccountId), accName(e.transfer.toAccountId))
    }
    val chips = remember(ui, tr) { if (ui.filter.kind == null) emptyList() else ui.rows.flatMap { chipKeys(it) }.distinct() }
    val activeChip = chip?.takeIf { it in chips }
    val rows = remember(ui, activeChip, tr) { if (activeChip == null) ui.rows else ui.rows.filter { activeChip in chipKeys(it) } }
    val searching = filter.text.isNotBlank() || filter.hasDetails

    Column(Modifier.fillMaxSize().padding(horizontal = 14.dp)) {
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = filter.text, onValueChange = { vm.historyFilter.value = filter.copy(text = it) },
                placeholder = { Text(t(tr, "search_hint"), color = th.fg.copy(alpha = 0.45f), fontSize = 14.sp, maxLines = 1) },
                leadingIcon = { Icon(FlowiIcons.Search, null, tint = th.fg.copy(alpha = 0.5f)) },
                trailingIcon = if (filter.text.isNotEmpty()) ({
                    IconButton(onClick = { vm.historyFilter.value = filter.copy(text = "") }) {
                        Icon(FlowiIcons.Close, t(tr, "filter_clear"), tint = th.fg.copy(alpha = 0.6f))
                    }
                }) else null,
                singleLine = true, colors = otfColors(th), shape = RoundedCornerShape(14.dp),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), modifier = Modifier.weight(1f)
            )
            Pill(t(tr, "filters"), filter.hasDetails, th) { filtering = true }
        }
        Spacer(Modifier.height(8.dp))
        SegmentedToggle(
            options       = listOf(t(tr,"expenses_lbl"), t(tr,"income_lbl"), t(tr,"transfers_lbl"), t(tr,"filter_all_kinds")),
            selectedIndex = kKinds.indexOf(filter.kind),
            th            = th
        ) { vm.historyFilter.value = filter.copy(kind = kKinds[it]) }

        if (saved.isNotEmpty()) {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                saved.forEach { f ->
                    val on = filter == f.filter
                    Pill(f.name, on, th, FlowiIcons.Star) { vm.historyFilter.value = if (on) TxnFilter(kind = filter.kind) else f.filter }
                }
                Pill(t(tr, "edit"), false, th) { managing = true }
            }
        }
        if (chips.size > 1) {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                QuickChip(t(tr, "all_sources"), activeChip == null, th) { chip = null }
                chips.forEach { key -> QuickChip(key, activeChip == key, th) { chip = if (activeChip == key) null else key } }
            }
        }
        // What the filtered list adds up to, in the main currency
        if (searching || activeChip != null) {
            val totals = remember(rows, ui) { if (activeChip == null) ui.totals else vm.totalsOf(rows) }
            val parts = listOfNotNull(
                t(tr, "entries_n").replace("{n}", "${totals.count}"),
                if (totals.expenses.isPositive) "−${totals.expenses.shown(sym)}" else null,
                if (totals.incomes.isPositive) "+${totals.incomes.shown(sym)}" else null,
                if (totals.unconverted > 0) t(tr, "filter_unconverted").replace("{n}", "${totals.unconverted}") else null,
            )
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(parts.joinToString(" · "), color = th.fg.copy(alpha = 0.75f), fontSize = 13.sp, modifier = Modifier.weight(1f))
                TextButton(onClick = { chip = null; vm.historyFilter.value = TxnFilter(kind = filter.kind) }) {
                    Text(t(tr, "filter_clear"), color = th.accent, fontSize = 13.sp)
                }
            }
        }

        if (rows.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                EmptyState(t(tr, if (searching) "nothing_found" else "no_items"), th)
            }
        } else {
            LazyColumn(
                Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding      = PaddingValues(top = 10.dp, bottom = 96.dp)
            ) {
                items(rows, key = { (if (it is HistoryEntry.Entry) "e" else "t") + it.id }) { row ->
                    when (row) {
                        is HistoryEntry.Entry -> {
                            val x = row.txn
                            HistoryRow(
                                title       = if (x.isIncome) x.source else catPath(data, x.categoryId, tr),
                                icon        = if (x.isIncome) FlowiIcons.Income else data.category(x.categoryId)?.picture ?: FlowiIcons.Tag,
                                split       = x.splitGroup.isNotBlank(),
                                subtitle    = accountPrefix(x) +
                                              (if (x.isIncome) "" else "${x.description.ifBlank { "—" }} · ") + shownDate(x.date) +
                                              tagSuffix(x) + placeSuffix(x) + noteSuffix(x),
                                amountText  = x.amount.inCurrency(accountCur(x), if (x.isIncome) "+" else "−"),
                                amountColor = if (x.isIncome) kGood else kBad,
                                th          = th,
                                tr          = tr,
                                onEdit      = { if (x.isIncome) editInc = x else editExp = x },
                                onDelete    = { vm.deleteTxn(x.id) },   // undo from the snackbar
                                modifier    = Modifier.animateItem()
                            )
                        }
                        is HistoryEntry.Move -> {
                            val trf = row.transfer
                            HistoryRow(
                                icon        = FlowiIcons.Swap,
                                title       = "${accName(trf.fromAccountId)} ${flowArrow()} ${accName(trf.toAccountId)}",
                                subtitle    = "${trf.note.ifBlank { "—" }} · ${shownDate(trf.date)}",
                                amountText  = trf.amountText(
                                    data.account(trf.fromAccountId)?.currency ?: "", data.account(trf.toAccountId)?.currency ?: ""
                                ),
                                amountColor = th.fg,
                                th          = th,
                                tr          = tr,
                                onEdit      = { editTr = trf },
                                onDelete    = { vm.deleteTransfer(trf.id) },
                                modifier    = Modifier.animateItem()
                            )
                        }
                    }
                }
            }
        }
    }

    // ── Dialogs ──
    if (filtering) FilterDialog(vm, lang, th, tr) { filtering = false }
    if (managing) SavedFiltersDialog(vm, th, tr) { managing = false }
    editExp?.let { e -> EditExpenseDialog(e, vm, lang, tr, th, sym) { editExp = null } }
    editInc?.let { e -> EditIncomeDialog(e, vm, lang, tr, th) { editInc = null } }
    editTr?.let { e -> TransferDialog(e, vm, lang, th, tr) { editTr = null } }
}

@Composable
private fun QuickChip(text: String, selected: Boolean, th: AppThemeData, onClick: () -> Unit) = FilterChip(
    selected = selected, onClick = onClick, label = { Text(text, fontSize = 12.sp) },
    colors = FilterChipDefaults.filterChipColors(
        selectedContainerColor = th.accent, selectedLabelColor = th.bg, labelColor = th.fg.copy(alpha = 0.55f)
    ),
    shape = RoundedCornerShape(50)
)
