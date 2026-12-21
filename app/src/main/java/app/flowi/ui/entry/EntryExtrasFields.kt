package app.flowi.ui.entry

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.flowi.domain.model.EntryExtras
import app.flowi.domain.model.QuickTemplate
import app.flowi.ui.budget.BudgetViewModel
import app.flowi.ui.strings.t
import app.flowi.ui.tags.TagPicker
import app.flowi.ui.theme.AppThemeData
import app.flowi.ui.theme.otfColors

/**
 * The optional parts of an entry (tags and note), folded behind "More
 * details" until one of them is used, so adding an entry stays quick.
 */
@Composable
fun EntryExtrasFields(
    value: EntryExtras, vm: BudgetViewModel, language: String, th: AppThemeData, tr: Map<String, String>,
    /** Builds a favourite from what is entered; null = no "save as favourite" here. */
    favourite: (() -> QuickTemplate)? = null,
    onChange: (EntryExtras) -> Unit,
) {
    var starred by remember { mutableStateOf(false) }
    var open by remember { mutableStateOf(value != EntryExtras()) }
    if (!open) {
        TextButton(onClick = { open = true }) {
            Text("+ " + t(tr, "more_details"), color = th.accent, fontWeight = FontWeight.SemiBold)
        }
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        TagPicker(value.tags, vm, th, tr) { onChange(value.copy(tags = it)) }
        OutlinedTextField(
            value = value.note, onValueChange = { onChange(value.copy(note = it)) }, label = { Text(t(tr, "note")) },
            colors = otfColors(th), shape = RoundedCornerShape(12.dp), maxLines = 4, modifier = Modifier.fillMaxWidth()
        )
        if (favourite != null) TextButton(onClick = { vm.saveFavourite(favourite()); starred = true }, enabled = !starred) {
            Text("★ " + t(tr, if (starred) "favourite_saved" else "favourite_save"), color = if (starred) th.fg.copy(alpha = 0.6f) else th.accent)
        }
    }
}
