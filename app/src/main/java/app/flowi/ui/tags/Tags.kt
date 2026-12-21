package app.flowi.ui.tags

import app.flowi.ui.icons.FlowiIcons
import androidx.compose.material3.Icon
import androidx.compose.foundation.layout.size
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import app.flowi.ui.components.AlertDialog
import androidx.compose.material3.OutlinedTextField
import app.flowi.ui.components.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flowi.data.repository.TagRepository
import app.flowi.domain.budget.BudgetPeriod
import app.flowi.domain.model.Tag
import app.flowi.ui.budget.BudgetViewModel
import app.flowi.ui.components.AccordionSection
import app.flowi.ui.components.PeriodChips
import app.flowi.ui.components.shown
import app.flowi.ui.strings.t
import app.flowi.ui.theme.AppThemeData
import app.flowi.ui.theme.kBad
import app.flowi.ui.theme.otfColors

/** A small selectable pill. */
@Composable
fun Pill(text: String, selected: Boolean, th: AppThemeData, icon: ImageVector? = null, onClick: () -> Unit) {
    Row(
        Modifier.minimumInteractiveComponentSize().clip(RoundedCornerShape(50))
            .background(if (selected) th.accent else th.fg.copy(alpha = 0.07f))
            .clickable(role = Role.Checkbox, onClick = onClick)
            .semantics { this.selected = selected }
            .heightIn(min = 36.dp).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)
    ) {
        if (icon != null) Icon(icon, null, tint = if (selected) th.bg else th.accent, modifier = Modifier.size(15.dp))
        Text(text, color = if (selected) th.bg else th.fg, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Choose tags for an entry, rule or favourite; typing a new name creates it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TagPicker(selected: List<Long>, vm: BudgetViewModel, th: AppThemeData, tr: Map<String, String>, onChange: (List<Long>) -> Unit) {
    val data by vm.data.collectAsState()
    var query by remember { mutableStateOf("") }
    // the new tag arrives after a database write: use the state of that moment
    val now by rememberUpdatedState(selected)
    val change by rememberUpdatedState(onChange)
    val typed = TagRepository.clean(query)
    val exact = typed?.let { q -> data.tags.firstOrNull { it.name.equals(q, ignoreCase = true) } }
    fun add() {
        if (typed == null) return
        vm.tagNamed(typed) { id -> if (id !in now) change(now + id) }
        query = ""
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedTextField(
            value = query, onValueChange = { query = it }, label = { Text(t(tr, "tags")) },
            placeholder = { Text(t(tr, "tag_hint"), color = th.fg.copy(alpha = 0.4f)) },
            singleLine = true, colors = otfColors(th), shape = RoundedCornerShape(12.dp),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { add() }),
            trailingIcon = if (typed != null) ({ TextButton(onClick = { add() }) { Text(t(tr, "tag_add"), color = th.accent) } }) else null,
            modifier = Modifier.fillMaxWidth()
        )
        val shown = data.tags.filter { it.id in selected } +
            data.tags.filter { it.id !in selected && (typed == null || it.name.contains(typed, ignoreCase = true)) }.take(if (typed == null) 8 else 12)
        if (shown.isNotEmpty() || (typed != null && exact == null)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                shown.forEach { tag ->
                    Pill("\u2068#${tag.name}\u2069", tag.id in selected, th) {
                        onChange(if (tag.id in selected) selected - tag.id else selected + tag.id)
                    }
                }
                if (typed != null && exact == null) Pill("+ $typed", false, th) { add() }
            }
        }
    }
}

/** "#food #trip" for list rows; "" without tags. */
// \u2068…\u2069 isolate the text, so "#trip" keeps its # in front in Arabic too
fun tagText(ids: List<Long>, tags: List<Tag>): String =
    ids.mapNotNull { id -> tags.firstOrNull { it.id == id }?.name }.joinToString(" ") { "\u2068#$it\u2069" }

