package app.flowi.ui.favourites

import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import app.flowi.domain.model.BudgetData
import app.flowi.domain.model.Money
import app.flowi.domain.model.QuickTemplate
import app.flowi.domain.model.TxnType
import app.flowi.ui.accounts.AccountPicker
import app.flowi.ui.accounts.inCurrency
import app.flowi.ui.accounts.rememberEntryAccount
import app.flowi.ui.budget.BudgetViewModel
import app.flowi.ui.components.DragDropState
import app.flowi.ui.components.SegmentedToggle
import app.flowi.ui.components.kCatKeyPrefix
import app.flowi.ui.dialogs.CurrencyTag
import app.flowi.ui.dialogs.IncomeDialog
import app.flowi.ui.dialogs.SpendDialog
import app.flowi.ui.entry.CategoryPicker
import app.flowi.ui.entry.catPath
import app.flowi.ui.strings.t
import app.flowi.ui.tags.Pill
import app.flowi.ui.tags.TagPicker
import app.flowi.ui.theme.AppThemeData
import app.flowi.ui.theme.kBad
import app.flowi.ui.theme.otfColors
import kotlinx.coroutines.delay

/** "Coffee" — the text, or the category when there is none. */
fun QuickTemplate.title(data: BudgetData, tr: Map<String, String>): String =
    text.ifBlank { if (type == TxnType.INCOME) t(tr, "rec_type_income") else if (categoryId != null) catPath(data, categoryId, tr) else t(tr, "rec_type_expense") }

