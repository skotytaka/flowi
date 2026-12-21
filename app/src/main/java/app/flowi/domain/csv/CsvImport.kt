package app.flowi.domain.csv

import app.flowi.domain.model.BudgetData
import app.flowi.domain.model.EntryDraft
import app.flowi.domain.model.Money
import app.flowi.domain.model.TxnType
import java.math.BigDecimal
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.util.Locale

/** Which column is what, and how dates and amounts are written. Column numbers start at 0. */
data class CsvMapping(
    val firstRow: Int = 0,
    val hasHeader: Boolean = true,
    val date: Int? = null,
    /** One column for all amounts, or null with [debit] and [credit]. */
    val amount: Int? = null,
    val debit: Int? = null,
    val credit: Int? = null,
    val twoColumns: Boolean = false,
    val description: Int? = null,
    val category: Int? = null,
    val currency: Int? = null,
    val dateFormat: String = CsvImport.DATE_FORMATS.first(),
    val decimal: Char = '.',
    /** One amount column where spending is written without a minus. */
    val positiveIsExpense: Boolean = false,
    val accountId: Long? = null,
    /** Expenses whose text is not in the category list go here. */
    val otherCategory: Long? = null,
) {
    val complete: Boolean get() = date != null && accountId != null && if (twoColumns) debit != null || credit != null else amount != null
}

/** One line of the file after reading. */
data class CsvRow(
    /** Position in the file's records, starting at 1. */
    val number: Int,
    val draft: EntryDraft?,
    /** What the category was looked up with. */
    val key: String,
    /** Translation key of what is wrong; such a line cannot be imported. */
    val problem: String?,
    /** An entry with this date, amount and description is already there. */
    val duplicate: Boolean,
)

object CsvImport {
    const val MAX_ROWS = 20_000
    const val MAX_BYTES = 10 * 1024 * 1024

    val DATE_FORMATS = listOf("yyyy-MM-dd", "dd.MM.yyyy", "dd/MM/yyyy", "MM/dd/yyyy", "dd-MM-yyyy", "yyyy/MM/dd", "yyyyMMdd", "dd.MM.yy")

    /** [s] in [format]; one-digit days and months are fine, a time after the date is ignored. */
    fun date(s: String, format: String): LocalDate? {
        val day = s.trim().removeSuffix(".").let { if (it.length > 8) it.substringBefore('T').substringBefore(' ') else it }
        // "." and "/" formats without leading zeros; compact ones need every digit
        val pattern = (if (format == "yyyyMMdd") format else format.replace("dd", "d").replace("MM", "M")).replace("yyyy", "uuuu").replace("yy", "uu")
        return runCatching { LocalDate.parse(day, DateTimeFormatter.ofPattern(pattern, Locale.ROOT).withResolverStyle(ResolverStyle.STRICT)) }
            .getOrNull()?.takeIf { it.year in 1950..2100 }
    }

    /**
     * The format that reads most of [samples], if it reads at least two of
     * three (a file may have a line with totals); day before month where
     * both fit equally.
     */
    fun detectDateFormat(samples: List<String>): String? {
        val l = samples.filter { it.isNotBlank() }
        val (format, hits) = DATE_FORMATS.map { f -> f to l.count { date(it, f) != null } }.maxByOrNull { it.second } ?: return null
        return format.takeIf { hits > 0 && hits * 3 >= l.size * 2 }
    }

    /** Signed cents; "-12,50", "12,50-", "(12.50)", "1 234,56 €". Null when it is not an amount. */
    fun amount(s: String, decimal: Char): Money? {
        val t = s.replace('−', '-').trim()
        val negative = t.startsWith("(") && t.endsWith(")") || t.count { it == '-' } == 1 && t.filter { !it.isLetter() && !it.isWhitespace() }.let { it.startsWith("-") || it.endsWith("-") }
        val digits = t.filter { it.isDigit() || it == decimal }
        // whatever else is there must be a sign, a currency or a thousands separator
        val rest = t.filter { !it.isDigit() && it != decimal && it !in " \u00A0\u202F'’.,()+-" && !it.isLetter() && Character.getType(it) != Character.CURRENCY_SYMBOL.toInt() }
        if (digits.none { it.isDigit() } || digits.count { it == decimal } > 1 || rest.isNotEmpty() || t.count { it == '-' } > 1) return null
        return runCatching {
            val m = BigDecimal(digits.replace(decimal, '.').trimEnd('.').ifEmpty { "0" }).setScale(2, java.math.RoundingMode.HALF_UP).movePointRight(2).longValueExact()
            Money(if (negative) -m else m)
        }.getOrNull()?.takeIf { Money.inRange(it.minor) }
    }

