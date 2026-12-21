package app.flowi.csv

import app.flowi.data.ai.AiAnswerException
import app.flowi.data.ai.CsvTidy
import app.flowi.domain.csv.Csv
import app.flowi.domain.csv.CsvImport
import app.flowi.domain.model.Account
import app.flowi.domain.model.BudgetData
import app.flowi.domain.model.Category
import app.flowi.domain.model.CategoryMode
import app.flowi.domain.model.Money
import app.flowi.domain.model.TxnType
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class CsvTidyTest {

    private val data = BudgetData(
        categories = listOf(
            Category(1, "", CategoryMode.UNALLOCATED, isUnallocated = true), Category(2, "Food", CategoryMode.MONTHLY), Category(3, "Other", CategoryMode.MONTHLY, parentId = 2),
            Category(4, "Car", CategoryMode.MONTHLY), Category(5, "Other", CategoryMode.MONTHLY, parentId = 4),
        ),
        accounts = listOf(Account(1, "Main", currency = "EUR")),
    )

    private fun entry(line: Int, date: String, amount: String, description: String = "", category: String = "", currency: String = "EUR") =
        JSONObject().put("line", line).put("date", date).put("amount", amount).put("currency", currency).put("description", description).put("category", category)
    private fun answer(vararg e: JSONObject) = JSONObject().put("entries", JSONArray(e.toList())).toString()
    private fun lines(vararg s: String) = s.mapIndexed { i, l -> CsvTidy.Line(i + 1, l.split(';')) }

    @Test fun `an amount that is not in the line is never used`() {
        val l = lines("3 Dec;Market 12,50 EUR;out", "4 Dec;1 234,56;in", "5 Dec;1.000;out", "6 Dec;٣٫٥٠;out", "7 Dec;8,00;out", "Total;99,00;")
        val p = CsvTidy.read(
            answer(
                entry(1, "2026-12-03", "-12.50"), entry(2, "2026-12-04", "1234.56", category = "Food"), entry(3, "2026-12-05", "-1000.00"),
                entry(4, "2026-12-06", "-3.50"), entry(5, "2026-12-07", "-8.10"), entry(77, "2026-12-07", "-8.00"),
            ), l,
        )
        assertEquals(listOf(-12_50L, 1234_56L, -1000_00L, -3_50L), p.entries.map { it.amount.minor })
        assertEquals("income has no category", "", p.entries[1].category)
        assertEquals("the changed amount and the total are reported", listOf(5, 6), p.leftOut.map { it.number })
    }

    @Test fun `bad dates, zero amounts and a second entry for a line are left out`() {
        val p = CsvTidy.read(answer(entry(1, "03.12.2026", "-1"), entry(2, "2026-12-04", "0"), entry(3, "2026-12-05", "-3"), entry(3, "2026-12-06", "-3")), lines("a;1", "b;0", "c;3"))
        assertEquals(listOf("2026-12-05"), p.entries.map { it.date })
        assertEquals(listOf(1, 2), p.leftOut.map { it.number })
        assertThrows(AiAnswerException::class.java) { CsvTidy.read("Sorry, I cannot", lines("a;1")) }
        assertThrows(AiAnswerException::class.java) { CsvTidy.read("{\"entries\":[{\"li", lines("a;1")) }
    }

    @Test fun `the prepared table is read without any question`() {
        val p = CsvTidy.read(
            answer(entry(1, "2026-12-03", "-12.50", "Market, \"Old\" town", "Car / Other"), entry(2, "2026-12-04", "900", "Salary"), entry(3, "2026-12-05", "-2", "=1+1", "Food / Other")),
            lines("x;12,50", "y;900", "z;2"),
        )
        val bytes = CsvTidy.csv(p.entries).toByteArray()
        val text = Csv.decode(bytes, Csv.detectCharset(bytes))
        val rows = Csv.parse(text, Csv.detectDelimiter(text))
        val m = CsvImport.guess(rows, 1, 1)
        assertTrue(m.complete)
        val chosen = CsvImport.groups(CsvImport.read(rows, m, data, emptyMap()), data).mapNotNull { g -> g.suggestion?.let { g.key to it } }.toMap()
        val out = CsvImport.read(rows, m, data, chosen).map { it.draft!! }
        assertEquals(listOf(TxnType.EXPENSE, TxnType.INCOME, TxnType.EXPENSE), out.map { it.type })
        assertEquals(listOf(Money(12_50), Money(900_00), Money(2_00)), out.map { it.amount })
        assertEquals(listOf("Market, \"Old\" town", "Salary", "=1+1"), out.map { it.text })
        assertEquals("the right one of two with the same name", listOf(5L, null, 3L), out.map { it.categoryId })
    }

    @Test fun `every line is in exactly one batch and the prompt has the columns and categories`() {
        val rows = Csv.parse("Statement\nDate;Amount;Text\n" + (1..95).joinToString("\n") { "%02d.12.2026;-1,00;Shop | %d".format(it % 28 + 1, it) }, ';')
        val t = CsvTidy.table(rows)
        assertEquals((1..97).toList(), t.batches.flatten().map { it.number })
        assertEquals("dd.MM.yyyy", t.dateFormat)
        val last = CsvTidy.prompt(t, 2, data)
        assertTrue(last.contains("Date | Amount | Text"))
        assertTrue(last.contains("Food / Other"))
        assertTrue(last.contains("97: "))
        assertFalse(last.contains("\n80: "))
        assertEquals(CsvTidy.MAX_LINES, CsvTidy.table(List(1500) { listOf("a", "b") }).batches.sumOf { it.size })
    }

    @Test fun `an answer from another AI can be pasted with its code marks`() {
        assertEquals(CsvTidy.EXAMPLE, CsvTidy.pasted("Here it is:\n```csv\n${CsvTidy.EXAMPLE}\n```\nAnything else?"))
        assertEquals(CsvTidy.EXAMPLE, CsvTidy.pasted("\n${CsvTidy.EXAMPLE}\n"))
        assertEquals("", CsvTidy.pasted("  "))
        val rows = Csv.parse(CsvTidy.EXAMPLE, Csv.detectDelimiter(CsvTidy.EXAMPLE))
        assertEquals("the example itself imports", listOf(null, null), CsvImport.read(rows, CsvImport.guess(rows, 1, 1), data, emptyMap()).map { it.problem })
        assertTrue(CsvTidy.ownPrompt(data).contains(CsvTidy.HEADER))
    }
}
