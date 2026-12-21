package app.flowi.domain.csv

import app.flowi.domain.currency.MoneyConverter
import app.flowi.domain.model.BudgetData
import app.flowi.domain.model.Money
import app.flowi.domain.model.Txn

enum class CsvColumn(val key: String) {
    DATE("date"), TYPE("csv_type"), AMOUNT("amount"), CURRENCY("csv_currency"), IN_MAIN("csv_in_main"), ACCOUNT("account"), CATEGORY("category"),
    DESCRIPTION("description"), NOTE("note"), TAGS("tags"), PLACE("place");
}

data class CsvExportOptions(
    /** ISO dates, both included; "" = no limit. */
    val from: String = "",
    val to: String = "",
    val columns: Set<CsvColumn> = CsvColumn.entries.toSet(),
    val transfers: Boolean = false,
    /** "12,50" with ";" between columns, as spreadsheets in most of Europe expect; else "12.50" with ",". */
    val commaDecimals: Boolean = true,
)

/** Every entry as a table. Expenses are negative, so the column can be added up. */
object CsvExport {

    /** [label] translates a column or type key; [category] names a category. */
    fun write(data: BudgetData, o: CsvExportOptions, conv: MoneyConverter, label: (String) -> String, category: (Long?) -> String): String {
        val delimiter = if (o.commaDecimals) ';' else ','
        val columns = CsvColumn.entries.filter { it in o.columns }
        fun number(m: Money?) = Csv.Raw(m?.toBigDecimal()?.toPlainString()?.let { if (o.commaDecimals) it.replace('.', ',') else it } ?: "")
        fun currency(account: Long?) = data.account(account)?.currency ?: conv.main
        fun inside(date: String) = (o.from.isEmpty() || date >= o.from) && (o.to.isEmpty() || date <= o.to)
        val tags = data.tags.associate { it.id to it.name }

        class Line(val date: String, val order: Long, val cells: List<Any>)
        fun line(date: String, order: Long, type: String, amount: Money, account: Long?, cat: String, text: String, note: String, t: Txn?): Line {
            val cur = currency(account)
            return Line(date, order, columns.map { c ->
                when (c) {
                    CsvColumn.DATE -> date
                    CsvColumn.TYPE -> label(type)
                    CsvColumn.AMOUNT -> number(amount)
                    CsvColumn.CURRENCY -> cur
                    CsvColumn.IN_MAIN -> number(conv.toMain(amount.abs(), cur, date)?.let { if (amount.isNegative) -it else it })
                    CsvColumn.ACCOUNT -> data.account(account)?.name ?: ""
                    CsvColumn.CATEGORY -> cat
                    CsvColumn.DESCRIPTION -> text
                    CsvColumn.NOTE -> note
                    CsvColumn.TAGS -> t?.tags?.mapNotNull { tags[it] }?.joinToString(", ") ?: ""
                    CsvColumn.PLACE -> t?.place ?: ""
                }
            })
        }

        val lines = data.txns.filter { inside(it.date) }.map { t ->
            if (t.isIncome) line(t.date, t.seq, "csv_income", t.amount, t.accountId, "", t.source, t.note, t)
            else line(t.date, t.seq, "csv_expense", -t.amount, t.accountId, category(t.categoryId), t.description, t.note, t)
        } + if (!o.transfers) emptyList() else data.transfers.filter { inside(it.date) }.flatMap { tr ->
            listOf(
                line(tr.date, Long.MAX_VALUE - 1, "csv_transfer", -tr.fromAmount, tr.fromAccountId, "", "", tr.note, null),
                line(tr.date, Long.MAX_VALUE, "csv_transfer", tr.toAmount, tr.toAccountId, "", "", tr.note, null),
            )
        }
        return buildString {
            append(Csv.BOM)   // spreadsheets then read it as UTF-8
            append(Csv.line(columns.map { c -> label(c.key).let { if (c == CsvColumn.IN_MAIN) it.replace("{currency}", conv.main) else it } }, delimiter))
            lines.sortedWith(compareBy({ it.date }, { it.order })).forEach { append(Csv.line(it.cells, delimiter)) }
        }
    }
}