    /** ',' or '.', from where the last one or two digits are cut off. */
    fun detectDecimal(samples: List<String>): Char {
        val votes = samples.mapNotNull { s -> s.filter { it.isDigit() || it == '.' || it == ',' }.let { d -> d.lastOrNull { !it.isDigit() }?.takeIf { sep -> d.length - d.lastIndexOf(sep) - 1 in 1..2 } } }
        return if (votes.count { it == ',' } > votes.count { it == '.' }) ',' else '.'
    }

    // General words for a column, not any bank's own format.
    private val dateWords = listOf("date", "datum", "dátum", "дата", "التاريخ", "تاريخ", "日期")
    private val amountWords = listOf("amount", "betrag", "suma", "čiastka", "сума", "المبلغ", "مبلغ", "金额")
    private val debitWords = listOf("debit", "výdaj", "výber", "odchádz", "soll", "withdrawal", "витрат", "списан", "مدين", "支出")
    private val creditWords = listOf("credit", "vklad", "príjem", "prichádz", "haben", "deposit", "зарахув", "надходж", "دائن", "收入")
    private val descriptionWords = listOf("description", "beschreibung", "verwendungszweck", "popis", "poznámka", "опис", "призначення", "details", "text", "memo", "الوصف", "说明", "描述")
    private val categoryWords = listOf("category", "kategorie", "kategória", "категорія", "الفئة", "类别")
    private val currencyWords = listOf("currency", "währung", "mena", "валюта", "العملة", "币种", "货币")

    /** A first guess the user can change. */
    fun guess(rows: List<List<String>>, accountId: Long?, otherCategory: Long?): CsvMapping {
        val first = Csv.firstTableRow(rows)
        val head = rows.getOrNull(first) ?: return CsvMapping(accountId = accountId, otherCategory = otherCategory)
        val hasHeader = head.none { c -> DATE_FORMATS.any { date(c, it) != null } }
        val body = rows.drop(first + if (hasHeader) 1 else 0).take(200)
        fun column(i: Int) = body.mapNotNull { it.getOrNull(i) }.filter { it.isNotBlank() }
        fun named(words: List<String>, taken: Set<Int?> = emptySet()) = if (!hasHeader) null else
            words.firstNotNullOfOrNull { w -> head.indices.firstOrNull { it !in taken && head[it].lowercase(Locale.ROOT).contains(w) } }
        val date = named(dateWords)?.takeIf { detectDateFormat(column(it)) != null } ?: head.indices.firstOrNull { detectDateFormat(column(it)) != null }
        val currency = named(currencyWords)
        val amount = named(amountWords, setOf(date, currency))
        val debit = named(debitWords, setOf(date, amount, currency))
        val credit = named(creditWords, setOf(date, amount, debit, currency))
        val two = amount == null && debit != null && credit != null
        val category = named(categoryWords, setOf(date, amount))
        val description = named(descriptionWords, setOf(date, amount, category, currency))
        val samples = if (two) column(debit) + column(credit) else amount?.let { column(it) }.orEmpty()
        return CsvMapping(
            first, hasHeader, date, amount, debit, credit, two, description, category, currency,
            date?.let { detectDateFormat(column(it)) } ?: DATE_FORMATS.first(), detectDecimal(samples), false, accountId, otherCategory,
        )
    }

    /** The lines of the table without the ones above it and its header. */
    fun body(rows: List<List<String>>, m: CsvMapping): List<List<String>> = rows.drop(m.firstRow + if (m.hasHeader) 1 else 0)

    private fun norm(s: String) = s.trim().replace(Regex("\\s+"), " ").lowercase(Locale.ROOT)

