package app.flowi.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flowi.ui.theme.AppThemeData

/** A label (with an optional note under it) and a switch. The whole row is the switch, for touch and for screen readers. */
@Composable
fun SwitchRow(label: String, note: String?, checked: Boolean, th: AppThemeData, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onChange).heightIn(min = 48.dp).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, color = th.fg.copy(alpha = if (enabled) 1f else 0.5f), fontSize = 14.sp)
            note?.let { Text(it, color = th.fg.copy(alpha = 0.5f), fontSize = 11.sp, lineHeight = 15.sp) }
        }
        Spacer(Modifier.width(10.dp))
        Switch(
            checked = checked, onCheckedChange = null, enabled = enabled,
            colors = SwitchDefaults.colors(
                checkedThumbColor = th.bg, checkedTrackColor = th.accent,
                uncheckedThumbColor = th.fg.copy(alpha = 0.6f), uncheckedTrackColor = th.fg.copy(alpha = 0.1f),
                uncheckedBorderColor = th.fg.copy(alpha = 0.3f)
            )
        )
    }
}

/** A checkbox with its text; a tap on the text counts too. */
@Composable
fun CheckRow(label: String, checked: Boolean, th: AppThemeData, onChange: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().toggleable(checked, role = Role.Checkbox, onValueChange = onChange).heightIn(min = 48.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Checkbox(checked, null, colors = CheckboxDefaults.colors(checkedColor = th.accent, checkmarkColor = th.bg, uncheckedColor = th.fg.copy(alpha = 0.6f)))
    Text(label, color = th.fg, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(start = 10.dp))
}
