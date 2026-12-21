package app.flowi.domain.csv

import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/** Reading and writing comma-separated files (RFC 4180), with other separators too. */
object Csv {
    const val BOM = "\uFEFF"
    val DELIMITERS = listOf(',', ';', '\t', '|')

    /** Encodings a file can be read with; the first ones are tried on their own. */
    val CHARSETS = listOf("UTF-8", "windows-1250", "windows-1251", "windows-1252", "UTF-16LE")

    /** By its byte order mark, else UTF-8 when the bytes are valid UTF-8, else the Central European one. */
    fun detectCharset(b: ByteArray): String = when {
        b.size >= 2 && b[0] == 0xFF.toByte() && b[1] == 0xFE.toByte() -> "UTF-16LE"
        runCatching {
            Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(b))
        }.isSuccess -> "UTF-8"
        else -> "windows-1250"
    }

    fun decode(b: ByteArray, charset: String): String = String(b, Charset.forName(charset)).removePrefix(BOM)

    /**
     * The records of [text]. A quoted field may contain the delimiter, line
     * breaks and doubled quotes. Empty lines are left out. Stops after
     * [limit] records.
     */
    fun parse(text: String, delimiter: Char, limit: Int = Int.MAX_VALUE): List<List<String>> {
        val out = ArrayList<List<String>>()
        var row = ArrayList<String>()
        val f = StringBuilder()
        var quoted = false
        var wasQuoted = false
        var i = 0
        fun endField() { row += if (wasQuoted) f.toString() else f.toString().trim(); f.setLength(0); wasQuoted = false }
        fun endRow() { endField(); if (row.any { it.isNotBlank() }) out += row; row = ArrayList() }
        while (i < text.length && out.size < limit) {
            val c = text[i]
            when {
                quoted && c == '"' && text.getOrNull(i + 1) == '"' -> { f.append('"'); i++ }
                quoted && c == '"' -> quoted = false
                quoted -> f.append(c)
                c == '"' && f.isBlank() -> { f.setLength(0); quoted = true; wasQuoted = true }
                c == delimiter -> endField()
                c == '\r' -> { if (text.getOrNull(i + 1) == '\n') i++; endRow() }
                c == '\n' -> endRow()
                wasQuoted && c.isWhitespace() -> {}
                else -> f.append(c)
            }
            i++
        }
        if (out.size < limit && (f.isNotEmpty() || row.isNotEmpty())) endRow()
        return out
    }

    /** The delimiter that splits most of the first lines into the same number (more than one) of columns. */
    fun detectDelimiter(text: String): Char = DELIMITERS.maxByOrNull { d ->
        val rows = parse(text.take(20_000), d, 30)
        val (columns, times) = rows.groupingBy { it.size }.eachCount().filterKeys { it > 1 }.maxByOrNull { it.value * 100 + it.key }?.toPair() ?: (0 to 0)
        times * 100 + columns
    } ?: ','

    private fun <K, V> Map.Entry<K, V>.toPair() = key to value

    /** Where the table starts: lines above it (a title, an account number) have fewer columns. */
    fun firstTableRow(rows: List<List<String>>): Int {
        val usual = rows.take(50).groupingBy { it.size }.eachCount().maxByOrNull { it.value * 100 + it.key }?.key ?: return 0
        return rows.indexOfFirst { it.size == usual }.coerceAtLeast(0)
    }

    /**
     * One line. A text that a spreadsheet would run as a formula gets an
     * apostrophe in front (see [plainText]); amounts are passed as [Raw].
     */
    fun line(cells: List<Any>, delimiter: Char): String = cells.joinToString(delimiter.toString(), postfix = "\r\n") { c ->
        val s = if (c is Raw) c.value else c.toString().let { if (it.isNotEmpty() && it[0] in FORMULA) "'$it" else it }
        if (s.any { it == delimiter || it == '"' || it == '\n' || it == '\r' } || s != s.trim()) "\"" + s.replace("\"", "\"\"") + "\"" else s
    }

    /** A number written as it is. */
    @JvmInline value class Raw(val value: String)

    private const val FORMULA = "=+-@\t\r"

    /** Takes the apostrophe of [line] off again. */
    fun plainText(s: String): String = if (s.length > 1 && s[0] == '\'' && s[1] in FORMULA) s.drop(1) else s
}
