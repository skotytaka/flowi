package app.flowi.ui.lock

import app.flowi.ui.icons.FlowiIcons
import androidx.compose.material3.Icon
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import app.flowi.ui.components.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flowi.ui.theme.AppThemeData

/** One dot per PIN digit. [slots] 0 means the length is not known yet (4 to 6). */
@Composable
fun PinDots(slots: Int, filled: Int, th: AppThemeData, modifier: Modifier = Modifier) {
    val count = if (slots > 0) slots else maxOf(4, filled)
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        // says how many digits are in, never which
        val said = "$filled / $count"
        Row(modifier.semantics { contentDescription = said; liveRegion = LiveRegionMode.Polite }, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            repeat(count) { i ->
                val on = i < filled
                Box(
                    Modifier.size(14.dp).clip(CircleShape)
                        .background(if (on) th.accent else th.fg.copy(alpha = 0.08f))
                        .border(1.dp, if (on) th.accent else th.fg.copy(alpha = 0.3f), CircleShape)
                )
            }
        }
    }
}

/**
 * Numeric keypad. Phone keypads are never mirrored, so it stays left to right
 * in Arabic too. [bottomStart] is the key left of 0 (fingerprint or OK).
 */
@Composable
fun PinPad(
    th: AppThemeData,
    deleteLabel: String,
    enabled: Boolean,
    onDigit: (Char) -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
    bottomStart: (@Composable () -> Unit)? = null,
) {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Column(
            modifier.widthIn(max = 300.dp).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            listOf("123", "456", "789").forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    row.forEach { d -> PadKey(th, enabled, Modifier.weight(1f), onClick = { onDigit(d) }) { DigitText(d, th) } }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Box(Modifier.weight(1f).aspectRatio(1.25f), contentAlignment = Alignment.Center) { bottomStart?.invoke() }
                PadKey(th, enabled, Modifier.weight(1f), onClick = { onDigit('0') }) { DigitText('0', th) }
                PadKey(th, enabled, Modifier.weight(1f).semantics { contentDescription = deleteLabel }, filled = false, onClick = onDelete) {
                    Icon(FlowiIcons.Backspace, null, tint = th.fg, modifier = Modifier.size(26.dp))
                }
            }
        }
    }
}

@Composable
private fun DigitText(d: Char, th: AppThemeData) =
    Text(d.toString(), color = th.fg, fontSize = 24.sp, fontWeight = FontWeight.Medium, maxLines = 1)

@Composable
private fun PadKey(
    th: AppThemeData,
    enabled: Boolean,
    modifier: Modifier,
    filled: Boolean = true,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    Box(
        modifier.aspectRatio(1.25f).clip(CircleShape)
            .background(if (filled) th.fg.copy(alpha = 0.06f) else th.fg.copy(alpha = 0f))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) { content() }
}
