package app.flowi.ui.csv

import app.flowi.ui.components.FieldOpener
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import app.flowi.ui.icons.FlowiIcons
import app.flowi.ui.components.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import app.flowi.ui.components.Text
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
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.flowi.data.ai.CsvTidy
import app.flowi.data.ai.kAiProviders
import app.flowi.domain.budget.todayIso
import app.flowi.domain.csv.Csv
import app.flowi.domain.csv.CsvColumn
import app.flowi.domain.csv.CsvExportOptions
import app.flowi.domain.csv.CsvImport
import app.flowi.domain.csv.CsvMapping
import app.flowi.domain.csv.CsvRow
import app.flowi.domain.model.BudgetData
import app.flowi.domain.model.EntryDraft
import app.flowi.domain.model.TxnType
import app.flowi.ui.accounts.AccountPicker
import app.flowi.ui.accounts.inCurrency
import app.flowi.ui.budget.BudgetViewModel
import app.flowi.ui.components.AccordionSection
import app.flowi.ui.components.DateField
import app.flowi.ui.components.SegmentedToggle
import app.flowi.ui.components.fill
import app.flowi.ui.entry.CategoryPicker
import app.flowi.ui.entry.catPath
import app.flowi.ui.lock.rememberLockAwareLauncher
import app.flowi.ui.components.shownDate
import app.flowi.ui.strings.plural
import app.flowi.ui.strings.t
import app.flowi.ui.theme.AppThemeData
import app.flowi.ui.theme.kBad
import app.flowi.ui.theme.kWarn
import app.flowi.ui.theme.otfColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Settings → Spreadsheet: entries as a table out of and into Flowi. */
@Composable
fun CsvSection(vm: BudgetViewModel, lang: String, th: AppThemeData, tr: Map<String, String>) {
    var expanded by remember { mutableStateOf(false) }
    var exporting by remember { mutableStateOf(false) }
    var helping by remember { mutableStateOf(false) }
    var file by remember { mutableStateOf<ByteArray?>(null) }
    var status by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    var options by remember { mutableStateOf(CsvExportOptions()) }
    val scope = rememberCoroutineScope()

    val save = rememberLockAwareLauncher(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) scope.launch {
            val ok = vm.exportCsv(uri, options, { k -> t(tr, k) }) { id -> catPath(vm.data.value, id, tr) }
            status = t(tr, if (ok) "csv_export_done" else "csv_export_failed") to !ok
        }
    }
    val open = rememberLockAwareLauncher(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val b = vm.readCsv(uri)
            // a workbook (.xlsx) is a zip file, not a text table
            val workbook = b != null && b.size > 3 && b[0] == 'P'.code.toByte() && b[1] == 'K'.code.toByte() && b[2] == 3.toByte()
            if (b == null || workbook) status = t(tr, "csv_unreadable") to true else file = b
        }
    }
    // file managers name the type of such files differently
    fun choose() { status = null; runCatching { open.launch(arrayOf("text/*", "application/csv", "application/vnd.ms-excel", "application/octet-stream")) } }

    AccordionSection(icon = FlowiIcons.Lines, title = t(tr, "csv_section"), subtitle = t(tr, "csv_sub"), expanded = expanded, th = th, onToggle = { expanded = !expanded; status = null }) {
        Text(t(tr, "csv_desc"), color = th.fg.copy(alpha = 0.6f), fontSize = 12.sp, lineHeight = 16.sp, modifier = Modifier.padding(bottom = 10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            CsvButton(t(tr, "export_data"), true, th, Modifier.weight(1f)) { status = null; exporting = true }
            CsvButton(t(tr, "import_data"), false, th, Modifier.weight(1f)) { choose() }
        }
        TextButton(onClick = { status = null; helping = true }) {
            Icon(FlowiIcons.Bulb, null, tint = th.accent, modifier = Modifier.padding(end = 8.dp).size(18.dp))
            Text(t(tr, "csv_help_open"), color = th.accent, fontWeight = FontWeight.SemiBold)
        }
        status?.let { (text, bad) -> Text(text, color = if (bad) kBad else th.accent, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(top = 10.dp)) }
    }

    if (exporting) AlertDialog(
        onDismissRequest = { exporting = false },
        title = { Text(t(tr, "csv_export_title"), color = th.fg, fontWeight = FontWeight.Bold) },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) { CsvExportFields(options, lang, th, tr) { options = it } } },
        confirmButton = {
            val ready = options.columns.isNotEmpty()
            TextButton(enabled = ready, onClick = { exporting = false; runCatching { save.launch("flowi-${todayIso()}.csv") }.onFailure { status = t(tr, "csv_export_failed") to true } }) {
                Text(t(tr, "export_data"), color = if (ready) th.accent else th.fg.copy(alpha = 0.4f), fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = { TextButton(onClick = { exporting = false }) { Text(t(tr, "cancel"), color = th.fg.copy(alpha = 0.6f)) } },
        containerColor = th.cardBg, shape = RoundedCornerShape(24.dp),
    )
    if (helping) {
        val data by vm.data.collectAsState()
        val settings by vm.settings.collectAsState()
        AlertDialog(
            onDismissRequest = { helping = false },
            title = { Text(t(tr, "csv_help_open"), color = th.fg, fontWeight = FontWeight.Bold) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    CsvHelp(
                        remember(data) { CsvTidy.ownPrompt(data) }, kAiProviders[settings.aiProvider] ?: settings.aiProvider, th, tr,
                        onChoose = { helping = false; choose() },
                    ) { text ->
                        helping = false
                        val table = CsvTidy.pasted(text)
                        if (table.isEmpty()) status = t(tr, "csv_paste_empty") to true else file = table.toByteArray()
                    }
                }
            },
            confirmButton = { TextButton(onClick = { helping = false }) { Text(t(tr, "close"), color = th.accent, fontWeight = FontWeight.SemiBold) } },
            containerColor = th.cardBg, shape = RoundedCornerShape(24.dp),
        )
    }
    file?.let { bytes ->
        Dialog(onDismissRequest = { file = null }, properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false, decorFitsSystemWindows = false)) {
            CsvImportContent(bytes, vm, lang, th, tr, Modifier.fillMaxSize().background(th.bg).safeDrawingPadding().imePadding(), onCancel = { file = null }) { n ->
                file = null
                status = (if (n == null) t(tr, "smart_not_saved") else plural(tr, "csv_imported", n)) to (n == null)
            }
        }
    }
}

