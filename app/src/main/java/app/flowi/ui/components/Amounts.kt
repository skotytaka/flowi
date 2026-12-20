package app.flowi.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.flowi.domain.model.Money

/**
 * "Hide amounts": the one place that turns money into text for the screen.
 * Every amount shown in the app goes through here, so hiding works everywhere.
 */
object AmountMasker {
    const val MASK = "••••"

    /** "12.50 €", or "•••• €" when hidden. */
    fun text(amount: Money, sym: String, hidden: Boolean): String =
        "${if (hidden) MASK else amount.format()} $sym"

    /** Whole units without the space, as in "500€": category allocations. */
    fun whole(amount: Money, sym: String, hidden: Boolean): String =
        "${if (hidden) MASK else amount.formatWhole()}$sym"
}

/** True while amounts are hidden; provided at the root from the setting. */
val LocalHideAmounts = staticCompositionLocalOf { false }

@Composable @ReadOnlyComposable
fun Money.shown(sym: String): String = AmountMasker.text(this, sym, LocalHideAmounts.current)

@Composable @ReadOnlyComposable
fun Money.shownWhole(sym: String): String = AmountMasker.whole(this, sym, LocalHideAmounts.current)

/** Eye button that hides or shows every amount in the app. */
@Composable
fun HideAmountsButton(hidden: Boolean, color: Color, label: String, onToggle: () -> Unit) {
    Box(
        Modifier.size(36.dp).clip(CircleShape)
            .clickable(role = Role.Button, onClickLabel = label, onClick = onToggle)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center
    ) {
        Canvas(Modifier.size(22.dp)) {
            val w = size.width; val h = size.height
            val stroke = Stroke(width = w * 0.085f, cap = StrokeCap.Round)
            val eye = Path().apply {
                moveTo(w * 0.04f, h * 0.5f)
                quadraticTo(w * 0.5f, -h * 0.05f, w * 0.96f, h * 0.5f)
                quadraticTo(w * 0.5f, h * 1.05f, w * 0.04f, h * 0.5f)
                close()
            }
            drawPath(eye, color, style = stroke)
            drawCircle(color, radius = w * 0.14f, center = Offset(w / 2, h / 2))
            if (hidden) {
                drawLine(color, Offset(w * 0.12f, h * 0.88f), Offset(w * 0.88f, h * 0.12f), strokeWidth = stroke.width, cap = StrokeCap.Round)
            }
        }
    }
}

