package app.flowi.domain.smart

import app.flowi.domain.budget.normalizeDate
import app.flowi.domain.currency.Currencies
import app.flowi.domain.model.BudgetData
import app.flowi.domain.model.EntryDraft
import app.flowi.domain.model.Money
import app.flowi.domain.model.TxnType
import java.time.LocalDate
import java.util.Locale

/** An entry read from text or a receipt. Nothing is saved before the user has checked it. */
data class ReadEntry(
    val draft: EntryDraft,
    /** A currency was named that the chosen account does not have. */
    val otherCurrency: String? = null,
)

/** What was read: the entries and, for a receipt, the total printed on it. */
data class ReadResult(val entries: List<ReadEntry>, val total: Money? = null) {
    /** The parts of a receipt do not add up to its total. */
    val totalDiffers: Boolean get() = total != null && entries.isNotEmpty() && Money.sum(entries.map { it.draft.amount ?: Money.ZERO }) != total
}

/** Finds the account an entry belongs to. */
object EntryAccounts {
    /**
     * The named account; else one with the named [currency] (the default one
     * first); else the default one. The second value is the named currency
     * when the account has another one.
     */
    fun choose(data: BudgetData, name: String, currency: String?, default: Long?): Pair<Long?, String?> {
        val active = data.activeAccounts
        val byDefault = active.firstOrNull { it.id == default } ?: active.firstOrNull()
        val named = name.trim().takeIf { it.isNotEmpty() }?.let { n -> active.firstOrNull { it.name.equals(n, ignoreCase = true) } }
        val account = named
            ?: currency?.let { c -> byDefault?.takeIf { it.currency == c } ?: active.firstOrNull { it.currency == c } }
            ?: byDefault
        return account?.id to currency?.takeIf { it != account?.currency }
    }
}

/**
 * Reads entries without the internet: one per line (or ";"), each with an
 * amount, and if they are there a date word, an account, "#tags" and a
 * category name. Simple on purpose; the user checks the result.
 */
object LocalEntryParser {

    private class Words(vararg w: String) { val words: List<String> = w.toList() }

    private val today = Words("today", "dnes", "сьогодні", "heute", "اليوم", "今天")
    private val yesterday = Words("yesterday", "včera", "вчора", "учора", "gestern", "أمس", "امس", "昨天")
    private val beforeYesterday = Words("day before yesterday", "predvčerom", "позавчора", "vorgestern", "أول أمس", "前天")
    private val income = Words(
        "salary", "income", "received", "got paid", "зарплата", "зарплату", "дохід", "отримав", "отримала", "отримано",
        "výplata", "mzda", "príjem", "gehalt", "lohn", "einnahme", "erhalten", "راتب", "دخل", "استلمت", "工资", "收入", "收到",
    )
    private val currencyWords = mapOf(
        "USD" to listOf("$", "usd", "dollar", "dollars", "долар", "долари", "доларів", "دولار", "美元"),
        "EUR" to listOf("€", "eur", "euro", "euros", "євро", "يورو", "欧元"),
        "UAH" to listOf("₴", "uah", "hryvnia", "hryvnias", "грн", "гривня", "гривні", "гривень", "هريفنيا", "格里夫纳"),
        "GBP" to listOf("£", "gbp", "pound", "pounds", "фунт", "фунтів", "pfund", "جنيه", "英镑"),
        "PLN" to listOf("zł", "zl", "pln", "zloty", "złoty", "злотих", "زلوتي", "兹罗提"),
        "CZK" to listOf("kč", "czk", "koruna", "korun", "крон", "kronen", "كرونة", "克朗"),
        "IDR" to listOf("rp", "idr", "rupiah", "рупій", "روبية", "卢比"),
    )

    private const val SPACES = " \u00A0\u202F"
    // "1 234,56", "1.234,56", "12.5", "300"; not a part of a date like 21.12.2026
    private val number = Regex("(?<![\\d.,/-])\\d{1,3}(?:[$SPACES.,]\\d{3})+(?:[.,]\\d{1,2})?(?![\\d/-]|[.,]\\d)|(?<![\\d.,/-])\\d+(?:[.,]\\d{1,2})?(?![\\d/-]|[.,]\\d)")
    private val dates = Regex("(?<!\\d)(?:\\d{4}-\\d{1,2}-\\d{1,2}|\\d{1,2}[./]\\d{1,2}[./]\\d{4}|\\d{1,2}\\.\\d{1,2}\\.?)(?!\\d)")

