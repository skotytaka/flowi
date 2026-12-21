@file:OptIn(ExperimentalMaterial3Api::class)

package app.flowi.ui.settings

import app.flowi.ui.components.Text
import app.flowi.ui.components.shown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flowi.data.repository.DeletePreview
import app.flowi.domain.budget.todayIso
import app.flowi.domain.model.Category
import app.flowi.ui.components.AccordionSection
import app.flowi.ui.components.DateField
import app.flowi.ui.components.SquareSegmented
import app.flowi.ui.dialogs.catDisplay
import app.flowi.ui.strings.plural
import app.flowi.ui.strings.t
import app.flowi.ui.theme.AppThemeData
import app.flowi.ui.theme.kBad
import app.flowi.ui.theme.kGood
import app.flowi.ui.theme.otfColors
import kotlinx.coroutines.launch

/**
 * Settings → Delete data: by period, by category, or everything. Always shows
 * what will go (counts and totals) and suggests exporting first. Settings,
 * theme, language and keys are never touched.
 */
@Composable
fun DeleteDataSection(
    vm: SettingsViewModel,
    lang: String,
    sym: String,
    th: AppThemeData,
    tr: Map<String, String>,
) {
    var expanded  by remember { mutableStateOf(false) }
    var scope     by remember { mutableStateOf("period") }
    var from      by remember { mutableStateOf("") }
    var to        by remember { mutableStateOf("") }
    var catId     by remember { mutableStateOf<Long?>(null) }
    var alsoCat   by remember { mutableStateOf(false) }
    var menu      by remember { mutableStateOf(false) }
    var preview   by remember { mutableStateOf<DeletePreview?>(null) }
    var status    by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    val categories by vm.categories.collectAsState()
    val co = rememberCoroutineScope()

    fun name(c: Category) = (categories.firstOrNull { c.parentId != null && it.id == c.parentId }?.let { it.name + " › " } ?: "") + catDisplay(c, tr) + if (c.isArchived) " ${t(tr, "archived_suffix")}" else ""
    val fromIso = from.ifBlank { todayIso() }
    val toIso   = to.ifBlank { todayIso() }

    AccordionSection(
        title    = t(tr, "data_section"),
        subtitle = t(tr, "data_sub"),
        expanded = expanded,
        th       = th,
        onToggle = { expanded = !expanded; status = null }
    ) {
        SquareSegmented(
            options = listOf(
                "period"   to t(tr, "del_scope_period"),
                "category" to t(tr, "del_scope_category"),
                "all"      to t(tr, "del_scope_all"),
            ),
            selectedKey = scope,
            th = th
        ) { scope = it; status = null }
        Spacer(Modifier.height(10.dp))

        when (scope) {
            "period" -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                DateField(from, t(tr, "date_from"), lang, th, tr) { from = it }
                DateField(to, t(tr, "date_to"), lang, th, tr) { to = it }
            }
            "category" -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val selected = categories.firstOrNull { it.id == catId }
                ExposedDropdownMenuBox(expanded = menu, onExpandedChange = { menu = it }) {
                    OutlinedTextField(
                        value = selected?.let(::name) ?: "",
                        onValueChange = {},
                        readOnly = true,
                        label = { Text(t(tr, "del_scope_category")) },
                        trailingIcon = { Icon(Icons.Default.ArrowDropDown, null, tint = th.fg) },
                        colors = otfColors(th),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth().menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
                    )
                    ExposedDropdownMenu(expanded = menu, onDismissRequest = { menu = false }, containerColor = th.cardBg) {
                        categories.forEach { c ->
                            DropdownMenuItem(
                                text = { Text(name(c), color = th.fg) },
                                onClick = { catId = c.id; menu = false; status = null }
                            )
                        }
                    }
                }
                if (selected != null && categories.any { it.parentId == selected.id }) {
                    Text(t(tr, "del_with_children"), fontSize = 12.sp, color = th.fg.copy(alpha = 0.6f), lineHeight = 16.sp)
                }
                if (selected != null && !selected.isUnallocated) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = alsoCat, onCheckedChange = { alsoCat = it },
                            colors = CheckboxDefaults.colors(checkedColor = th.accent, checkmarkColor = th.bg)
                        )
                        Text(t(tr, "del_also_category"), color = th.fg, fontSize = 13.sp)
                    }
                }
            }
            else -> Text(t(tr, "del_all_note"), fontSize = 12.sp, color = th.fg.copy(alpha = 0.6f))
        }

        Button(
            onClick = {
                status = null
                co.launch {
                    val p = when (scope) {
                        "period" -> vm.previewRange(fromIso, toIso)
                        "category" -> catId?.let { vm.previewCategory(it) }
                        else -> vm.previewAll()
                    }
                    when {
                        p == null && scope == "period" -> status = "del_bad_range" to true
                        p == null -> status = "del_nothing" to true
                        p.isEmpty && !(scope == "category" && alsoCat) -> status = "del_nothing" to false
                        else -> preview = p
                    }
                }
            },
            modifier  = Modifier.fillMaxWidth().padding(top = 10.dp).heightIn(min = 48.dp),
            colors    = ButtonDefaults.buttonColors(containerColor = kBad.copy(alpha = 0.15f)),
            shape     = RoundedCornerShape(14.dp),
            elevation = ButtonDefaults.buttonElevation(0.dp)
        ) {
            Icon(Icons.Default.Delete, null, tint = kBad, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(t(tr, "del_button"), color = kBad, fontWeight = FontWeight.SemiBold)
        }
        status?.let { (key, err) ->
            Text(t(tr, key), fontSize = 12.sp, color = if (err) kBad else kGood, modifier = Modifier.padding(top = 6.dp))
        }
    }

    preview?.let { p ->
        AlertDialog(
            onDismissRequest = { preview = null },
            title = { Text(t(tr, "del_confirm_title"), color = th.fg, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        t(tr, "del_summary_expenses").replace("{n}", "${p.expenses.first}")
                            .replace("{sum}", "${p.expenses.second.shown(sym)}"),
                        color = th.fg, fontSize = 14.sp
                    )
                    if (scope != "category") Text(
                        t(tr, "del_summary_incomes").replace("{n}", "${p.incomes.first}")
                            .replace("{sum}", "${p.incomes.second.shown(sym)}"),
                        color = th.fg, fontSize = 14.sp
                    )
                    if (scope == "all") Text(
                        t(tr, "del_summary_categories").replace("{n}", "${p.categories}"),
                        color = th.fg, fontSize = 14.sp
                    )
                    if (p.unconverted > 0) Text(
                        plural(tr, "del_summary_unconverted", p.unconverted),
                        color = th.fg.copy(alpha = 0.6f), fontSize = 12.sp
                    )
                    if (scope != "category" && p.transfers > 0) Text(
                        t(tr, "del_summary_transfers").replace("{n}", "${p.transfers}"),
                        color = th.fg, fontSize = 14.sp
                    )
                    if (scope == "all") Text(
                        t(tr, "del_summary_accounts").replace("{n}", "${p.accounts}"),
                        color = th.fg, fontSize = 14.sp
                    )
                    if (scope == "category" && alsoCat) Text(t(tr, "del_also_category"), color = th.fg, fontSize = 14.sp)
                    if (scope == "all") Text(t(tr, "del_all_note"), color = th.fg.copy(alpha = 0.6f), fontSize = 12.sp)
                    Text(t(tr, "del_export_first"), color = kBad, fontSize = 12.sp, lineHeight = 16.sp)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    preview = null
                    co.launch {
                        when (scope) {
                            "period" -> vm.deleteRange(fromIso, toIso)
                            "category" -> catId?.let { id ->
                                vm.deleteCategoryData(id, alsoCat)
                                if (alsoCat) catId = null
                            }
                            else -> vm.deleteAll()
                        }
                        status = "del_done" to false
                    }
                }) { Text(t(tr, "delete"), color = kBad, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { preview = null }) { Text(t(tr, "cancel"), color = th.accent) }
            },
            containerColor = th.cardBg,
            shape = RoundedCornerShape(24.dp)
        )
    }
}
