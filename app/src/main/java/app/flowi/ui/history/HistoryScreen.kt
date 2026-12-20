@file:OptIn(ExperimentalMaterial3Api::class)

package app.flowi.ui.history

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
import app.flowi.domain.model.Txn
import app.flowi.ui.budget.BudgetViewModel
import app.flowi.ui.components.EmptyState
import app.flowi.ui.components.HistoryRow
import app.flowi.ui.components.SegmentedToggle
import app.flowi.ui.dialogs.ConfirmDialog
import app.flowi.ui.dialogs.EditExpenseDialog
import app.flowi.ui.dialogs.EditIncomeDialog
import app.flowi.ui.dialogs.catDisplay
import app.flowi.ui.strings.t
import app.flowi.ui.theme.AppThemeData
import app.flowi.ui.theme.kBad
import app.flowi.ui.theme.kGood

@Composable
fun HistoryScreen(vm: BudgetViewModel, lang: String, th: AppThemeData, tr: Map<String, String>, sym: String) {
    val data by vm.data.collectAsState()
    var seg       by remember { mutableIntStateOf(0) }   // 0 = expenses, 1 = income
    var filterKey by remember { mutableStateOf<String?>(null) }
    var editExp   by remember { mutableStateOf<Txn?>(null) }
    var delExp    by remember { mutableStateOf<Txn?>(null) }
    var editInc   by remember { mutableStateOf<Txn?>(null) }
    var delInc    by remember { mutableStateOf<Txn?>(null) }

    LaunchedEffect(seg) { filterKey = null }

    // Newest first: date descending, same-date entries by entry order descending
    val newestFirst = compareByDescending<Txn> { it.date }.thenByDescending { it.seq }.thenByDescending { it.id }
    val sortedExp = remember(data) { data.expenses.sortedWith(newestFirst) }
    val sortedInc = remember(data) { data.incomes.sortedWith(newestFirst) }
    // Filter chips by shown name, as in 0.9.7 (an archived category and a new
    // one with the same name are one chip)
    fun expName(e: Txn) = catDisplay(data.category(e.categoryId), tr)
    val expCats = remember(data, tr) { data.expenses.map { expName(it) }.distinct() }
    val incSrcs = remember(data) { data.incomes.map { it.source }.distinct() }

    Column(Modifier.fillMaxSize().padding(horizontal = 14.dp)) {
        Spacer(Modifier.height(6.dp))
        SegmentedToggle(
            options       = listOf(t(tr,"expenses_lbl"), t(tr,"income_lbl")),
            selectedIndex = seg,
            th            = th
        ) { seg = it }

        // Filter chips (only shown when there is something to filter)
        val filterKeys = if (seg == 0) expCats else incSrcs
        if (filterKeys.size > 1) {
            Row(
                Modifier
                    .horizontalScroll(rememberScrollState())
                    .padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FilterChip(
                    selected = filterKey == null,
                    onClick  = { filterKey = null },
                    label    = { Text(t(tr,"all_sources"), fontSize = 12.sp) },
                    colors   = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = th.accent,
                        selectedLabelColor     = th.bg,
                        labelColor             = th.fg.copy(alpha = 0.55f)
                    ),
                    shape = RoundedCornerShape(50)
                )
                filterKeys.forEach { key ->
                    FilterChip(
                        selected = filterKey == key,
                        onClick  = { filterKey = if (filterKey == key) null else key },
                        label    = { Text(key, fontSize = 12.sp) },
                        colors   = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = th.accent,
                            selectedLabelColor     = th.bg,
                            labelColor             = th.fg.copy(alpha = 0.55f)
                        ),
                        shape = RoundedCornerShape(50)
                    )
                }
            }
        }

        val shownExp = if (filterKey == null) sortedExp else sortedExp.filter { expName(it) == filterKey }
        val shownInc = if (filterKey == null) sortedInc else sortedInc.filter { it.source == filterKey }
        val isEmpty  = if (seg == 0) shownExp.isEmpty() else shownInc.isEmpty()

        if (isEmpty) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                EmptyState(t(tr,"no_items"), th)
            }
        } else {
            LazyColumn(
                Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding      = PaddingValues(top = 10.dp, bottom = 96.dp)
            ) {
                if (seg == 0) {
                    items(shownExp, key = { "e${it.id}" }) { exp ->
                        HistoryRow(
                            title       = expName(exp),
                            // v0.9.3: parts of a split expense are marked with ⇄
                            subtitle    = (if (exp.splitGroup.isNotBlank()) "⇄ " else "") +
                                          "${exp.description.ifBlank { "—" }} · ${exp.date}",
                            amountText  = "−${exp.amount.format()} $sym",
                            amountColor = kBad,
                            th          = th,
                            onEdit      = { editExp = exp },
                            onDelete    = { delExp  = exp },
                            modifier    = Modifier.animateItem()
                        )
                    }
                } else {
                    items(shownInc, key = { "i${it.id}" }) { inc ->
                        HistoryRow(
                            title       = inc.source,
                            subtitle    = inc.date,
                            amountText  = "+${inc.amount.format()} $sym",
                            amountColor = kGood,
                            th          = th,
                            onEdit      = { editInc = inc },
                            onDelete    = { delInc  = inc },
                            modifier    = Modifier.animateItem()
                        )
                    }
                }
            }
        }
    }

    // ── Dialogs ──
    editExp?.let { e -> EditExpenseDialog(e, vm, lang, tr, th, sym) { editExp = null } }
    delExp?.let { e ->
        ConfirmDialog(t(tr,"confirm_delete_expense"), tr, th) { ok ->
            if (ok) vm.deleteTxn(e.id)
            delExp = null
        }
    }
    editInc?.let { e -> EditIncomeDialog(e, vm, lang, tr, th) { editInc = null } }
    delInc?.let { e ->
        ConfirmDialog(t(tr,"confirm_delete_income"), tr, th) { ok ->
            if (ok) vm.deleteTxn(e.id)
            delInc = null
        }
    }
}
