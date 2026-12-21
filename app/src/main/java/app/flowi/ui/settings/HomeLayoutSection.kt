package app.flowi.ui.settings

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flowi.domain.model.HomeLayout
import app.flowi.ui.components.AccordionSection
import app.flowi.ui.strings.t
import app.flowi.ui.theme.AppThemeData

/** Settings → Home screen: which parts it shows, and in which order. */
@Composable
fun HomeLayoutSection(layout: HomeLayout, th: AppThemeData, tr: Map<String, String>, onChange: (HomeLayout) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    AccordionSection(
        title = t(tr, "home_layout"), subtitle = t(tr, "home_layout_sub").replace("{n}", "${layout.visible.size}").replace("{total}", "${layout.order.size}"),
        expanded = expanded, th = th, onToggle = { expanded = !expanded },
    ) { HomeLayoutEditor(layout, th, tr, onChange) }
}

@Composable
fun HomeLayoutEditor(layout: HomeLayout, th: AppThemeData, tr: Map<String, String>, onChange: (HomeLayout) -> Unit) {
    Text(t(tr, "home_layout_hint"), color = th.fg.copy(alpha = 0.6f), fontSize = 12.sp, lineHeight = 16.sp, modifier = Modifier.padding(bottom = 6.dp))
    layout.order.forEachIndexed { i, b ->
        val name = t(tr, "home_block_${b.key}")
        val on = b !in layout.hidden
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f).heightIn(min = 48.dp).toggleable(on, role = Role.Checkbox) { onChange(layout.show(b, it)) },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(on, null, colors = CheckboxDefaults.colors(checkedColor = th.accent, checkmarkColor = th.bg, uncheckedColor = th.fg.copy(alpha = 0.6f)))
                Text(name, color = th.fg.copy(alpha = if (on) 1f else 0.5f), fontSize = 14.sp, modifier = Modifier.padding(start = 10.dp))
            }
            IconButton(onClick = { onChange(layout.move(b, -1)) }, enabled = i > 0) {
                Icon(Icons.Default.KeyboardArrowUp, "${t(tr, "move_up")}: $name", tint = th.fg.copy(alpha = if (i > 0) 0.8f else 0.2f))
            }
            IconButton(onClick = { onChange(layout.move(b, 1)) }, enabled = i < layout.order.lastIndex) {
                Icon(Icons.Default.KeyboardArrowDown, "${t(tr, "move_down")}: $name", tint = th.fg.copy(alpha = if (i < layout.order.lastIndex) 0.8f else 0.2f))
            }
        }
    }
    if (layout != HomeLayout()) TextButton(onClick = { onChange(HomeLayout()) }) { Text(t(tr, "home_layout_reset"), color = th.accent) }
}
