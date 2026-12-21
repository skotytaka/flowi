package app.flowi.ui.dialogs

import app.flowi.ui.components.AmountMasker
import app.flowi.ui.components.LocalLanguage
import app.flowi.ui.components.LocalHideAmounts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import app.flowi.data.legacy.LEGACY_UNALLOCATED
import app.flowi.data.legacy.MigrationReport
import app.flowi.domain.model.Money
import app.flowi.ui.strings.plural
import app.flowi.ui.strings.t
import app.flowi.ui.theme.AppThemeData
import app.flowi.ui.theme.kGood
import app.flowi.ui.theme.kWarn

/**
 * Shown once after 0.9.7 data was migrated or imported: counts, totals, and
 * every place where a stored total was replaced by the sum of the entries.
 */
@Composable
fun MigrationReportDialog(
    report: MigrationReport,
    sym: String,
    th: AppThemeData,
    tr: Map<String, String>,
    onDismiss: () -> Unit
) {
    // "old → new", pointing the reading direction
    val arrow = if (LocalLayoutDirection.current == LayoutDirection.Rtl) "←" else "→"
    val hide = LocalHideAmounts.current
    val language = LocalLanguage.current
    fun m(minor: Long) = AmountMasker.text(Money(minor), sym, hide, language)
    fun name(n: String) = if (n == LEGACY_UNALLOCATED) t(tr, "unallocated") else n

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(t(tr, "report_title"), color = th.fg, fontWeight = FontWeight.Bold) },
        text = {
            Column(
                Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    listOf(plural(tr, "count_incomes", report.incomes), plural(tr, "count_expenses", report.expenses), plural(tr, "count_categories", report.categories)).joinToString(" · "),
                    color = th.fg, fontSize = 14.sp
                )
                Text(
                    t(tr, "report_totals")
                        .replace("{income}", m(report.incomeTotalMinor))
                        .replace("{expenses}", m(report.expenseTotalMinor)),
                    color = th.fg, fontSize = 14.sp
                )
                if (!report.hasDifferences) {
                    Text(t(tr, "report_no_diff"), color = kGood, fontSize = 14.sp)
                }
                if (report.changedCategories.isNotEmpty() || report.totalMoneyChanged) {
                    Text(t(tr, "report_changed_header"), color = kWarn, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    if (report.totalMoneyChanged) {
                        Text(
                            "${t(tr, "report_total_money")}: ${m(report.cachedTotalMoneyMinor)} $arrow ${m(report.incomeTotalMinor)}",
                            color = th.fg, fontSize = 13.sp
                        )
                    }
                    report.changedCategories.forEach {
                        Text(
                            "${name(it.name)}: ${m(it.cachedMinor)} $arrow ${m(it.entriesMinor)}",
                            color = th.fg, fontSize = 13.sp
                        )
                    }
                }
                if (report.archivedCategories.isNotEmpty()) {
                    Text(
                        t(tr, "report_archived").replace("{names}", report.archivedCategories.joinToString(", ")),
                        color = th.fg.copy(alpha = 0.8f), fontSize = 13.sp
                    )
                }
                if (report.roundedAmounts > 0) {
                    Text(
                        plural(tr, "report_rounded", report.roundedAmounts),
                        color = th.fg.copy(alpha = 0.8f), fontSize = 13.sp
                    )
                }
                if (report.unreadableDates.isNotEmpty()) {
                    Text(
                        t(tr, "report_bad_dates").replace("{dates}", report.unreadableDates.joinToString(", ")),
                        color = th.fg.copy(alpha = 0.8f), fontSize = 13.sp
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(t(tr, "ok"), color = th.accent, fontWeight = FontWeight.SemiBold)
            }
        },
        containerColor = th.cardBg,
        shape = RoundedCornerShape(24.dp)
    )
}
