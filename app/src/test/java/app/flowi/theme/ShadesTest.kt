package app.flowi.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import app.flowi.ui.theme.kThemes
import app.flowi.ui.theme.shades
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class ShadesTest {
    @Test fun `every theme has ten shades of its own that can be told apart and seen on a card`() {
        kThemes.forEach { (name, th) ->
            val all = th.shades()
            assertEquals(name, 10, all.size)
            assertEquals(name, th.accent, all.first())
            all.forEachIndexed { i, a ->
                val (hi, lo) = listOf(a.luminance(), th.cardBg.luminance()).sortedDescending()
                assertTrue("$name $i on a card: ${(hi + 0.05f) / (lo + 0.05f)}", (hi + 0.05f) / (lo + 0.05f) > 1.7f)
                all.drop(i + 1).forEach { b -> assertTrue("$name $i", distance(a, b) > 0.12f) }
            }
        }
    }

    private fun distance(a: Color, b: Color) = abs(a.red - b.red) + abs(a.green - b.green) + abs(a.blue - b.blue)
}