    fun parse(text: String, data: BudgetData, today: LocalDate, defaultAccount: Long?): ReadResult =
        ReadResult(text.split('\n', ';').mapNotNull { line(it, data, today, defaultAccount) })

    private fun line(raw: String, data: BudgetData, today: LocalDate, defaultAccount: Long?): ReadEntry? {
        var s = asciiDigits(raw).trim()
        if (s.isEmpty()) return null

        // the amount first where it has a currency next to it, so "2 coffees 7 €" is 7
        val currencyHit = currencyWords.entries.firstNotNullOfOrNull { (code, words) ->
            words.firstNotNullOfOrNull { w -> findWord(s, w)?.let { code to it } }
        }
        val numbers = number.findAll(s).mapNotNull { m -> amount(m.value)?.takeIf { it.isPositive }?.let { m.range to it } }.toList()
        val shortDate = dates.findAll(s).firstOrNull { m -> m.value.count { it == '.' } == 2 || m.value.contains('-') || m.value.contains('/') }
        val usable = numbers.filter { (r, _) -> shortDate == null || r.last < shortDate.range.first || r.first > shortDate.range.last }
        if (usable.isEmpty()) return null
        val (range, amount) = currencyHit?.let { (_, c) -> usable.minByOrNull { (r, _) -> minOf(kotlin.math.abs(r.last - c.first), kotlin.math.abs(r.first - c.last)) } }
            ?: usable.last()

        var isIncome = income.words.any { findWord(s, it) != null } || s.getOrNull(range.first - 1) == '+'
        val date = shortDate?.let { readDate(it.value, today) }
            ?: when {
                beforeYesterday.words.any { findWord(s, it) != null } -> today.minusDays(2)
                yesterday.words.any { findWord(s, it) != null } -> today.minusDays(1)
                else -> today
            }

        // cut out what was understood; what is left is the description
        val cuts = ArrayList<IntRange>()
        cuts += (if (s.getOrNull(range.first - 1) in listOf('+', '-', '−')) range.first - 1 else range.first)..range.last
        currencyHit?.let { cuts += it.second }
        shortDate?.let { cuts += it.range }
        (beforeYesterday.words + yesterday.words + LocalEntryParser.today.words).forEach { w -> findWord(s, w)?.let { r -> if (cuts.none { it.overlaps(r) }) cuts += r } }
        val tags = ArrayList<Long>()
        Regex("#([\\p{L}\\p{N}_-]+)").findAll(s).forEach { m ->
            data.tags.firstOrNull { it.name.equals(m.groupValues[1], ignoreCase = true) }?.let { tags += it.id; cuts += m.range }
        }
        val accountHit = data.activeAccounts.sortedByDescending { it.name.length }.firstNotNullOfOrNull { a ->
            findWord(s, a.name)?.takeIf { r -> cuts.none { it.overlaps(r) } }?.let { a to it }
        }
        accountHit?.let { cuts += it.second }
        s = s.filterIndexed { i, _ -> cuts.none { i in it } }.replace(Regex("\\s+"), " ").trim(' ', ',', '.', ':', '-', '–', '—', '·')

        val category = if (isIncome) null else category(s, data)
        if (category != null) isIncome = false
        val (account, other) = EntryAccounts.choose(data, accountHit?.first?.name ?: "", currencyHit?.first, defaultAccount)
        val description = if (category != null && s.equals(category.second, ignoreCase = true)) "" else s
        return ReadEntry(
            EntryDraft(if (isIncome) TxnType.INCOME else TxnType.EXPENSE, amount, category?.first, account, description, date.toString(), tags = tags.distinct()), other,
        )
    }