@Composable
internal fun CsvButton(text: String, main: Boolean, th: AppThemeData, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) = Button(
    onClick = onClick, enabled = enabled, modifier = modifier.heightIn(min = 48.dp),
    colors = ButtonDefaults.buttonColors(
        containerColor = if (main) th.accent else th.fg.copy(alpha = 0.08f), contentColor = if (main) th.bg else th.fg,
        disabledContainerColor = th.fg.copy(alpha = 0.06f), disabledContentColor = th.fg.copy(alpha = 0.4f),
    ),
    shape = RoundedCornerShape(12.dp), elevation = ButtonDefaults.buttonElevation(0.dp),
) { Text(text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }

@Composable
private fun Check(on: Boolean, text: String, th: AppThemeData, onChange: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(on, role = Role.Checkbox, onValueChange = onChange), verticalAlignment = Alignment.CenterVertically,
) {
    Checkbox(on, null, colors = CheckboxDefaults.colors(checkedColor = th.accent, checkmarkColor = th.bg, uncheckedColor = th.fg.copy(alpha = 0.6f)))
    Text(text, color = th.fg, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(start = 10.dp))
}

/** Period, columns and number format of an export. */
@Composable
fun CsvExportFields(o: CsvExportOptions, lang: String, th: AppThemeData, tr: Map<String, String>, onChange: (CsvExportOptions) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(t(tr, "csv_plain_warning"), color = kWarn, fontSize = 13.sp, lineHeight = 18.sp)
        DateField(o.from, t(tr, "date_from"), lang, th, tr, emptyText = t(tr, "csv_no_limit")) { onChange(o.copy(from = it)) }
        DateField(o.to, t(tr, "date_to"), lang, th, tr, emptyText = t(tr, "csv_no_limit")) { onChange(o.copy(to = it)) }
        if (o.from.isNotEmpty() || o.to.isNotEmpty()) TextButton(onClick = { onChange(o.copy(from = "", to = "")) }) { Text(t(tr, "period_all"), color = th.accent) }
        Text(t(tr, "csv_numbers"), color = th.fg.copy(alpha = 0.7f), fontSize = 12.sp)
        SegmentedToggle(listOf("12,50  ;", "12.50  ,"), if (o.commaDecimals) 0 else 1, th) { onChange(o.copy(commaDecimals = it == 0)) }
        Check(o.transfers, t(tr, "csv_with_transfers"), th) { onChange(o.copy(transfers = it)) }
        Text(t(tr, "csv_columns"), color = th.fg.copy(alpha = 0.7f), fontSize = 12.sp)
        CsvColumn.entries.forEach { c ->
            Check(c in o.columns, t(tr, c.key).replace("{currency}", t(tr, "main_currency")), th) { on -> onChange(o.copy(columns = if (on) o.columns + c else o.columns - c)) }
        }
    }
}

