package app.flowi.ui

import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import app.flowi.FlowiApplication
import app.flowi.ui.settings.ApiKeyField
import app.flowi.ui.stats.AnalysisContent
import app.flowi.ui.stats.AnalysisState
import app.flowi.ui.stats.StatsViewModel
import app.flowi.ui.strings.kT
import app.flowi.ui.theme.kThemes
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class KeyAndRetryTest {
    @get:Rule val rule = createComposeRule()
    private val tr = kT.getValue("en")
    private val th = kThemes.getValue("matcha")

    @Test fun `a key is saved only by the button and then shown as saved without its text`() {
        var saved by mutableStateOf("")
        rule.setContent { ApiKeyField(saved, th, tr) { saved = it } }
        rule.onNode(hasText("Save key") and hasClickAction()).assertIsNotEnabled()
        rule.onNode(hasSetTextAction()).performTextInput(" sk-test-0123456789abcd ")
        rule.waitForIdle()
        assertEquals("", saved)
        rule.onNode(hasText("Save key") and hasClickAction()).assertIsEnabled().performClick()
        rule.waitForIdle()
        assertEquals("sk-test-0123456789abcd", saved)
        rule.onNode(hasText("Key saved")).assertExists()
        rule.onNode(hasText("sk-test", substring = true)).assertDoesNotExist()
        // editing and cancelling keeps the key
        rule.onNode(hasContentDescription("Edit")).performClick()
        rule.onNode(hasText("Cancel") and hasClickAction()).performClick()
        rule.waitForIdle()
        assertEquals("sk-test-0123456789abcd", saved)
        rule.onNode(hasContentDescription("Delete")).performClick()
        rule.waitForIdle()
        assertEquals("", saved)
        rule.onNode(hasText("Save key")).assertExists()
    }

    @Test fun `every failure offers another try`() {
        var state by mutableStateOf<AnalysisState>(AnalysisState.Failed("ai_no_key", null))
        var runs = 0
        rule.setContent { AnalysisContent(state, null, "Claude", th, tr, "€", onRun = { runs++ }, onAgain = {}) }
        listOf("ai_no_key", "ai_err_key", "ai_err_net", null).forEachIndexed { i, reason ->
            state = AnalysisState.Failed(reason, null)
            rule.waitForIdle()
            rule.onNode(hasText(tr.getValue("retry")) and hasClickAction()).performClick()
            rule.waitForIdle()
            assertEquals(i + 1, runs)
        }
    }

    @Test fun `without a key the analysis fails, can run again and starts fresh when opened again`() {
        val vm = StatsViewModel(ApplicationProvider.getApplicationContext<FlowiApplication>().container)
        repeat(2) {
            vm.analyze("€")
            assertEquals(AnalysisState.Loading, vm.analysis.value)
            // nothing is drawn here, so the main thread has to be moved on by hand
            val until = System.currentTimeMillis() + 10_000
            while (vm.analysis.value == AnalysisState.Loading && System.currentTimeMillis() < until) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(10) }
            assertEquals(AnalysisState.Failed("ai_no_key", null), vm.analysis.value)
        }
        vm.openAnalysis()
        assertEquals(AnalysisState.Intro, vm.analysis.value)
    }
}
