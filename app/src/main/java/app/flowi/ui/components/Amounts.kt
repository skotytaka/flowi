package app.flowi.ui.components

import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.text.TextAutoSize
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
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flowi.domain.model.Money
import app.flowi.ui.strings.Formats

/**
 * "Hide amounts": the one place that turns money into text for the screen.
 * Every amount shown in the app goes through here, so hiding works everywhere.
 */
object AmountMasker {
    const val MASK = "••••"

    /** "12.50 €" as written in [language], or "•••• €" when hidden. The space never breaks the line. */
    fun text(amount: Money, sym: String, hidden: Boolean, language: String): String =
        "${if (hidden) MASK else Formats.number(amount, language)}\u00A0$sym"

    /** Whole units without the space, as in "500€": category allocations. */
    fun whole(amount: Money, sym: String, hidden: Boolean, language: String): String =
        "${if (hidden) MASK else Formats.whole(amount, language)}$sym"
}

/** True while amounts are hidden; provided at the root from the setting. */
val LocalHideAmounts = staticCompositionLocalOf { false }

/** The app's language, for numbers and dates; provided at the root. */
val LocalLanguage = staticCompositionLocalOf { "en" }

/** "20 Dec 2026" for a stored yyyy-MM-dd date. */
@Composable @ReadOnlyComposable
fun shownDate(iso: String): String = Formats.date(iso, LocalLanguage.current)

@Composable @ReadOnlyComposable
fun Money.shown(sym: String): String = signed("", sym)

/**
 * With a sign in front ("−12.50 €"). In a right-to-left layout the amount is
 * kept in left-to-right order, otherwise the minus would end up behind it.
 */
@Composable @ReadOnlyComposable
fun Money.signed(sign: String, sym: String): String {
    val text = sign + AmountMasker.text(this, sym, LocalHideAmounts.current, LocalLanguage.current)
    return if (LocalLayoutDirection.current == LayoutDirection.Rtl) LRI + text + PDI else text
}

private const val LRI = "\u2066"      // left-to-right isolate
private const val PDI = "\u2069"      // end of the isolate

/** One line that gets smaller instead of being cut off (large system font, long languages). */
@Composable
fun FitText(text: String, color: Color, fontSize: TextUnit, fontWeight: FontWeight? = null, modifier: Modifier = Modifier) {
    Text(
        text, modifier, color = color, fontWeight = fontWeight, maxLines = 1,
        autoSize = TextAutoSize.StepBased(minFontSize = 7.sp, maxFontSize = fontSize, stepSize = 0.5.sp)
    )
}

@Composable @ReadOnlyComposable
fun Money.shownWhole(sym: String): String = AmountMasker.whole(this, sym, LocalHideAmounts.current, LocalLanguage.current)

/** Eye button that hides or shows every amount in the app. */
@Composable
fun HideAmountsButton(hidden: Boolean, color: Color, label: String, onToggle: () -> Unit) {
    Box(
        Modifier.minimumInteractiveComponentSize().size(36.dp).clip(CircleShape)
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

/**
 * Puts [value] into a sentence at {[name]} so that its parts keep their
 * order in right-to-left text ("45.90 €" stays together in Arabic).
 */
fun String.fill(name: String, value: String): String = replace("{$name}", "\u2068$value\u2069")
