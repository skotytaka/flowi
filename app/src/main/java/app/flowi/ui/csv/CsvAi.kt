package app.flowi.ui.csv

import android.content.ClipData
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flowi.data.ai.CsvTidy
import app.flowi.data.ai.aiErrorHintKey
import app.flowi.data.ai.kAiProviders
import app.flowi.ui.budget.BudgetViewModel
import app.flowi.ui.components.AlertDialog
import app.flowi.ui.components.Text
import app.flowi.ui.components.fill
import app.flowi.ui.icons.FlowiIcons
import app.flowi.ui.strings.t
import app.flowi.ui.theme.AppThemeData
import app.flowi.ui.theme.kWarn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
private fun Panel(icon: ImageVector, title: String, th: AppThemeData, content: @Composable () -> Unit) = Column(
    Modifier.fillMaxWidth().background(th.accent.copy(alpha = 0.10f), RoundedCornerShape(16.dp)).padding(14.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp),
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(icon, null, tint = th.accent, modifier = Modifier.size(20.dp))
        Text(title, color = th.fg, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
    }
    content()
}

@Composable
private fun Note(text: String, th: AppThemeData) = Text(text, color = th.fg.copy(alpha = 0.75f), fontSize = 13.sp, lineHeight = 19.sp)

@Composable
private fun Warn(text: String) = Text(text, color = kWarn, fontSize = 13.sp, lineHeight = 18.sp)

/**
 * Offers to have [rows] rewritten by the AI provider. Batches that came back
 * are kept, so another try after a failure goes on where it stopped.
 */
@Composable
fun CsvAiCard(
    rows: List<List<String>>, vm: BudgetViewModel, th: AppThemeData, tr: Map<String, String>, busy: Boolean, onBusy: (Boolean) -> Unit,
    /** The new table, and the lines of the old one that are not in it. */ onDone: (ByteArray, List<CsvTidy.Line>) -> Unit,
) {
    val settings by vm.settings.collectAsState()
    val provider = kAiProviders[settings.aiProvider] ?: settings.aiProvider
    val scope = rememberCoroutineScope()
    var hasKey by remember { mutableStateOf<Boolean?>(null) }
    var parts by remember(rows) { mutableStateOf(emptyList<CsvTidy.Part>()) }
    var error by remember(rows) { mutableStateOf<String?>(null) }
    var asking by remember { mutableStateOf(false) }
    var job by remember { mutableStateOf<Job?>(null) }
    val total = minOf(rows.size, CsvTidy.MAX_LINES)
    LaunchedEffect(Unit) { hasKey = vm.hasAiKey() }

    fun start() {
        onBusy(true)
        error = null
        job = scope.launch {
            val table = withContext(Dispatchers.Default) { CsvTidy.table(rows) }
            while (parts.size < table.batches.size) {
                vm.tidyCsv(table, parts.size).onSuccess { parts = parts + it }.onFailure { e ->
                    error = t(tr, aiErrorHintKey(e) ?: "smart_failed")
                    onBusy(false)
                    return@launch
                }
            }
            val entries = parts.flatMap { it.entries }
            val left = parts.flatMap { it.leftOut }
            onBusy(false)
            if (entries.isEmpty()) { parts = emptyList(); error = t(tr, "csv_ai_nothing") }
            else onDone(CsvTidy.csv(entries).toByteArray(), left)
        }
    }

    Panel(FlowiIcons.Spark, t(tr, "csv_ai_title"), th) {
        if (busy) {
            val done = minOf(parts.size * CsvTidy.BATCH, total)
            Note(t(tr, "csv_ai_progress").fill("provider", provider).fill("done", "$done").fill("total", "$total"), th)
            LinearProgressIndicator(
                progress = { if (total == 0) 0f else done / total.toFloat() }, color = th.accent, trackColor = th.fg.copy(alpha = 0.12f),
                modifier = Modifier.fillMaxWidth(),
            )
            TextButton(onClick = { job?.cancel(); onBusy(false) }) { Text(t(tr, "cancel"), color = th.accent) }
        } else {
            Note(t(tr, "csv_ai_text").fill("provider", provider), th)
            if (rows.size > CsvTidy.MAX_LINES) Warn(t(tr, "csv_ai_limit").fill("n", "${CsvTidy.MAX_LINES}"))
            error?.let { Warn(it) }
            if (hasKey == false) Warn(t(tr, "ai_no_key"))
            CsvButton(
                if (error != null) t(tr, "retry") else t(tr, "csv_ai_start").fill("provider", provider), true, th,
                Modifier.fillMaxWidth(), enabled = hasKey == true,
            ) { scope.launch { if (vm.csvAiAllowed()) start() else asking = true } }
        }
    }
    if (asking) AlertDialog(
        onDismissRequest = { asking = false },
        title = { Text(t(tr, "smart_consent_title").fill("provider", provider), color = th.fg, fontWeight = FontWeight.Bold) },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) { CsvConsentText(provider, th, tr) } },
        confirmButton = {
            TextButton(onClick = { asking = false; vm.allowCsvAi(); start() }) { Text(t(tr, "smart_consent_yes"), color = th.accent, fontWeight = FontWeight.SemiBold) }
        },
        dismissButton = { TextButton(onClick = { asking = false }) { Text(t(tr, "cancel"), color = th.fg.copy(alpha = 0.6f)) } },
        containerColor = th.cardBg, shape = RoundedCornerShape(24.dp),
    )
}