/** A field that opens a list. */
@Composable
private fun <T> Choice(label: String, options: List<Pair<T, String>>, selected: T, th: AppThemeData, onPick: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedTextField(
            value = options.firstOrNull { it.first == selected }?.second ?: "", onValueChange = {}, label = { Text(label) }, readOnly = true, singleLine = true,
            colors = otfColors(th), shape = RoundedCornerShape(12.dp), trailingIcon = { Icon(FlowiIcons.Down, null, tint = th.fg) }, modifier = Modifier.fillMaxWidth(),
        )
        FieldOpener(label, options.firstOrNull { it.first == selected }?.second.orEmpty()) { open = true }
        DropdownMenu(open, { open = false }, containerColor = th.cardBg) {
            options.forEach { (v, text) -> DropdownMenuItem(text = { Text(text, color = th.fg) }, onClick = { open = false; onPick(v) }) }
        }
    }
}

private data class ReadFile(val rows: List<List<String>>, val tooLong: Boolean)

/** Everything about one file: how it is written, which column is what, categories, and what would be added. */
@Composable
fun CsvImportContent(
    original: ByteArray, vm: BudgetViewModel, lang: String, th: AppThemeData, tr: Map<String, String>, modifier: Modifier,
    onCancel: () -> Unit, /** Number of entries added, or null when nothing could be saved. */ onDone: (Int?) -> Unit,
) {
    val data by vm.data.collectAsState()
    // the file, or what the AI made of it with the lines it left out
    var bytes by remember(original) { mutableStateOf(original) }
    var leftOut by remember(original) { mutableStateOf<List<CsvTidy.Line>?>(null) }
    var aiBusy by remember(original) { mutableStateOf(false) }
    var charset by remember(bytes) { mutableStateOf(Csv.detectCharset(bytes)) }
    var delimiter by remember(bytes) { mutableStateOf<Char?>(null) }
    var file by remember(bytes) { mutableStateOf<ReadFile?>(null) }
    var map by remember(bytes) { mutableStateOf(CsvMapping()) }
    var picked by remember(bytes) { mutableStateOf(emptyMap<String, Long>()) }
    var result by remember(bytes) { mutableStateOf(emptyList<CsvRow>()) }
    var groups by remember(bytes) { mutableStateOf(emptyList<CsvImport.TextGroup>()) }
    var withDuplicates by remember(bytes) { mutableStateOf(false) }
    var allGroups by remember(bytes) { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }

    LaunchedEffect(bytes, charset, delimiter) {
        val account = map.accountId ?: vm.lastUsedAccount()
        withContext(Dispatchers.Default) {
            val text = Csv.decode(bytes, charset)
            val d = delimiter ?: Csv.detectDelimiter(text)
            val rows = Csv.parse(text, d, CsvImport.MAX_ROWS + 1)
            Triple(d, ReadFile(rows.take(CsvImport.MAX_ROWS), rows.size > CsvImport.MAX_ROWS), CsvImport.guess(rows, account, vm.data.value.unallocated?.id))
        }.let { (d, f, m) -> delimiter = d; file = f; map = m }
    }
    LaunchedEffect(file, map, picked, data) {
        val f = file ?: return@LaunchedEffect
        if (!map.complete) { result = emptyList(); groups = emptyList(); return@LaunchedEffect }
        val (r, g) = withContext(Dispatchers.Default) {
            val first = CsvImport.read(f.rows, map, data, emptyMap())
            val g = CsvImport.groups(first, data)
            CsvImport.read(f.rows, map, data, g.mapNotNull { x -> x.suggestion?.let { x.key to it } }.toMap() + picked) to g
        }
        result = r
        groups = g
    }

    val f = file
    val add = result.filter { it.draft != null && (withDuplicates || !it.duplicate) }
    Column(modifier) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(t(tr, "csv_import_title"), color = th.fg, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            if (f == null) return@Column
            if (f.tooLong) Text(t(tr, "csv_too_long").replace("{n}", "${CsvImport.MAX_ROWS}"), color = kWarn, fontSize = 13.sp, lineHeight = 18.sp)

            val left = leftOut
            if (left != null) CsvAiNotice(CsvImport.body(f.rows, map).size, left, th, tr) { bytes = original; leftOut = null }
            else CsvAiCard(f.rows, vm, th, tr, aiBusy, { aiBusy = it }) { table, l -> bytes = table; leftOut = l }

            // the first lines, to see whether the file was read correctly
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) { Column(Modifier.fillMaxWidth().border(1.dp, th.fg.copy(alpha = 0.15f), RoundedCornerShape(12.dp)).horizontalScroll(rememberScrollState()).padding(10.dp)) {
                f.rows.drop(map.firstRow).take(4).forEachIndexed { i, r ->
                    Row { r.take(12).forEach { c -> Text(c.take(40), color = th.fg, fontSize = 11.sp, fontWeight = if (i == 0 && map.hasHeader) FontWeight.Bold else FontWeight.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(min = 70.dp, max = 160.dp).padding(end = 10.dp)) } }
                }
            } }
            Choice(t(tr, "csv_delimiter"), Csv.DELIMITERS.map { it to (if (it == '\t') "Tab" else "$it") }, delimiter ?: ',', th) { delimiter = it }
            Choice(t(tr, "csv_encoding"), Csv.CHARSETS.map { it to it }, charset, th) { charset = it }
            Choice(t(tr, "csv_first_row"), (0 until minOf(f.rows.size, 30)).map { it to "${it + 1}: ${f.rows[it].joinToString(" ").take(40)}" }, map.firstRow, th) { map = map.copy(firstRow = it) }
            Check(map.hasHeader, t(tr, "csv_header"), th) { map = map.copy(hasHeader = it) }

            Text(t(tr, "csv_which"), color = th.fg, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            val head = f.rows.getOrNull(map.firstRow).orEmpty()
            val columns = head.indices.map { i -> (i as Int?) to if (map.hasHeader && head[i].isNotBlank()) head[i].take(40) else "${t(tr, "csv_column")} ${i + 1}" }
            val orNone = listOf((null as Int?) to t(tr, "csv_none")) + columns
            Choice(t(tr, "date"), columns, map.date, th) { map = map.copy(date = it) }
            Choice(t(tr, "csv_date_format"), CsvImport.DATE_FORMATS.map { it to it }, map.dateFormat, th) { map = map.copy(dateFormat = it) }
            SegmentedToggle(listOf(t(tr, "csv_one_column"), t(tr, "csv_two_columns")), if (map.twoColumns) 1 else 0, th) { map = map.copy(twoColumns = it == 1) }
            if (map.twoColumns) {
                Choice(t(tr, "csv_debit"), orNone, map.debit, th) { map = map.copy(debit = it) }
                Choice(t(tr, "csv_credit"), orNone, map.credit, th) { map = map.copy(credit = it) }
            } else {
                Choice(t(tr, "amount"), columns, map.amount, th) { map = map.copy(amount = it) }
                Check(map.positiveIsExpense, t(tr, "csv_positive_expense"), th) { map = map.copy(positiveIsExpense = it) }
            }
            SegmentedToggle(listOf("1.234,56", "1,234.56"), if (map.decimal == ',') 0 else 1, th) { map = map.copy(decimal = if (it == 0) ',' else '.') }
            Choice(t(tr, "description"), orNone, map.description, th) { map = map.copy(description = it) }
            Choice(t(tr, "category"), orNone, map.category, th) { map = map.copy(category = it); picked = emptyMap() }
            Choice(t(tr, "csv_currency"), orNone, map.currency, th) { map = map.copy(currency = it) }
            AccountPicker(data, map.accountId, th, tr, hideIfSingle = false) { map = map.copy(accountId = it) }

            if (groups.isNotEmpty()) {
                Text(t(tr, "csv_categories"), color = th.fg, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Text(t(tr, "csv_categories_hint"), color = th.fg.copy(alpha = 0.65f), fontSize = 12.sp, lineHeight = 16.sp)
                val options = data.spendable + listOfNotNull(data.unallocated)
                CategoryPicker(data, map.otherCategory, options, th, tr, label = t(tr, "csv_other_category")) { map = map.copy(otherCategory = it) }
                groups.take(if (allGroups) 300 else 8).forEach { g ->
                    CategoryPicker(data, picked[g.key] ?: g.suggestion, options, th, tr, label = "${g.label.take(40)} (${g.count})", noneLabel = "— " + catPath(data, map.otherCategory, tr)) { id ->
                        picked = if (id == null) picked - g.key else picked + (g.key to id)
                    }
                }
                if (groups.size > 8) TextButton(onClick = { allGroups = !allGroups }) { Text(t(tr, if (allGroups) "ins_less" else "ins_more") + " (${groups.size})", color = th.accent) }
            }

            if (!map.complete) Text(t(tr, "csv_incomplete"), color = kWarn, fontSize = 13.sp, lineHeight = 18.sp)
            else CsvPreview(result, add.size, data, th, tr, withDuplicates) { withDuplicates = it }
        }
        Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            CsvButton(t(tr, "cancel"), false, th, Modifier.weight(1f), enabled = !saving) { onCancel() }
            CsvButton(t(tr, "csv_add").replace("{n}", "${add.size}"), true, th, Modifier.weight(1f), enabled = !saving && !aiBusy && add.isNotEmpty()) {
                saving = true
                val entries: List<EntryDraft> = add.mapNotNull { it.draft }
                vm.addReviewed(entries, false, "") { ok -> onDone(if (ok) entries.size else null) }
            }
        }
    }
}

