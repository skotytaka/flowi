package app.flowi.smart

import app.flowi.data.ai.AiAnswerException
import app.flowi.data.ai.AiProtocol
import app.flowi.domain.model.Account
import app.flowi.domain.model.BudgetData
import app.flowi.domain.model.Category
import app.flowi.domain.model.CategoryMode
import app.flowi.domain.model.EntryDraft
import app.flowi.domain.model.Money
import app.flowi.domain.model.Tag
import app.flowi.domain.model.Txn
import app.flowi.domain.model.TxnType
import app.flowi.domain.smart.LocalEntryParser
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDate

/** Entries from typed or spoken text and from receipts: the offline parser, and what is sent to and accepted from a provider. */
@RunWith(RobolectricTestRunner::class)
class SmartEntryTest {

    private val today = LocalDate.parse("2026-12-21")
    private fun cat(id: Long, name: String, parent: Long? = null, archived: Long = 0) =
        Category(id, name, CategoryMode.MONTHLY, parentId = parent, archivedAt = archived)

    private val data = BudgetData(
        categories = listOf(Category(1, "__unallocated__", CategoryMode.UNALLOCATED, isUnallocated = true), cat(2, "Food"), cat(3, "Coffee", 2),
            cat(4, "Продукти"), cat(5, "Taxi", archived = 9), cat(6, "Lebensmittel")),
        txns = listOf(Txn(1, TxnType.EXPENSE, 6, "", Money(9_99), "Lidl", "2026-12-01"), Txn(2, TxnType.INCOME, null, "Secret boss", Money(1234_56), "", "2026-12-01")),
        accounts = listOf(Account(1, "Main", currency = "EUR"), Account(2, "Wise", currency = "USD")),
        tags = listOf(Tag(7, "trip")),
    )

    private fun read(s: String): EntryDraft? = LocalEntryParser.parse(s, data, today, 1).entries.singleOrNull()?.draft
    private fun expense(amount: Long, cat: Long?, text: String = "", date: String = "2026-12-21", account: Long = 1, tags: List<Long> = emptyList()) =
        EntryDraft(TxnType.EXPENSE, Money(amount), cat, account, text, date, tags = tags)

    @Test fun `reads amount, category and day in several languages`() {
        assertEquals(expense(3_50, 3, date = "2026-12-20"), read("coffee 3.50 yesterday"))
        assertEquals(expense(250_00, 4, date = "2026-12-19").copy(accountId = 1), read("Продукти 250 позавчора"))
        assertEquals(expense(45_00, 4, "купив продуктів", date = "2026-12-20"), read("купив продуктів 45 вчора"))
        assertEquals(expense(12_99, 6, date = "2026-12-20"), read("Lebensmittel 12,99 € gestern"))
        assertEquals(expense(7_00, null, "قهوة", date = "2026-12-20"), read("قهوة ٧ أمس"))
        assertEquals(expense(30_00, null, "午饭", date = "2026-12-20"), read("昨天午饭30"))
    }

    @Test fun `finds the right number`() {
        assertEquals(Money(7_00), read("2 coffees 7€")!!.amount)
        assertEquals(Money(1234_56), read("Rent 1 234,56")!!.amount)
        assertEquals(Money(1234_56), read("Rent 1.234,56 eur")!!.amount)
        assertEquals(expense(20_00, 2, date = "2026-12-05"), read("Food 05.12.2026 20"))
        assertNull(read("coffee"))
        assertNull(read("coffee 0"))
        assertEquals(2, LocalEntryParser.parse("coffee 3\nbread 2; ", data, today, 1).entries.size)
    }

    @Test fun `account by name or currency, tags, income and last used category`() {
        assertEquals(expense(5_00, 3, account = 2), read("coffee \$5"))
        assertEquals(expense(5_00, 3, account = 2, tags = listOf(7)), read("coffee 5 wise #trip"))
        assertEquals("PLN", LocalEntryParser.parse("coffee 5 zł", data, today, 1).entries.single().otherCurrency)
        assertEquals(EntryDraft(TxnType.INCOME, Money(900_00), null, 1, "Salary", "2026-12-21"), read("Salary 900"))
        assertEquals(TxnType.INCOME, read("+50 gift")!!.type)
        assertEquals("same description as before", 6L, read("lidl 20")!!.categoryId)
        assertNull("archived", read("taxi 9")!!.categoryId)
    }

    @Test fun `only names go to the provider`() {
        val p = AiProtocol.entryPrompt(data, "EUR", today, "coffee 3")
        listOf("Food / Coffee", "Main (EUR)", "Wise (USD)", "trip", "2026-12-21", "coffee 3").forEach { assertTrue(it, it in p) }
        listOf("Secret boss", "1234", "9.99", "Lidl", "Taxi").forEach { assertFalse(it, it in p) }
        val schema = AiProtocol.entrySchema().toString()
        listOf("Coffee", "Main", "trip").forEach { assertFalse(it, it in schema) }
    }