/** Home: one-tap entries. Without an amount (or when the budget does not allow it) the filled-in dialog opens. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FavouritesRow(vm: BudgetViewModel, language: String, th: AppThemeData, tr: Map<String, String>, sym: String) {
    val favourites by vm.favourites.collectAsState()
    val data by vm.data.collectAsState()
    val last by vm.quickAccount.collectAsState()
    val main = vm.converter.collectAsState().value.main
    var open by remember { mutableStateOf<QuickTemplate?>(null) }
    var creating by remember { mutableStateOf(false) }
    var managing by remember { mutableStateOf(false) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        favourites.forEach { f ->
            val amount = f.amount?.let { " " + (if (f.type == TxnType.INCOME) "+" else "") + it.inCurrency(data.account(f.accountId ?: last)?.currency ?: main) } ?: ""
            Pill("★ " + f.title(data, tr) + amount, false, th) { vm.quickAdd(f) { open = f } }
        }
        Pill(if (favourites.isEmpty()) "★ " + t(tr, "favourite_add") else "+", false, th) { creating = true }
        if (favourites.isNotEmpty()) Pill(t(tr, "edit"), false, th) { managing = true }
    }
    if (creating) FavouriteDialog(null, vm, th, tr) { creating = false }
    if (managing) ManageFavouritesDialog(vm, th, tr) { managing = false }
    open?.let { f ->
        val title = f.title(data, tr)
        if (f.type == TxnType.INCOME) IncomeDialog(vm, language, tr, th, draft = f.toDraft(), title = title) { open = null }
        else SpendDialog(null, vm, language, tr, th, sym, draft = f.toDraft(), title = title) { open = null }
    }
}

/** Long-press and drag to reorder; edit or delete (with undo). */
@Composable
private fun ManageFavouritesDialog(vm: BudgetViewModel, th: AppThemeData, tr: Map<String, String>, onDismiss: () -> Unit) {
    val favourites by vm.favourites.collectAsState()
    val data by vm.data.collectAsState()
    var editing by remember { mutableStateOf<QuickTemplate?>(null) }
    val order = remember { mutableStateListOf<Long>() }
    var dragging by remember { mutableStateOf(false) }
    LaunchedEffect(favourites, dragging) { if (!dragging) { order.clear(); order.addAll(favourites.map { it.id }) } }
    val listState = rememberLazyListState()
    val haptic = LocalHapticFeedback.current
    fun move(from: Long, to: Long) {
        val f = order.indexOf(from)
        val t = order.indexOf(to)
        if (f >= 0 && t >= 0) order.add(t, order.removeAt(f))
    }
    val drag = remember {
        DragDropState(listState, isDraggableKey = { it is String && it.startsWith(kCatKeyPrefix) }, onMove = { a, b -> move(a.toLong(), b.toLong()) })
    }
    fun endDrag() {
        drag.onDragStop()
        if (dragging) { vm.setFavouriteOrder(order.toList()); dragging = false }
    }
    fun step(id: Long, delta: Int): Boolean {
        val i = order.indexOf(id)
        if (i < 0 || i + delta !in order.indices) return false
        order.add(i + delta, order.removeAt(i))
        vm.setFavouriteOrder(order.toList())
        return true
    }
    LaunchedEffect(drag.draggingKey) {
        while (drag.draggingKey != null) {
            if (drag.scrollSpeed != 0f) listState.scrollBy(drag.scrollSpeed)
            delay(12)
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(t(tr, "favourites"), color = th.fg, fontWeight = FontWeight.Bold) },
        text = {
            Column {
                Text(t(tr, "favourites_hint"), fontSize = 12.sp, color = th.fg.copy(alpha = 0.55f), lineHeight = 16.sp)
                LazyColumn(Modifier.heightIn(max = 420.dp), state = listState) {
                    items(order.toList(), key = { kCatKeyPrefix + it }) { id ->
                        val f = favourites.firstOrNull { it.id == id } ?: return@items
                        val on = drag.draggingKey == kCatKeyPrefix + id
                        val up = t(tr, "move_up")
                        val down = t(tr, "move_down")
                        Row(
                            Modifier.fillMaxWidth()
                                .then(if (on) Modifier.zIndex(1f).graphicsLayer { translationY = drag.draggingOffset } else Modifier.animateItem())
                                .semantics {
                                    customActions = listOf(CustomAccessibilityAction(up) { step(id, -1) }, CustomAccessibilityAction(down) { step(id, 1) })
                                }
                                .pointerInput(id) {
                                    detectDragGesturesAfterLongPress(
                                        onDragStart = {
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            dragging = true
                                            drag.onDragStart(kCatKeyPrefix + id)
                                        },
                                        onDragEnd = { endDrag() }, onDragCancel = { endDrag() },
                                        onDrag = { change, amount -> change.consume(); drag.onDrag(amount.y) }
                                    )
                                },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.Menu, null, tint = th.fg.copy(alpha = 0.35f))
                            Text(f.title(data, tr), color = th.fg, fontSize = 14.sp, modifier = Modifier.weight(1f).padding(horizontal = 10.dp, vertical = 12.dp))
                            IconButton(onClick = { editing = f }) { Icon(Icons.Default.Edit, t(tr, "edit"), tint = th.fg.copy(alpha = 0.6f)) }
                            IconButton(onClick = { vm.deleteFavourite(id) }) { Icon(Icons.Default.Delete, t(tr, "delete"), tint = kBad) }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(t(tr, "ok"), color = th.accent, fontWeight = FontWeight.SemiBold) } },
        containerColor = th.cardBg, shape = RoundedCornerShape(24.dp)
    )
    editing?.let { f -> FavouriteDialog(f, vm, th, tr) { editing = null } }
}

/** Create a favourite, or edit [existing]. An empty amount asks every time. */
@Composable
fun FavouriteDialog(existing: QuickTemplate?, vm: BudgetViewModel, th: AppThemeData, tr: Map<String, String>, onDismiss: () -> Unit) {
    val data by vm.data.collectAsState()
    var type by remember { mutableStateOf(existing?.type ?: TxnType.EXPENSE) }
    var text by remember { mutableStateOf(existing?.text ?: "") }
    var amount by remember { mutableStateOf(existing?.amount?.toInputString() ?: "") }
    var account by rememberEntryAccount(vm, existing?.accountId)
    val options = data.spendable + listOfNotNull(data.unallocated)
    var category by remember { mutableStateOf(existing?.categoryId ?: options.firstOrNull()?.id) }
    var tags by remember { mutableStateOf(existing?.tags ?: emptyList()) }
    val parsed = Money.parse(amount)
    val bad = amount.isNotBlank() && (parsed == null || !parsed.isPositive)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(t(tr, if (existing == null) "favourite_add" else "favourite_edit"), color = th.fg, fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SegmentedToggle(listOf(t(tr, "rec_type_expense"), t(tr, "rec_type_income")), if (type == TxnType.EXPENSE) 0 else 1, th) {
                    type = if (it == 0) TxnType.EXPENSE else TxnType.INCOME
                }
                OutlinedTextField(
                    value = text, onValueChange = { text = it }, singleLine = true, colors = otfColors(th), shape = RoundedCornerShape(12.dp),
                    label = { Text(t(tr, if (type == TxnType.INCOME) "income_source" else "description")) }
                )
                AccountPicker(data, account, th, tr) { account = it }
                OutlinedTextField(
                    value = amount, onValueChange = { amount = it }, label = { Text(t(tr, "favourite_amount")) }, isError = bad,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true,
                    colors = otfColors(th), shape = RoundedCornerShape(12.dp),
                    trailingIcon = { CurrencyTag(data.account(account)?.currency, th) }
                )
                Text(t(tr, "favourite_amount_hint"), fontSize = 11.sp, color = th.fg.copy(alpha = 0.5f), lineHeight = 15.sp)
                if (type == TxnType.EXPENSE) CategoryPicker(data, category, options, th, tr) { category = it ?: category }
                TagPicker(tags, vm, th, tr) { tags = it }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (bad) return@TextButton
                vm.saveFavourite(QuickTemplate(existing?.id ?: 0L, type, parsed, if (type == TxnType.EXPENSE) category else null, account, text, tags))
                onDismiss()
            }) { Text(t(tr, "ok"), color = th.accent, fontWeight = FontWeight.SemiBold) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(t(tr, "cancel"), color = th.fg.copy(alpha = 0.6f)) } },
        containerColor = th.cardBg, shape = RoundedCornerShape(24.dp)
    )
}