    /**
     * Reads every line with [m]. [categories]: what the user chose for a
     * text. Lines that are already in Flowi (same date, amount and
     * description) are marked; when the file has the same line twice and
     * Flowi has it once, only the first is.
     */
    fun read(rows: List<List<String>>, m: CsvMapping, data: BudgetData, categories: Map<String, Long>): List<CsvRow> {
        val account = data.account(m.accountId) ?: return emptyList()
        val existing = HashMap<Triple<String, Long, String>, Int>()
        data.txns.forEach { t ->
            val k = Triple(t.date, if (t.isIncome) t.amount.minor else -t.amount.minor, norm(if (t.isIncome) t.source else t.description))
            existing[k] = (existing[k] ?: 0) + 1
        }
        val skipped = m.firstRow + if (m.hasHeader) 1 else 0
        return body(rows, m).mapIndexed { i, r ->
            val number = skipped + i + 1
            fun cell(c: Int?) = c?.let { r.getOrNull(it) }?.let { Csv.plainText(it.trim()) } ?: ""
            val text = cell(m.description).replace(Regex("\\s+"), " ")
            val key = if (m.category != null) cell(m.category) else text
            fun bad(why: String) = CsvRow(number, null, key, why, false)
            val date = date(cell(m.date), m.dateFormat) ?: return@mapIndexed bad("csv_bad_date")
            val signed = if (m.twoColumns) {
                val out = cell(m.debit).takeIf { it.isNotEmpty() }?.let { amount(it, m.decimal) ?: return@mapIndexed bad("csv_bad_amount") }?.abs() ?: Money.ZERO
                val inn = cell(m.credit).takeIf { it.isNotEmpty() }?.let { amount(it, m.decimal) ?: return@mapIndexed bad("csv_bad_amount") }?.abs() ?: Money.ZERO
                if (!out.isZero && !inn.isZero) return@mapIndexed bad("csv_both_amounts")
                inn - out
            } else (amount(cell(m.amount), m.decimal) ?: return@mapIndexed bad("csv_bad_amount")).let { if (m.positiveIsExpense) -it else it }
            if (signed.isZero) return@mapIndexed bad("csv_zero")
            val cur = cell(m.currency).uppercase(Locale.ROOT)
            if (cur.isNotEmpty() && cur != account.currency) return@mapIndexed bad("csv_other_currency")
            val income = signed.isPositive
            val k = Triple(date.toString(), signed.minor, norm(if (income) text.ifBlank { "N/A" } else text))
            val left = existing[k] ?: 0
            if (left > 0) existing[k] = left - 1
            CsvRow(
                number,
                EntryDraft(if (income) TxnType.INCOME else TxnType.EXPENSE, signed.abs(), if (income) null else categories[norm(key)] ?: m.otherCategory, account.id, text, date.toString()),
                key, null, left > 0,
            )
        }
    }

    /** Texts of expenses with how often they appear, most frequent first, and the category Flowi suggests. */
    data class TextGroup(val key: String, val label: String, val count: Int, val suggestion: Long?)

    fun groups(rows: List<CsvRow>, data: BudgetData): List<TextGroup> {
        val lastUse = data.expenses.filter { data.category(it.categoryId)?.isArchived == false }.sortedWith(compareBy({ it.date }, { it.seq })).associate { norm(it.description) to it.categoryId }
        return rows.filter { it.draft?.type == TxnType.EXPENSE && it.key.isNotBlank() }.groupBy { norm(it.key) }.map { (k, l) ->
            val name = k.substringAfterLast('›').substringAfterLast(" / ").trim()
            // the whole path first: two categories may each have a subcategory of the same name
            val path = k.split('›', '/').joinToString("/") { it.trim() }
            val match = data.spendable.firstOrNull { c -> data.category(c.parentId)?.let { "${norm(it.name)}/${norm(c.name)}" } == path } ?: data.spendable.firstOrNull { norm(it.name) == name }
            TextGroup(k, l.first().key, l.size, match?.id ?: lastUse[k])
        }.sortedWith(compareByDescending<TextGroup> { it.count }.thenBy { it.key })
    }
}
