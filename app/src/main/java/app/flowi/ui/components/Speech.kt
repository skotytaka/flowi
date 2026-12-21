package app.flowi.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import app.flowi.domain.currency.Currencies
import app.flowi.ui.strings.kT
import app.flowi.ui.strings.plural
import app.flowi.ui.strings.t

/**
 * How a screen reader says the amounts inside a text: "12.50 €" becomes
 * "12 euros 50 cents". Works on the finished text, so it covers every
 * sentence that holds an amount.
 */
object Spoken {
    private val units = mapOf(
        "USD" to ("say_usd" to "say_cent"), "EUR" to ("say_eur" to "say_cent"), "UAH" to ("say_uah" to "say_kopiyka"), "GBP" to ("say_gbp" to "say_penny"),
        "PLN" to ("say_pln" to "say_grosz"), "CZK" to ("say_czk" to "say_haler"), "IDR" to ("say_idr" to "say_sen"),
    )
    private val bySymbol = Currencies.all.associateBy { it.symbol }
    private val amount = Regex(
        "([-−]?)(${Regex.escape(AmountMasker.MASK)}|\\d(?:[\\d.,\u00A0\u202F]*\\d)?)\u00A0?(${bySymbol.keys.joinToString("|") { Regex.escape(it) }})(?![\\p{L}])"
    )
    private val cents = Regex("[.,](\\d\\d)$")

    /** [text] with its amounts in words, or null when there is none. */
    fun of(text: String, language: String): String? {
        if (bySymbol.keys.none { it in text }) return null
        val tr = kT[language] ?: kT.getValue("en")
        var found = false
        val said = amount.replace(text) { m ->
            val (sign, number, symbol) = m.destructured
            val info = bySymbol.getValue(symbol)
            val (major, minor) = units[info.code] ?: return@replace m.value
            if (number == AmountMasker.MASK) { found = true; return@replace t(tr, "say_hidden") }
            val small = cents.find(number)?.groupValues?.get(1)?.toLong() ?: 0L
            val big = number.replace(cents, "").filter { it.isDigit() }.toLongOrNull() ?: return@replace m.value
            found = true
            listOfNotNull(
                t(tr, "say_minus").takeIf { sign.isNotEmpty() },
                plural(tr, major, big).takeIf { big != 0L || small == 0L },
                plural(tr, minor, small).takeIf { small != 0L },
            ).joinToString(" ")
        }
        return said.takeIf { found }
    }
}

/**
 * Material's text, except that screen readers hear amounts in words. Use this
 * one in all of Flowi (the parameters are Material's, in the same order).
 */
@Composable
fun Text(
    text: String, modifier: Modifier = Modifier, color: Color = Color.Unspecified, autoSize: TextAutoSize? = null, fontSize: TextUnit = TextUnit.Unspecified,
    fontStyle: FontStyle? = null, fontWeight: FontWeight? = null, letterSpacing: TextUnit = TextUnit.Unspecified, textDecoration: TextDecoration? = null,
    textAlign: TextAlign? = null, lineHeight: TextUnit = TextUnit.Unspecified, overflow: TextOverflow = TextOverflow.Clip, softWrap: Boolean = true,
    maxLines: Int = Int.MAX_VALUE, minLines: Int = 1, style: TextStyle = LocalTextStyle.current,
) {
    val language = LocalLanguage.current
    val said = remember(text, language) { Spoken.of(text, language) }
    androidx.compose.material3.Text(
        text, if (said == null) modifier else modifier.semantics { contentDescription = said }, color, autoSize, fontSize, fontStyle, fontWeight, null, letterSpacing,
        textDecoration, textAlign, lineHeight, overflow, softWrap, maxLines, minLines, null, style,
    )
}

/** Lies over a read-only field, so the whole field opens its list, not only the small arrow. */
@Composable
fun BoxScope.FieldOpener(label: String, value: String, onClick: () -> Unit) =
    Box(Modifier.matchParentSize().clickable(role = Role.DropdownList, onClick = onClick).semantics { contentDescription = "$label: $value" })
