package app.flowi.ui.stats

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import app.flowi.ui.components.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import app.flowi.ui.icons.FlowiIcons
import androidx.compose.material3.Icon
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flowi.domain.insight.Change
import app.flowi.domain.insight.InsightsData
import app.flowi.domain.insight.MonthComparison
import app.flowi.domain.insight.MonthTotals
import app.flowi.domain.model.BudgetData
import app.flowi.domain.model.Money
import app.flowi.ui.accounts.inCurrency
import app.flowi.ui.components.fill
import app.flowi.ui.components.shown
import app.flowi.ui.components.signed
import app.flowi.ui.entry.catPath
import app.flowi.ui.strings.plural
import app.flowi.ui.strings.Formats
import app.flowi.ui.strings.t
import app.flowi.ui.theme.AppThemeData
import app.flowi.ui.theme.kBad
import app.flowi.ui.theme.kGood
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** "Dec", or "25 Dec" when the budget month does not start on the 1st. */
fun monthLabel(start: LocalDate, lang: String): String =
    start.format(DateTimeFormatter.ofPattern(if (start.dayOfMonth == 1) "LLL" else "d MMM", Formats.locale(lang)))

private fun dayLabel(d: LocalDate, lang: String): String = d.format(DateTimeFormatter.ofPattern("d MMM", Formats.locale(lang)))

/** Month against month, the last months, and what stands out. Nothing here leaves the phone. */
@Composable
fun InsightCards(x: InsightsData, data: BudgetData, raw: BudgetData, lang: String, th: AppThemeData, tr: Map<String, String>, sym: String) {
    x.comparison?.let { ComparisonCard(it, data, th, tr, sym) }
    if (x.trend.size > 1) TrendCard(x.trend, lang, th, tr, sym)
    if (x.hasNotes) NotesCard(x, data, raw, lang, th, tr, sym)
}

@Composable
private fun InsightCard(title: String, th: AppThemeData, content: @Composable ColumnScope.() -> Unit) {
    Card(
        Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = th.cardBg),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, color = th.fg, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            content()
        }
    }
}

@Composable
private fun changeText(c: Change, sym: String): String =
    (if (c.difference.isNegative) c.difference.abs().signed("−", sym) else c.difference.signed("+", sym)) + (c.percent?.let { " (${if (it > 0) "+" else if (it < 0) "−" else ""}${Math.abs(it)}%)" } ?: "")

/** More spending is not good news, less is; no change is neutral. */
private fun changeColor(c: Change, th: AppThemeData): Color = when {
    c.difference.isPositive -> kBad
    c.difference.isNegative -> kGood
    else -> th.fg
}

@Composable
private fun ComparisonCard(c: MonthComparison, data: BudgetData, th: AppThemeData, tr: Map<String, String>, sym: String) {
    var all by rememberSaveable { mutableStateOf(false) }
    InsightCard(t(tr, "ins_compare"), th) {
        Text(t(tr, "ins_compare_note").replace("{n}", "${c.days}"), color = th.fg.copy(alpha = 0.6f), fontSize = 12.sp, lineHeight = 16.sp)
        ChangeRow(t(tr, "ins_total"), c.total, th, tr, sym, bold = true)
        c.categories.take(if (all) c.categories.size else 4).forEach { ChangeRow(catPath(data, it.categoryId, tr), it, th, tr, sym) }
        if (c.categories.size > 4) TextButton(onClick = { all = !all }) { Text(t(tr, if (all) "ins_less" else "ins_more"), color = th.accent) }
        Text(t(tr, "ins_before_whole").fill("amount", c.beforeWholeMonth.shown(sym)), color = th.fg.copy(alpha = 0.6f), fontSize = 12.sp, lineHeight = 16.sp)
    }
}