/** Says exactly what leaves the phone and who gets it. */
@Composable
fun CsvConsentText(provider: String, th: AppThemeData, tr: Map<String, String>) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Text(t(tr, "csv_ai_consent").fill("provider", provider), color = th.fg, fontSize = 14.sp, lineHeight = 20.sp)
    Text(t(tr, "csv_ai_consent_names"), color = th.fg, fontSize = 14.sp, lineHeight = 20.sp)
    Note(t(tr, "csv_ai_consent_not"), th)
}

/** After the AI: how much became entries and which lines did not. */
@Composable
fun CsvAiNotice(entries: Int, leftOut: List<CsvTidy.Line>, th: AppThemeData, tr: Map<String, String>, onOriginal: () -> Unit) {
    var all by remember(leftOut) { mutableStateOf(false) }
    Panel(FlowiIcons.Check, t(tr, "csv_ai_done").fill("n", "$entries").fill("m", "${leftOut.size}"), th) {
        Note(t(tr, "csv_ai_check"), th)
        leftOut.take(if (all) CsvTidy.MAX_LINES else 3).forEach {
            Text("${it.number}: ${it.text.take(160)}", color = th.fg.copy(alpha = 0.75f), fontSize = 11.sp, lineHeight = 15.sp)
        }
        if (leftOut.size > 3) TextButton(onClick = { all = !all }) { Text(t(tr, if (all) "ins_less" else "ins_more") + " (${leftOut.size})", color = th.accent) }
        TextButton(onClick = onOriginal) { Text(t(tr, "csv_ai_original"), color = th.accent) }
    }
}

@Composable
private fun Code(text: String, th: AppThemeData, scroll: Modifier) = CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
    Column(Modifier.fillMaxWidth().background(th.bg, RoundedCornerShape(12.dp)).padding(10.dp).then(scroll)) {
        Text(text, color = th.fg, fontSize = 11.sp, lineHeight = 16.sp)
    }
}

/** Three ways to a table Flowi understands: AI in the app, by hand, or another AI with a prompt to copy. */
@Composable
fun CsvHelp(
    prompt: String, provider: String, th: AppThemeData, tr: Map<String, String>, onChoose: () -> Unit,
    /** Text from the clipboard, "" when there is none. */ onPaste: (String) -> Unit,
) {
    val clipboard = LocalClipboard.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var copied by remember { mutableStateOf("") }
    fun copy(what: String, text: String) { scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("Flowi", text))); copied = what } }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Panel(FlowiIcons.Spark, t(tr, "csv_help_ai"), th) {
            Note(t(tr, "csv_help_ai_text").fill("button", t(tr, "csv_ai_start").fill("provider", provider)), th)
            CsvButton(t(tr, "csv_help_choose"), true, th, Modifier.fillMaxWidth(), onClick = onChoose)
        }
        Panel(FlowiIcons.Edit, t(tr, "csv_help_own"), th) {
            Note(t(tr, "csv_help_own_text"), th)
            Code(CsvTidy.EXAMPLE, th, Modifier.horizontalScroll(rememberScrollState()))
            CsvButton(t(tr, if (copied == "example") "ai_copied" else "csv_help_copy_example"), false, th, Modifier.fillMaxWidth()) { copy("example", CsvTidy.EXAMPLE) }
        }
        Panel(FlowiIcons.Copy, t(tr, "csv_help_prompt"), th) {
            Note(t(tr, "csv_help_prompt_text"), th)
            Code(prompt, th, Modifier.heightIn(max = 180.dp).verticalScroll(rememberScrollState()))
            CsvButton(t(tr, if (copied == "prompt") "ai_copied" else "csv_help_copy_prompt"), true, th, Modifier.fillMaxWidth()) { copy("prompt", prompt) }
            CsvButton(t(tr, "csv_help_paste"), false, th, Modifier.fillMaxWidth()) {
                scope.launch {
                    val clip = runCatching { clipboard.getClipEntry()?.clipData }.getOrNull()
                    onPaste(clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty())
                }
            }
        }
    }
}
