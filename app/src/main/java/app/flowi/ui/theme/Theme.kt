package app.flowi.ui.theme

import app.flowi.R

import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance

// ── Theme ─────────────────────────────────────────────────────────────────────
// AppThemeData bundles all colors for the active theme in one place.
// The root of the app animates between themes, so every color here can be
// smoothly cross-faded when the user switches themes in Settings.

data class AppThemeData(
    val bg: Color,      // screen background
    val fg: Color,      // primary text
    val cardBg: Color,  // card / surface background
    val accent: Color   // brand accent
)

val kThemes = mapOf(
    "black"       to AppThemeData(Color(0xFF0A0A0F), Color(0xFFEAEAEA), Color(0xFF1C1C26), Color(0xFF7B8FF7)),
    // v0.9.1: fresh white-and-green theme ("white" and "hacker" retired)
    "matcha"      to AppThemeData(Color(0xFFEAF4E7), Color(0xFF1E3B2B), Color(0xFFFCFFFB), Color(0xFF23A55A)),
    "sakura"      to AppThemeData(Color(0xFFFFF0F3), Color(0xFFAD1457), Color(0xFFFFFFFF), Color(0xFFE91E8C)),
    "cruel_angel" to AppThemeData(Color(0xFF080812), Color(0xFFFF4444), Color(0xFF1A0020), Color(0xFFFF2255)),
    "mandarin"    to AppThemeData(Color(0xFFFFF8F0), Color(0xFFBF5700), Color(0xFFFFFFFF), Color(0xFFFF6D00))
)

val kThemeKeys = listOf("matcha", "black", "sakura", "cruel_angel", "mandarin")

/** The app avatar of each theme. */
fun flowiLogoRes(themeName: String): Int = when (themeName) {
    "matcha"      -> R.drawable.flowi_icon_white
    "sakura"      -> R.drawable.flowi_icon_sakura
    "cruel_angel" -> R.drawable.flowi_icon_cruel_angel
    "mandarin"    -> R.drawable.flowi_icon_mandarin
    else          -> R.drawable.flowi_icon
}

// Semantic colors shared by every theme
val kGood = Color(0xFF34C759)   // income / positive
val kBad  = Color(0xFFFF3B30)   // expense / negative / destructive
val kWarn = Color(0xFFFFB300)   // v0.9.6: overdraft warning (amber works on all themes)

/** 0 = fine, 1 = overdraft warning (allowed), 2 = blocked error. */
fun spendStatusColor(status: Int, th: AppThemeData): Color = when (status) {
    2    -> kBad
    1    -> kWarn
    else -> th.accent
}

// Shades of charts and accounts: hue steps away from the accent, and a lightness for light and for dark themes
private val kShades = listOf(
    Triple(0f, 0f, 0f), Triple(26f, 0.40f, 0.72f), Triple(-26f, 0.33f, 0.50f), Triple(8f, 0.60f, 0.86f), Triple(-42f, 0.46f, 0.68f),
    Triple(42f, 0.32f, 0.52f), Triple(-12f, 0.24f, 0.42f), Triple(18f, 0.50f, 0.78f), Triple(-34f, 0.58f, 0.84f), Triple(34f, 0.24f, 0.46f),
)

/**
 * Ten colors that belong to this theme, the accent first, for charts and
 * accounts. An account stores its place in this list, so its color follows the theme.
 */
fun AppThemeData.shades(): List<Color> {
    val max = maxOf(accent.red, accent.green, accent.blue)
    val d = max - minOf(accent.red, accent.green, accent.blue)
    val hue = when {
        d == 0f -> 0f
        max == accent.red -> 60f * ((accent.green - accent.blue) / d)
        max == accent.green -> 60f * ((accent.blue - accent.red) / d + 2f)
        else -> 60f * ((accent.red - accent.green) / d + 4f)
    }
    val light = bg.luminance() > 0.5f
    return kShades.mapIndexed { i, (step, onLight, onDark) ->
        if (i == 0) accent else Color.hsl((hue + step + 720f) % 360f, 0.62f, if (light) onLight else onDark)
    }
}

// Themed colors for OutlinedTextField, used by every dialog
@Composable
fun otfColors(th: AppThemeData): TextFieldColors = OutlinedTextFieldDefaults.colors(
    focusedTextColor       = th.fg,
    unfocusedTextColor     = th.fg,
    focusedBorderColor     = th.accent,
    unfocusedBorderColor   = th.fg.copy(alpha = 0.3f),
    focusedLabelColor      = th.accent,
    unfocusedLabelColor    = th.fg.copy(alpha = 0.55f),
    cursorColor            = th.accent
)
