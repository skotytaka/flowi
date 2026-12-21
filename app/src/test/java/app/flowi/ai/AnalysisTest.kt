package app.flowi.ai

import app.flowi.data.ai.AiAnswerException
import app.flowi.data.ai.AiProtocol
import app.flowi.data.ai.AnalysisProtocol
import app.flowi.data.ai.Tone
import app.flowi.domain.model.BudgetData
import app.flowi.domain.model.Money
import app.flowi.domain.model.Txn
import app.flowi.domain.model.TxnType
import app.flowi.ui.stats.MonthFacts
import app.flowi.ui.stats.plainText
import app.flowi.ui.strings.kT
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
class AnalysisTest {
    private val answer = """{"verdict":"You are on track.","status":"good",
        "month":[{"text":"Food is ahead.","tone":"watch"},{"text":" ","tone":"bad"}],"patterns":[],
        "forecast":[{"text":"About 120 € left.","tone":"odd"}],"tips":[{"title":"Skip one delivery","text":"Saves 20 €."}]}"""

    @Test fun `the parts of an answer are read, unusable ones left out`() {
        listOf(answer, "```json\n$answer\n```").forEach {
            val a = AnalysisProtocol.read(it)
            assertEquals("You are on track.", a.verdict)
            assertEquals(Tone.GOOD, a.tone)
            assertEquals(listOf(Tone.WATCH), a.month.map { f -> f.tone })
            assertTrue(a.patterns.isEmpty())
            assertEquals(Tone.NEUTRAL, a.forecast.single().tone)
            assertEquals("Skip one delivery", a.tips.single().title)
        }
    }

    @Test fun `plain text is still shown, broken or empty JSON is an error`() {
        assertEquals("Just text", AnalysisProtocol.read(" Just text ").verdict)
        assertThrows(AiAnswerException::class.java) { AnalysisProtocol.read("{\"verdict\":\"cut of") }
        assertThrows(AiAnswerException::class.java) { AnalysisProtocol.read("{}") }
    }

    @Test fun `the copied text has every part`() {
        val text = plainText(AnalysisProtocol.read(answer), kT.getValue("en"))
        listOf("You are on track.", "This month\n- Food is ahead.", "- About 120 € left.", "1. Skip one delivery: Saves 20 €.").forEach { assertTrue(it, it in text) }
        assertFalse("What stands out" in text)
    }

    /** Strict schemas need every field required and nothing else allowed, at every level. */
    @Test fun `the schema is strict`() {
        fun check(o: JSONObject) {
            if (o.optString("type") == "object") {
                assertFalse(o.getBoolean("additionalProperties"))
                val p = o.getJSONObject("properties")
                assertEquals(p.keys().asSequence().toSet(), o.getJSONArray("required").let { a: JSONArray -> (0 until a.length()).map { a.getString(it) } }.toSet())
                p.keys().forEach { check(p.getJSONObject(it)) }
            }
            o.optJSONObject("items")?.let { check(it) }
        }
        check(AnalysisProtocol.schema())
    }

    @Test fun `the question names the language and keeps the data apart`() {
        val p = AnalysisProtocol.prompt("uk", "FOOD 12")
        assertTrue("Ukrainian" in p)
        assertTrue("<data>\nFOOD 12\n</data>" in p)
        val body = AiProtocol.call("claude", "k", p, schema = AnalysisProtocol.schema(), effort = "medium").body
        assertEquals("medium", body.getJSONObject("output_config").getString("effort"))
        assertEquals("low", AiProtocol.call("openai", "k", p, schema = AnalysisProtocol.schema()).body.getString("reasoning_effort"))
    }

    @Test fun `the figures of the month follow the reset day`() {
        fun txn(id: Long, type: TxnType, amount: Long, date: String) = Txn(id, type, null, "", Money(amount), "", date = date, accountId = 1)
        val data = BudgetData(txns = listOf(
            txn(1, TxnType.INCOME, 1000_00, "2026-12-10"), txn(2, TxnType.EXPENSE, 50_00, "2026-12-09"), txn(3, TxnType.EXPENSE, 30_00, "2026-12-20"),
        ))
        assertEquals(MonthFacts(Money(1000_00), Money(30_00), 12, 31), MonthFacts.of(data, 10, LocalDate.of(2026, 12, 21)))
    }
}