@Composable
private fun ChangeRow(name: String, c: Change, th: AppThemeData, tr: Map<String, String>, sym: String, bold: Boolean = false) {
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
        Text(name, color = th.fg, fontSize = 14.sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Medium)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                t(tr, "ins_was_now").fill("before", c.before.shown(sym)).fill("now", c.now.shown(sym)),
                color = th.fg.copy(alpha = 0.7f), fontSize = 12.sp, lineHeight = 16.sp, modifier = Modifier.weight(1f),
            )
            Text(changeText(c, sym), color = changeColor(c, th), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f, fill = false))
        }
    }
}

@Composable
private fun TrendCard(months: List<MonthTotals>, lang: String, th: AppThemeData, tr: Map<String, String>, sym: String) {
    val top = months.maxOf { maxOf(it.income.minor, it.spent.minor) }.coerceAtLeast(1)
    InsightCard(t(tr, "ins_trend").replace("{n}", "${months.size}"), th) {
        months.reversed().forEachIndexed { i, m ->
            Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    monthLabel(m.start, lang) + if (i == 0) " · " + t(tr, "ins_running") else "",
                    color = th.fg, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                )
                Bar(t(tr, "income_lbl"), m.income, top, kGood, th, sym)
                Bar(t(tr, "expenses_lbl"), m.spent, top, kBad, th, sym)
            }
        }
    }
}

@Composable
private fun Bar(label: String, amount: Money, top: Long, color: Color, th: AppThemeData, sym: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = th.fg.copy(alpha = 0.7f), fontSize = 12.sp, modifier = Modifier.weight(1f, fill = false))
        Text(amount.shown(sym), color = th.fg, fontSize = 12.sp)
    }
    Box(Modifier.fillMaxWidth().height(6.dp).background(th.fg.copy(alpha = 0.08f), RoundedCornerShape(3.dp))) {
        val part = (amount.minor.toFloat() / top).coerceIn(0f, 1f)
        if (part > 0f) Box(Modifier.fillMaxWidth(part).height(6.dp).background(color, RoundedCornerShape(3.dp)))
    }
}

@Composable
private fun NotesCard(x: InsightsData, data: BudgetData, raw: BudgetData, lang: String, th: AppThemeData, tr: Map<String, String>, sym: String) {
    @Composable fun note(icon: ImageVector, text: String) = Row(Modifier.fillMaxWidth().heightIn(min = 24.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(icon, null, tint = th.accent, modifier = Modifier.size(19.dp))
        Text(text, color = th.fg, fontSize = 13.sp, lineHeight = 19.sp, modifier = Modifier.weight(1f))
    }
    InsightCard(t(tr, "ins_notes"), th) {
        if (x.biggest.isNotEmpty()) {
            val list = ArrayList<String>()
            for (b in x.biggest) list += "{c} {a}".fill("c", catPath(data, b.categoryId, tr)).fill("a", b.now.shown(sym))
            note(FlowiIcons.Podium, t(tr, "ins_biggest").replace("{list}", list.joinToString(" · ")))
        }
        x.unusual.forEach { u ->
            val name = u.txn.description.trim().ifEmpty { catPath(data, u.txn.categoryId, tr) }
            note(FlowiIcons.Warning, t(tr, "ins_unusual").fill("amount", u.txn.amount.shown(sym)).fill("usual", u.usual.shown(sym)).fill("name", name).fill("date", u.txn.date))
        }
        x.raised.forEach { r ->
            val cur = raw.account(r.txn.accountId)?.currency
            val name = r.txn.description.trim().ifEmpty { catPath(data, r.txn.categoryId, tr) }
            note(FlowiIcons.Invest, t(tr, "ins_raised").fill("before", if (cur != null) r.before.inCurrency(cur) else r.before.shown(sym))
                .fill("now", if (cur != null) r.txn.amount.inCurrency(cur) else r.txn.amount.shown(sym)).fill("name", name))
        }
        x.longestStreak?.let { s ->
            note(FlowiIcons.Leaf, plural(tr, "ins_streak", s.days).fill("from", dayLabel(s.from, lang)).fill("to", dayLabel(s.to, lang)))
        }
        Text(t(tr, "ins_local"), color = th.fg.copy(alpha = 0.55f), fontSize = 11.sp, lineHeight = 15.sp)
    }
}