    /** By name (subcategories first: they are more exact), else as the last expense with the same description. */
    private fun category(text: String, data: BudgetData): Pair<Long, String>? {
        val words = text.lowercase(Locale.ROOT).split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }
        val named = data.spendable.sortedWith(compareByDescending<app.flowi.domain.model.Category> { it.isChild }.thenByDescending { it.name.length })
        named.firstOrNull { findWord(text, it.name) != null }?.let { return it.id to it.name }
        // "їжу" / "їжа", "Lebensmittel" / "Lebensmitteln": same beginning
        named.firstOrNull { c ->
            val stem = c.name.lowercase(Locale.ROOT).takeIf { it.length >= 4 && ' ' !in it }?.let { it.take(maxOf(4, it.length - 2)) }
            stem != null && words.any { it.startsWith(stem) && it.length <= stem.length + 4 }
        }?.let { return it.id to it.name }
        val same = data.expenses.filter { text.isNotEmpty() && it.description.trim().equals(text, ignoreCase = true) }
            .maxWithOrNull(compareBy({ it.date }, { it.seq })) ?: return null
        return data.category(same.categoryId)?.takeIf { !it.isArchived }?.let { it.id to it.name }
    }

    private fun IntRange.overlaps(o: IntRange) = first <= o.last && o.first <= last

    /** [word] as a whole word (scripts without spaces: anywhere). */
    private fun findWord(s: String, word: String): IntRange? {
        if (word.isBlank()) return null
        val spaced = word.none { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.HAN } && word.any { it.isLetter() }
        var i = s.indexOf(word, ignoreCase = true)
        while (i >= 0) {
            val end = i + word.length
            // a digit may touch a unit ("5eur"), a letter may not
            if (!spaced || (s.getOrNull(i - 1)?.isLetter() != true && s.getOrNull(end)?.isLetter() != true)) return i until end
            i = s.indexOf(word, i + 1, ignoreCase = true)
        }
        return null
    }

    private fun readDate(s: String, today: LocalDate): LocalDate? {
        val parts = s.trim('.').split('.', '/', '-').mapNotNull { it.toIntOrNull() }
        return runCatching {
            when {
                parts.size != 3 -> null
                parts[0] > 31 -> LocalDate.of(parts[0], parts[1], parts[2])
                else -> LocalDate.of(parts[2], parts[1], parts[0])
            }
        }.getOrNull()?.takeIf { it.year in today.year - 50..today.year + 5 }
    }

    /** "1 234,56" and "1.234,56" → 1234.56; "12,5" → 12.50; "1.234" → 1234. */
    fun amount(text: String): Money? {
        val s = text.filter { it !in SPACES }
        val last = s.indexOfLast { it == '.' || it == ',' }
        val decimals = if (last < 0) 0 else s.length - last - 1
        val plain = if (last >= 0 && decimals in 1..2) s.take(last).filter { it.isDigit() } + "." + s.drop(last + 1) else s.filter { it.isDigit() }
        return Money.parse(plain)
    }

    /** Arabic-Indic digits → 0-9. */
    fun asciiDigits(s: String): String = buildString {
        s.forEach { c -> if (c.isDigit()) append(Character.digit(c, 10)) else if (c == '٫') append('.') else append(c) }
    }
}

/** Strict reading of what an AI provider returned: every value is checked against the user's own data. */
object ReadEntryCheck {
    /** The fields of one entry as they came back, all text. */
    data class Raw(
        val type: String, val amount: String, val currency: String, val category: String, val account: String,
        val description: String, val date: String, val tags: List<String>,
    )

    private val decimal = Regex("\\d{1,10}(\\.\\d{1,2})?")

    fun money(s: String): Money? = s.trim().takeIf { decimal.matches(it) }?.let { Money.parse(it) }?.takeIf { it.isPositive }

    /** Null when the type or amount is not usable; an unknown category, account, tag, currency or date is dropped. */
    fun entry(r: Raw, data: BudgetData, today: LocalDate, defaultAccount: Long?): ReadEntry? {
        val type = when (r.type.trim().lowercase(Locale.ROOT)) { "expense" -> TxnType.EXPENSE; "income" -> TxnType.INCOME; else -> return null }
        val amount = money(r.amount) ?: return null
        val category = if (type == TxnType.INCOME) null else categoryId(r.category, data)
        val currency = r.currency.trim().uppercase(Locale.ROOT).takeIf { Currencies.isSupported(it) }
        val (account, other) = EntryAccounts.choose(data, r.account, currency, defaultAccount)
        val date = normalizeDate(r.date)?.let { LocalDate.parse(it) }?.takeIf { it.year in today.year - 50..today.year + 5 } ?: today
        val tags = r.tags.mapNotNull { n -> data.tags.firstOrNull { it.name.equals(n.trim().removePrefix("#"), ignoreCase = true) }?.id }.distinct()
        return ReadEntry(EntryDraft(type, amount, category, account, r.description.replace(Regex("\\s+"), " ").trim().take(200), date.toString(), tags = tags), other)
    }

    private fun categoryId(name: String, data: BudgetData): Long? {
        val n = name.substringAfterLast(" / ").trim()
        return data.spendable.firstOrNull { it.name.equals(n, ignoreCase = true) }?.id
    }
}