/** Counts, the lines with a problem, and the first entries as they would be saved. */
@Composable
private fun CsvPreview(rows: List<CsvRow>, adding: Int, data: BudgetData, th: AppThemeData, tr: Map<String, String>, withDuplicates: Boolean, onDuplicates: (Boolean) -> Unit) {
    val duplicates = rows.count { it.duplicate }
    val bad = rows.filter { it.problem != null }
    Text(t(tr, "csv_preview"), color = th.fg, fontSize = 15.sp, fontWeight = FontWeight.Bold)
    Text(t(tr, "csv_counts").fill("add", "$adding").fill("dup", "$duplicates").fill("bad", "${bad.size}"), color = th.fg, fontSize = 13.sp, lineHeight = 18.sp)
    if (duplicates > 0) Check(withDuplicates, t(tr, "csv_with_duplicates"), th, onDuplicates)
    bad.take(5).forEach { Text(t(tr, "csv_line").replace("{n}", "${it.number}") + " " + t(tr, it.problem ?: ""), color = kWarn, fontSize = 12.sp, lineHeight = 16.sp) }
    rows.filter { it.draft != null }.take(10).forEach { r ->
        val d = r.draft ?: return@forEach
        val income = d.type == TxnType.INCOME
        val cur = data.account(d.accountId)?.currency ?: ""
        Column(Modifier.fillMaxWidth().background(th.cardBg, RoundedCornerShape(12.dp)).padding(10.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(d.text.ifBlank { if (income) "N/A" else catPath(data, d.categoryId, tr) }, color = th.fg, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Text(d.amount?.inCurrency(cur, if (income) "+" else "−") ?: "", color = th.fg, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
            Text(
                listOfNotNull(shownDate(d.date), if (income) t(tr, "income_lbl") else catPath(data, d.categoryId, tr), if (r.duplicate) t(tr, "csv_duplicate") else null).joinToString(" · "),
                color = if (r.duplicate) kWarn else th.fg.copy(alpha = 0.65f), fontSize = 11.sp, lineHeight = 15.sp,
            )
        }
    }
}
