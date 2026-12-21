package app.flowi.ui.entry

import app.flowi.ui.components.FieldOpener
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import app.flowi.ui.icons.FlowiIcons
import app.flowi.ui.icons.picture
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import app.flowi.ui.components.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.flowi.domain.model.BudgetData
import app.flowi.domain.model.Category
import app.flowi.ui.dialogs.catDisplay
import app.flowi.ui.strings.t
import app.flowi.ui.theme.AppThemeData
import app.flowi.ui.theme.otfColors

/** "Food › Groceries" for a subcategory, otherwise just the name. */
fun catPath(data: BudgetData, id: Long?, tr: Map<String, String>): String {
    val c = data.category(id)
    val parent = c?.parentId?.let { data.category(it) } ?: return catDisplay(c, tr)
    return "${parent.name} › ${c.name}"
}

/** A dropdown of [options]; subcategories are indented under their parent. */
@Composable
fun CategoryPicker(
    data: BudgetData, selected: Long?, options: List<Category>, th: AppThemeData, tr: Map<String, String>,
    label: String = t(tr, "category"),
    /** Text of a "none" choice, or null when a category is required. */
    noneLabel: String? = null,
    onPick: (Long?) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedTextField(
            value = if (selected == null && noneLabel != null) noneLabel else catPath(data, selected, tr), onValueChange = {},
            label = { Text(label) }, readOnly = true, singleLine = true, colors = otfColors(th), shape = RoundedCornerShape(12.dp),
            leadingIcon = data.category(selected)?.let { c -> { Icon(c.picture, null, tint = th.accent, modifier = Modifier.size(22.dp)) } },
            trailingIcon = { Icon(FlowiIcons.Down, null, tint = th.fg) }, modifier = Modifier.fillMaxWidth()
        )
        // the whole field opens the list, not only the small arrow
        FieldOpener(label, if (selected == null && noneLabel != null) noneLabel else catPath(data, selected, tr)) { open = true }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, modifier = Modifier.background(th.cardBg)) {
            if (noneLabel != null) DropdownMenuItem(text = { Text(noneLabel, color = th.fg.copy(alpha = 0.7f)) }, onClick = { onPick(null); open = false })
            options.forEach { c ->
                DropdownMenuItem(
                    leadingIcon = { Icon(c.picture, null, tint = th.accent, modifier = Modifier.padding(start = if (c.isChild) 16.dp else 0.dp).size(20.dp)) },
                    text = { Text(catDisplay(c, tr), color = th.fg) },
                    onClick = { onPick(c.id); open = false }
                )
            }
        }
    }
}