/** Settings: opens the tag list with totals. */
@Composable
fun TagsSection(vm: BudgetViewModel, th: AppThemeData, tr: Map<String, String>, sym: String) {
    val data by vm.data.collectAsState()
    var expanded by remember { mutableStateOf(false) }
    var open by remember { mutableStateOf(false) }
    AccordionSection(
        icon = FlowiIcons.Tag, title = t(tr, "tags"), subtitle = if (data.tags.isEmpty()) t(tr, "tags_none") else "${data.tags.size}",
        expanded = expanded, th = th, onToggle = { expanded = !expanded }
    ) {
        Text(t(tr, "tags_about"), fontSize = 12.sp, color = th.fg.copy(alpha = 0.5f), lineHeight = 16.sp)
        TextButton(onClick = { open = true }) { Text(t(tr, "tags_open"), color = th.accent, fontWeight = FontWeight.SemiBold) }
    }
    if (open) TagTotalsDialog(vm, th, tr, sym) { open = false }
}

/** Every tag with what it adds up to; tap one to rename, merge or delete it. */
@Composable
fun TagTotalsDialog(vm: BudgetViewModel, th: AppThemeData, tr: Map<String, String>, sym: String, onDismiss: () -> Unit) {
    val main by vm.inMain.collectAsState()
    var period by remember { mutableStateOf(BudgetPeriod.MONTH) }
    var editing by remember { mutableStateOf<Tag?>(null) }
    val totals = remember(main, period) { vm.tagTotals(period) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(t(tr, "tags"), color = th.fg, fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PeriodChips(listOf("month" to t(tr, "period_month"), "year" to t(tr, "period_year"), "all" to t(tr, "period_all")), period.key, th) {
                    period = BudgetPeriod.of(it)
                }
                if (totals.isEmpty()) Text(t(tr, "tags_about"), color = th.fg.copy(alpha = 0.6f), fontSize = 13.sp, lineHeight = 18.sp)
                else Text(t(tr, "tag_totals_note"), color = th.fg.copy(alpha = 0.5f), fontSize = 11.sp, lineHeight = 15.sp)
                totals.forEach { x ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                            .clickable(onClickLabel = t(tr, "edit")) { editing = x.tag }.padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("\u2068#${x.tag.name}\u2069", color = th.fg, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            Text(t(tr, "entries_n").replace("{n}", "${x.count}"), color = th.fg.copy(alpha = 0.5f), fontSize = 11.sp)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            if (x.expenses.isPositive || !x.incomes.isPositive) Text("−${x.expenses.shown(sym)}", color = th.fg, fontSize = 14.sp)
                            if (x.incomes.isPositive) Text("+${x.incomes.shown(sym)}", color = th.fg.copy(alpha = 0.7f), fontSize = 13.sp)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(t(tr, "ok"), color = th.accent, fontWeight = FontWeight.SemiBold) } },
        containerColor = th.cardBg, shape = RoundedCornerShape(24.dp)
    )
    editing?.let { tag -> TagDialog(tag, vm, th, tr) { editing = null } }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TagDialog(tag: Tag, vm: BudgetViewModel, th: AppThemeData, tr: Map<String, String>, onDismiss: () -> Unit) {
    val data by vm.data.collectAsState()
    var name by remember { mutableStateOf(tag.name) }
    var taken by remember { mutableStateOf(false) }
    var merging by remember { mutableStateOf(false) }
    val others = data.tags.filter { it.id != tag.id }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("\u2068#${tag.name}\u2069", color = th.fg, fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it; taken = false }, label = { Text(t(tr, "tag_name")) },
                    singleLine = true, colors = otfColors(th), shape = RoundedCornerShape(12.dp), isError = taken)
                if (taken) Text(t(tr, "tag_name_taken"), color = kBad, fontSize = 12.sp, lineHeight = 16.sp)
                if (others.isNotEmpty()) {
                    TextButton(onClick = { merging = !merging }) { Text(t(tr, "tag_merge"), color = th.accent) }
                    if (merging) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        others.forEach { o -> Pill("\u2068#${o.name}\u2069", false, th) { vm.mergeTags(tag.id, o.id); onDismiss() } }
                    }
                }
                TextButton(onClick = { vm.deleteTag(tag.id); onDismiss() }) { Text(t(tr, "tag_delete"), color = kBad) }
            }
        },
        confirmButton = {
            TextButton(onClick = { vm.renameTag(tag.id, name) { ok -> if (ok) onDismiss() else taken = true } }) {
                Text(t(tr, "ok"), color = th.accent, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(t(tr, "cancel"), color = th.fg.copy(alpha = 0.6f)) } },
        containerColor = th.cardBg, shape = RoundedCornerShape(24.dp)
    )
}
