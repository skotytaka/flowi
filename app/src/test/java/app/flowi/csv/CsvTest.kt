package app.flowi.csv

import app.flowi.domain.csv.Csv
import app.flowi.domain.csv.CsvColumn
import app.flowi.domain.csv.CsvExport
import app.flowi.domain.csv.CsvExportOptions
import app.flowi.domain.csv.CsvImport
import app.flowi.domain.csv.CsvMapping
import app.flowi.domain.currency.MoneyConverter
import app.flowi.domain.model.Account
import app.flowi.domain.model.BudgetData
import app.flowi.domain.model.Category
import app.flowi.domain.model.CategoryMode
import app.flowi.domain.model.Money
import app.flowi.domain.model.Tag
import app.flowi.domain.model.Txn
import app.flowi.domain.model.TxnType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CsvTest {

    private val data = BudgetData(
        categories = listOf(Category(1, "", CategoryMode.UNALLOCATED, isUnallocated = true), Category(2, "Food", CategoryMode.MONTHLY), Category(3, "Coffee", CategoryMode.MONTHLY, parentId = 2)),
        txns = listOf(
            Txn(1, TxnType.EXPENSE, 3, "", Money(3_50), "Espresso; \"double\"", "2026-12-01", seq = 1, accountId = 1, tags = listOf(9), note = "two\nlines"),
            Txn(2, TxnType.INCOME, null, "Salary", Money(1000_00), "", "2026-12-02", seq = 2, accountId = 1),
            Txn(3, TxnType.EXPENSE, 2, "", Money(9_00), "=1+1", "2026-11-30", seq = 3, accountId = 1),
        ),
        accounts = listOf(Account(1, "Main", currency = "EUR")), tags = listOf(Tag(9, "trip")),
    )

    @Test fun `quotes, line breaks, doubled quotes and empty lines`() {
        assertEquals(listOf(listOf("a", "b;c", "d\"e"), listOf("1", "x\ny", "")), Csv.parse("a;\"b;c\";\"d\"\"e\"\r\n\r\n1;\"x\ny\";", ';'))
        assertEquals(listOf(listOf("a", "b")), Csv.parse(" a , b ", ','))
        assertEquals("a quote inside a word is a quote", listOf(listOf("5\" pipe", "x")), Csv.parse("5\" pipe,x", ','))
        assertEquals(1, Csv.parse("a\nb\nc", ',', 1).size)
    }

    @Test fun `finds the delimiter, the encoding and the start of the table`() {
        assertEquals(';', Csv.detectDelimiter("Date;Amount;Text\n01.12.2026;-1,50;Bread, milk\n02.12.2026;-2,50;Tea, sugar"))
        assertEquals('\t', Csv.detectDelimiter("a\tb\n1\t2"))
        assertEquals(2, Csv.firstTableRow(Csv.parse("Statement\nIBAN;SK00\nDate;Amount;Text\n1;2;3\n1;2;3", ';')))
        assertEquals("UTF-8", Csv.detectCharset("čaj, кава".toByteArray()))
        val old = "čaj ž".toByteArray(charset("windows-1250"))
        assertEquals("windows-1250", Csv.detectCharset(old))
        assertEquals("čaj ž", Csv.decode(old, "windows-1250"))
        assertEquals("a", Csv.decode("\uFEFFa".toByteArray(), "UTF-8"))
    }

    @Test fun `amounts and dates as they are written in different countries`() {
        listOf("-12,50" to -12_50L, "12,50-" to -12_50L, "(1.234,56)" to -1234_56L, "1 234,56 €" to 1234_56L, "+7" to 7_00L, "EUR −3,1" to -3_10L, "1'000,00" to 1000_00L)
            .forEach { (s, m) -> assertEquals(s, Money(m), CsvImport.amount(s, ',')) }
        assertEquals(Money(1234_56), CsvImport.amount("1,234.56", '.'))
        listOf("", "abc", "1,2,3", "--5", "5/6").forEach { assertNull(it, CsvImport.amount(it, ',')) }
        assertEquals(',', CsvImport.detectDecimal(listOf("1.234,56", "7", "8,1")))
        assertEquals('.', CsvImport.detectDecimal(listOf("1,234.56", "1,000")))
        assertEquals("2026-12-01", CsvImport.date("1.12.2026 14:03", "dd.MM.yyyy").toString())
        assertEquals("2026-12-01", CsvImport.date("2026-12-01T10:00:00", "yyyy-MM-dd").toString())
        assertNull("no 30 February", CsvImport.date("30.02.2026", "dd.MM.yyyy"))
        assertEquals("day first where both fit", "dd/MM/yyyy", CsvImport.detectDateFormat(listOf("01/02/2026", "03/04/2026")))
        assertEquals("MM/dd/yyyy", CsvImport.detectDateFormat(listOf("01/02/2026", "03/24/2026")))
        assertEquals("yyyyMMdd", CsvImport.detectDateFormat(listOf("20261201")))
        assertEquals("dd.MM.yy", CsvImport.detectDateFormat(listOf("01.12.26")))
    }

    private fun rows(s: String) = Csv.parse(s, Csv.detectDelimiter(s))

    @Test fun `guesses the columns and marks what is already there`() {
        val r = rows("Datum;Betrag;Währung;Beschreibung\n01.12.2026;-3,50;EUR;espresso;  \"double\"\n02.12.2026;1.000,00;EUR;Salary\n03.12.2026;-4,00;USD;Tea\n04.12.2026;x;EUR;Tea\nfoo;1;EUR;Tea\n05.12.2026;0,00;EUR;Tea")
        val m = CsvImport.guess(r, 1, 1)
        assertEquals(listOf(0, 1, 2, 3), listOf(m.date, m.amount, m.currency, m.description))
        assertEquals("dd.MM.yyyy" to ',', m.dateFormat to m.decimal)
        assertTrue(m.complete)
        val out = CsvImport.read(r, m, data, emptyMap())
        assertEquals(listOf(null, null, "csv_other_currency", "csv_bad_amount", "csv_bad_date", "csv_zero"), out.map { it.problem })
        assertEquals("the salary is already there", listOf(false, true), out.take(2).map { it.duplicate })
        assertEquals(TxnType.INCOME, out[1].draft!!.type)
        assertEquals("line in the file", 2, out[0].number)
    }

    @Test fun `the same line twice is a duplicate only as often as it is in Flowi`() {
        val r = rows("date,amount,description\n2026-12-01,-3.50,\"Espresso; \"\"double\"\"\"\n2026-12-01,-3.50,\"Espresso; \"\"double\"\"\"")
        assertEquals(listOf(true, false), CsvImport.read(r, CsvImport.guess(r, 1, 1), data, emptyMap()).map { it.duplicate })
    }

    @Test fun `separate columns for money out and in, and exports without a minus`() {
        val r = rows("date,debit,credit,text\n2026-12-05,5.00,,Bread\n2026-12-06,,7.00,Gift\n2026-12-07,-2.00,,Tea\n2026-12-08,1.00,1.00,Odd")
        val m = CsvImport.guess(r, 1, 1)
        assertTrue(m.twoColumns)
        val out = CsvImport.read(r, m, data, emptyMap())
        assertEquals(listOf(TxnType.EXPENSE to 5_00L, TxnType.INCOME to 7_00L, TxnType.EXPENSE to 2_00L), out.take(3).map { it.draft!!.type to it.draft.amount!!.minor })
        assertEquals("csv_both_amounts", out[3].problem)
        val card = rows("date,amount\n2026-12-05,5.00")
        assertEquals(TxnType.EXPENSE, CsvImport.read(card, CsvImport.guess(card, 1, 1).copy(positiveIsExpense = true), data, emptyMap()).single().draft!!.type)
    }

    @Test fun `texts get categories, suggested by name or by the last use`() {
        val r = rows("date,amount,description\n2026-12-05,-1,Lidl\n2026-12-06,-1,LIDL\n2026-12-07,-1,Coffee\n2026-12-08,-1,=1+1\n2026-12-08,50,Bonus")
        val m = CsvImport.guess(r, 1, 1)
        val g = CsvImport.groups(CsvImport.read(r, m, data, emptyMap()), data)
        assertEquals(listOf("lidl", "=1+1", "coffee"), g.map { it.key })
        assertEquals(listOf(null, 2L, 3L), g.map { it.suggestion })
        assertEquals(listOf(2L, 2L, 1L, 1L, null), CsvImport.read(r, m, data, mapOf("lidl" to 2L)).map { it.draft!!.categoryId })
    }

    private fun export(o: CsvExportOptions) =
        CsvExport.write(data, o, MoneyConverter.identity("EUR"), { it }) { id -> data.category(id)?.let { c -> data.category(c.parentId)?.let { "${it.name} › ${c.name}" } ?: c.name } ?: "" }

    @Test fun `an export is safe to open in a spreadsheet`() {
        val s = export(CsvExportOptions(columns = setOf(CsvColumn.DATE, CsvColumn.AMOUNT, CsvColumn.DESCRIPTION, CsvColumn.TAGS)))
        assertEquals("\uFEFFdate;amount;description;tags\r\n2026-11-30;-9,00;'=1+1;\r\n2026-12-01;-3,50;\"Espresso; \"\"double\"\"\";trip\r\n2026-12-02;1000,00;Salary;\r\n", s)
        assertEquals(1 + 2, Csv.parse(export(CsvExportOptions(from = "2026-12-01", commaDecimals = false)).removePrefix(Csv.BOM), ',').size)
    }

    @Test fun `an exported file comes back as the same entries`() {
        listOf(true, false).forEach { comma ->
            val r = rows(Csv.decode(export(CsvExportOptions(commaDecimals = comma)).toByteArray(), "UTF-8"))
            val m = CsvImport.guess(r, 1, 1)
            val out = CsvImport.read(r, m, data, CsvImport.groups(CsvImport.read(r, m, data, emptyMap()), data).mapNotNull { g -> g.suggestion?.let { g.key to it } }.toMap())
            assertEquals(3, out.count { it.duplicate })
            assertEquals(listOf(2L, 3L, null), out.map { it.draft!!.categoryId })
        }
    }

    @Test fun `nothing is read before the mapping is complete`() {
        assertEquals(false, CsvMapping(date = 0, amount = 1).complete)
        assertEquals(false, CsvMapping(date = 0, twoColumns = true, amount = 1, accountId = 1).complete)
        assertEquals(0, CsvImport.read(rows("a,b\n1,2"), CsvMapping(), data, emptyMap()).size)
    }
}