    @Test fun `each provider gets its own request`() {
        val schema = AiProtocol.entrySchema()
        val g = AiProtocol.call("gemini", "K", "P", "IMG", schema)
        assertTrue(g.url.endsWith("gemini-3.5-flash-lite:generateContent"))
        assertFalse("the key is never in the address", "K" in g.url.substringAfterLast('/'))
        assertEquals("application/json", g.body.getJSONObject("generationConfig").getString("responseMimeType"))
        assertEquals("IMG", g.body.getJSONArray("contents").getJSONObject(0).getJSONArray("parts").getJSONObject(0).getJSONObject("inlineData").getString("data"))
        val o = AiProtocol.call("openai", "K", "P", "IMG", schema)
        assertEquals("Bearer K", o.headers["Authorization"])
        assertTrue(o.body.getJSONObject("response_format").getJSONObject("json_schema").getBoolean("strict"))
        val c = AiProtocol.call("claude", "K", "P", "IMG", schema)
        assertEquals("json_schema", c.body.getJSONObject("output_config").getJSONObject("format").getString("type"))
        assertEquals("image", c.body.getJSONArray("messages").getJSONObject(0).getJSONArray("content").getJSONObject(0).getString("type"))
        listOf("gemini", "openai", "claude").forEach { p ->
            val plain = AiProtocol.call(p, "K", "P").body
            listOf("generationConfig", "response_format", "output_config").forEach { assertFalse(plain.has(it)) }
        }
    }

    @Test fun `answers skip thinking and report refusals and cut-offs`() {
        assertEquals("hi", AiProtocol.answer("claude", """{"stop_reason":"end_turn","content":[{"type":"thinking","thinking":""},{"type":"text","text":"hi"}]}"""))
        assertEquals("hi", AiProtocol.answer("openai", """{"choices":[{"finish_reason":"stop","message":{"content":"hi"}}]}"""))
        assertEquals("hi", AiProtocol.answer("gemini", """{"candidates":[{"finishReason":"STOP","content":{"parts":[{"text":"x","thought":true},{"text":"hi"}]}}]}"""))
        listOf(
            "claude" to """{"stop_reason":"refusal","content":[]}""",
            "claude" to """{"stop_reason":"max_tokens","content":[{"type":"text","text":"{"}]}""",
            "openai" to """{"choices":[{"finish_reason":"stop","message":{"content":null,"refusal":"no"}}]}""",
            "gemini" to """{"promptFeedback":{"blockReason":"SAFETY"}}""",
        ).forEach { (p, r) -> assertThrows(AiAnswerException::class.java) { AiProtocol.answer(p, r) } }
    }

    private fun entry(vararg f: Pair<String, Any>) = JSONObject(
        mapOf("type" to "expense", "amount" to "3.50", "currency" to "", "category" to "", "account" to "", "description" to "x", "date" to "2026-12-20",
            "tags" to emptyList<String>()) + f
    ).toString()
    private fun check(vararg entries: String, total: String = "") =
        AiProtocol.readEntries("""{"entries":[${entries.joinToString(",")}],"total":"$total"}""", data, today, 1)

    @Test fun `an answer is checked against the user's own data`() {
        val ok = check(entry("category" to "Food / Coffee", "account" to "Wise (USD)", "tags" to listOf("Trip", "nope"))).entries.single()
        assertEquals(expense(3_50, 3, "x", "2026-12-20", 2, listOf(7)), ok.draft)
        assertNull("invented category", check(entry("category" to "Gambling")).entries.single().draft.categoryId)
        assertNull("archived category", check(entry("category" to "Taxi")).entries.single().draft.categoryId)
        assertEquals("2026-12-21", check(entry("date" to "soon")).entries.single().draft.date)
        assertEquals("GBP", check(entry("currency" to "gbp")).entries.single().otherCurrency)
        assertEquals("different capitals are fine", 1, check(entry("type" to "Expense")).entries.size)
        listOf("-5", "0", "1e9", "12.345", "abc", "", "99999999999").forEach { assertEquals(it, 0, check(entry("amount" to it)).entries.size) }
        assertEquals("a number instead of text is not accepted", 0, check(entry("amount" to 3.5)).entries.size)
        assertEquals(0, check(entry("type" to "transfer")).entries.size)
        assertThrows(AiAnswerException::class.java) { AiProtocol.readEntries("sorry", data, today, 1) }
        assertThrows(AiAnswerException::class.java) { AiProtocol.readEntries("{}", data, today, 1) }
    }

    @Test fun `a receipt that does not add up is noticed`() {
        assertTrue(check(entry(), entry(), total = "8.00").totalDiffers)
        assertFalse(check(entry(), entry(), total = "7.00").totalDiffers)
        assertFalse(check(entry()).totalDiffers)
    }
}
