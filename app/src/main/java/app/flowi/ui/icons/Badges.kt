package app.flowi.ui.icons

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.flowi.domain.model.Category
import app.flowi.domain.model.iconKey
import app.flowi.ui.strings.t
import app.flowi.ui.theme.AppThemeData

/** The picture of a category: the chosen one, or one that fits its name. */
val Category.picture: ImageVector get() = kPickIcons[iconKey] ?: FlowiIcons.Tag

/** An icon in a quiet round badge. */
@Composable
fun IconBadge(icon: ImageVector, color: Color, modifier: Modifier = Modifier, size: Dp = 38.dp) = Box(
    modifier.size(size).clip(CircleShape).background(color.copy(alpha = 0.14f)), contentAlignment = Alignment.Center,
) { Icon(icon, null, tint = color, modifier = Modifier.size(size * 0.55f)) }

/**
 * All icons to choose from. [automatic] is the icon the app would take by
 * itself, shown first; null leaves that choice out.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun IconGrid(
    selected: String, color: Color, th: AppThemeData, tr: Map<String, String>, modifier: Modifier = Modifier,
    automatic: ImageVector? = null, onPick: (String) -> Unit,
) = FlowRow(
    modifier.heightIn(max = 232.dp).verticalScroll(rememberScrollState()),
    horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp),
) {
    @Composable fun cell(key: String, icon: ImageVector, label: String) {
        val on = key == selected
        Box(
            Modifier.size(48.dp).clip(CircleShape)
                .background(if (on) color.copy(alpha = 0.14f) else Color.Transparent)
                .border(if (on) 1.5.dp else 1.dp, if (on) color else th.fg.copy(alpha = 0.12f), CircleShape)
                .selectable(on, role = Role.RadioButton) { onPick(key) }
                .semantics { contentDescription = label },
            contentAlignment = Alignment.Center,
        ) { Icon(icon, null, tint = if (on) color else th.fg.copy(alpha = 0.75f), modifier = Modifier.padding(2.dp).size(22.dp)) }
    }
    if (automatic != null) cell("", automatic, t(tr, "icon_auto"))
    kPickIcons.entries.forEachIndexed { i, (key, icon) -> cell(key, icon, "${t(tr, "account_icon")} ${i + 1}") }
}
