@file:OptIn(ExperimentalMaterial3Api::class)

package app.flowi.ui.settings

import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.material3.IconButton
import app.flowi.ui.components.Text
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import app.flowi.ui.icons.FlowiIcons
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flowi.BuildConfig
import app.flowi.data.ai.kAiProviders
import app.flowi.data.legacy.MigrationReport
import app.flowi.domain.budget.todayIso
import app.flowi.ui.components.AccordionSection
import app.flowi.ui.components.SquareOptionRow
import app.flowi.ui.components.SquareSegmented
import app.flowi.ui.dialogs.BackupPasswordDialog
import app.flowi.ui.dialogs.ConfirmDialog
import app.flowi.ui.dialogs.ExportBackupDialog
import app.flowi.ui.dialogs.MigrationReportDialog
import app.flowi.domain.currency.Currencies
import app.flowi.flowiViewModelFactory
import app.flowi.ui.rates.ConverterDialog
import app.flowi.ui.rates.RatesSection
import app.flowi.ui.recurring.RecurringSection
import app.flowi.ui.tags.TagsSection
import app.flowi.ui.budget.BudgetViewModel
import app.flowi.ui.rates.RatesViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import app.flowi.ui.strings.kLanguageNames
import app.flowi.ui.strings.Formats
import app.flowi.ui.strings.t
import app.flowi.ui.theme.AppThemeData
import app.flowi.ui.theme.flowiLogoRes
import app.flowi.ui.theme.kBad
import app.flowi.ui.theme.kGood
import app.flowi.ui.theme.kThemeKeys
import app.flowi.ui.theme.kThemes
import app.flowi.ui.theme.otfColors
import kotlinx.coroutines.launch
import app.flowi.ui.dialogs.PasswordField
import app.flowi.ui.lock.rememberLockAwareLauncher
import app.flowi.data.backup.AutoBackupFrequency
import app.flowi.data.backup.AutoBackupPolicy
import app.flowi.ui.theme.kWarn
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

@Composable
fun SettingsScreen(vm: SettingsViewModel, budgetVm: BudgetViewModel, th: AppThemeData, tr: Map<String, String>) {
    val st     by vm.settings.collectAsState()
    val ratesVm: RatesViewModel = viewModel(factory = flowiViewModelFactory { RatesViewModel(it) })
    var showConverter by remember { mutableStateOf(false) }
    if (showConverter) ConverterDialog(ratesVm, th, tr) { showConverter = false }
    val apiKey by vm.apiKey.collectAsState()
    val sym = Currencies.symbol(st.currency)
    var langExpanded     by remember { mutableStateOf(false) }
    var themeExpanded    by remember { mutableStateOf(false) }
    var currExpanded     by remember { mutableStateOf(false) }
    var resetDayExpanded by remember { mutableStateOf(false) }
    var backupExpanded   by remember { mutableStateOf(false) }
    var aiExpanded       by remember { mutableStateOf(false) }
    var autoExpanded     by remember { mutableStateOf(false) }
    var aboutExpanded    by remember { mutableStateOf(false) }

    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(top = 6.dp, bottom = 24.dp)
    ) {

        item(key = "h_set_money") { GroupTitle(t(tr, "set_money"), th) }

        item(key = "currency") {
            AccordionSection(
                title    = t(tr, "main_currency"),
                icon     = FlowiIcons.Coins,
                subtitle = "${st.currency} (${Currencies.symbol(st.currency)}) · ${Currencies.displayName(st.currency, st.language)}",
                expanded = currExpanded,
                th       = th,
                onToggle = { currExpanded = !currExpanded }
            ) {
                Text(t(tr, "main_currency_hint"), fontSize = 12.sp, color = th.fg.copy(alpha = 0.5f),
                     modifier = Modifier.padding(bottom = 4.dp))
                Currencies.all.forEach { cur ->
                    SquareOptionRow(
                        label = "${cur.code}  ${cur.symbol}  ${Currencies.displayName(cur.code, st.language)}",
                        selected = st.currency == cur.code, th = th,
                    ) { vm.setCurrency(cur.code) }
                }
            }
        }


        item(key = "resetDay") {
            AccordionSection(
                title    = t(tr, "month_reset_day"),
                icon     = FlowiIcons.Calendar,
                subtitle = "${t(tr, "day")} ${st.monthResetDay}",
                expanded = resetDayExpanded,
                th       = th,
                onToggle = { resetDayExpanded = !resetDayExpanded }
            ) {
                Text(
                    t(tr, "month_reset_desc"),
                    fontSize = 12.sp,
                    color    = th.fg.copy(alpha = 0.5f),
                    modifier = Modifier.padding(bottom = 8.dp)
                )
                // 1..31 laid out as a calendar-like grid, 7 per row
                (1..31).chunked(7).forEach { week ->
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        week.forEach { day ->
                            val selected = st.monthResetDay == day
                            Box(
                                Modifier
                                    .weight(1f)
                                    .aspectRatio(1f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (selected) th.accent else th.fg.copy(alpha = 0.06f))
                                    .selectable(selected, role = Role.RadioButton) { vm.setMonthResetDay(day) },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    "$day",
                                    fontSize   = 13.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                    color      = if (selected) th.bg else th.fg
                                )
                            }
                        }
                        repeat(7 - week.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }


        item(key = "recurring") { RecurringSection(budgetVm, st.language, th, tr) }


        item(key = "tags") { TagsSection(budgetVm, th, tr, sym) }


        item(key = "rates") { RatesSection(ratesVm, th, tr) { showConverter = true } }


        item(key = "h_set_look") { GroupTitle(t(tr, "set_look"), th) }

        item(key = "language") {
            AccordionSection(
                title    = t(tr, "language"),
                icon     = FlowiIcons.Globe,
                subtitle = kLanguageNames[st.language] ?: st.language,
                expanded = langExpanded,
                th       = th,
                onToggle = { langExpanded = !langExpanded }
            ) {
                kLanguageNames.forEach { (code, name) ->
                    SquareOptionRow(label = name, selected = st.language == code, th = th) {
                        vm.setLanguage(code)
                    }
                }
            }
        }


        item(key = "theme") {
            AccordionSection(
                title    = t(tr, "theme"),
                icon     = FlowiIcons.Palette,
                subtitle = t(tr, "theme_${st.theme}", st.theme),
                expanded = themeExpanded,
                th       = th,
                onToggle = { themeExpanded = !themeExpanded }
            ) {
                kThemeKeys.forEach { key ->
                    val preview = kThemes.getValue(key)
                    SquareOptionRow(
                        label    = t(tr, "theme_$key", key),
                        selected = st.theme == key,
                        th       = th,
                        trailing = {
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                Box(
                                    Modifier.size(16.dp)
                                        .background(preview.bg, RoundedCornerShape(4.dp))
                                        .border(1.dp, th.fg.copy(alpha = 0.2f), RoundedCornerShape(4.dp))
                                )
                                Box(Modifier.size(16.dp).background(preview.accent, RoundedCornerShape(4.dp)))
                                Box(
                                    Modifier.size(16.dp)
                                        .background(preview.cardBg, RoundedCornerShape(4.dp))
                                        .border(1.dp, th.fg.copy(alpha = 0.2f), RoundedCornerShape(4.dp))
                                )
                            }
                        }
                    ) { vm.setTheme(key) }
                }
            }
        }


        item(key = "homeLayout") { HomeLayoutSection(st.homeLayout, th, tr) { vm.setHomeLayout(it) } }


        item(key = "h_set_app") { GroupTitle(t(tr, "set_app"), th) }

        // ── v0.9: AI analysis provider + API key ──
        item(key = "ai") {
            AccordionSection(
                title    = t(tr, "ai_settings"),
                icon     = FlowiIcons.Spark,
                subtitle = (kAiProviders[st.aiProvider] ?: st.aiProvider) +
                           " · " + t(tr, if (apiKey.isBlank()) "ai_key_missing" else "ai_key_saved"),
                expanded = aiExpanded,
                th       = th,
                onToggle = { aiExpanded = !aiExpanded }
            ) {
                Text(
                    t(tr, "ai_key_hint"),
                    fontSize = 12.sp,
                    color    = th.fg.copy(alpha = 0.5f),
                    modifier = Modifier.padding(bottom = 8.dp)
                )
                SquareSegmented(
                    options     = kAiProviders.map { (k, v) -> k to v },
                    selectedKey = st.aiProvider,
                    th          = th
                ) { vm.setAiProvider(it) }
                Spacer(Modifier.height(10.dp))
                ApiKeyField(apiKey, th, tr) { vm.saveApiKey(it) }
            }
        }


        item(key = "notifications") { NotificationsSection(vm, th, tr) }


        item(key = "security") { SecuritySection(th, tr) }


        item(key = "h_set_data") { GroupTitle(t(tr, "set_data"), th) }

        // ── v0.9.1: backup — export / import all data as a JSON file ──
        item(key = "backup") {
            var status by remember { mutableStateOf<Pair<String, Boolean>?>(null) }  // msg key to isError
            var pendingImport by remember { mutableStateOf<ImportCheck.Ok?>(null) }
            var importReport  by remember { mutableStateOf<MigrationReport?>(null) }
            var showExport    by remember { mutableStateOf(false) }
            var exportPassword by remember { mutableStateOf("") }
            // An encrypted file waiting for its password, and the last error
            var lockedFile    by remember { mutableStateOf<java.io.File?>(null) }
            var withPhotos    by remember { mutableStateOf(false) }
            var passwordError by remember { mutableStateOf<String?>(null) }
            val scope = rememberCoroutineScope()

            fun afterExport(ok: Boolean) {
                exportPassword = ""
                status = (if (ok) "export_done" else "import_error") to !ok
            }
            // .json (plain) and .flowi (encrypted) need their own MIME types
            val exportPlain = rememberLockAwareLauncher(
                ActivityResultContracts.CreateDocument("application/json")
            ) { uri ->
                if (uri != null) scope.launch { afterExport(vm.export(uri, "")) }
            }
            val exportZip = rememberLockAwareLauncher(
                ActivityResultContracts.CreateDocument("application/zip")
            ) { uri ->
                if (uri != null) scope.launch { afterExport(vm.export(uri, "", photos = true)) }
            }
            val exportEncrypted = rememberLockAwareLauncher(
                ActivityResultContracts.CreateDocument("application/octet-stream")
            ) { uri ->
                // The password is kept only in memory: if the screen was recreated
                // meanwhile it is gone, and nothing unencrypted is written.
                if (uri != null && exportPassword.isNotEmpty()) scope.launch { afterExport(vm.export(uri, exportPassword, withPhotos)) }
                else if (uri != null) afterExport(false)
                else exportPassword = ""
            }

            fun handle(check: ImportCheck, bytes: java.io.File) {
                when (check) {
                    is ImportCheck.Ok -> { lockedFile = null; passwordError = null; pendingImport = check }
                    ImportCheck.NeedsPassword -> { lockedFile = bytes; passwordError = null }
                    ImportCheck.WrongPassword -> { lockedFile = bytes; passwordError = t(tr, "wrong_password") }
                    ImportCheck.Unreadable -> { lockedFile = null; vm.endImport(); status = "import_error" to true }
                }
            }
            val importLauncher = rememberLockAwareLauncher(
                ActivityResultContracts.OpenDocument()
            ) { uri ->
                if (uri != null) scope.launch {
                    val bytes = vm.readFile(uri)
                    if (bytes == null) status = "import_error" to true
                    else handle(vm.checkImport(bytes, null), bytes)   // validate before asking
                }
            }

            AccordionSection(
                title    = t(tr, "backup"),
                icon     = FlowiIcons.Shield,
                subtitle = t(tr, "backup_sub"),
                expanded = backupExpanded,
                th       = th,
                onToggle = { backupExpanded = !backupExpanded; status = null }
            ) {
                Text(
                    t(tr, "backup_desc"),
                    fontSize = 12.sp,
                    color    = th.fg.copy(alpha = 0.5f),
                    modifier = Modifier.padding(bottom = 10.dp)
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick   = { status = null; showExport = true },
                        modifier  = Modifier.weight(1f).heightIn(min = 44.dp),
                        colors    = ButtonDefaults.buttonColors(containerColor = th.accent, contentColor = th.bg),
                        shape     = RoundedCornerShape(12.dp),
                        elevation = ButtonDefaults.buttonElevation(0.dp)
                    ) { Text(t(tr, "export_data"), fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
                    Button(
                        onClick   = { importLauncher.launch(arrayOf("application/json", "text/plain", "application/zip", "application/octet-stream")) },
                        modifier  = Modifier.weight(1f).heightIn(min = 44.dp),
                        colors    = ButtonDefaults.buttonColors(containerColor = th.fg.copy(alpha = 0.08f), contentColor = th.fg),
                        shape     = RoundedCornerShape(12.dp),
                        elevation = ButtonDefaults.buttonElevation(0.dp)
                    ) { Text(t(tr, "import_data"), fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
                }
                status?.let { (key, isErr) ->
                    Spacer(Modifier.height(8.dp))
                    Text(
                        t(tr, key),
                        fontSize = 12.sp,
                        color    = if (isErr) kBad else kGood
                    )
                }
            }

            if (showExport) {
                ExportBackupDialog(tr, th, onDismiss = { showExport = false }) { password, photos ->
                    showExport = false
                    withPhotos = photos
                    val name = (if (photos) "flowi_full_" else "flowi_backup_") + todayIso()
                    if (password.isEmpty()) { if (photos) exportZip.launch("$name.zip") else exportPlain.launch("$name.json") }
                    else { exportPassword = password; exportEncrypted.launch("$name.flowi") }
                }
            }
            lockedFile?.let { bytes ->
                BackupPasswordDialog(passwordError, tr, th, onDismiss = { lockedFile = null; passwordError = null; vm.endImport() }) { pw ->
                    scope.launch { handle(vm.checkImport(bytes, pw), bytes) }
                }
            }

            // Confirm: importing replaces ALL current data
            pendingImport?.let { json ->
                ConfirmDialog(t(tr, "import_confirm"), tr, th) { ok ->
                    pendingImport = null
                    if (!ok) { vm.endImport(); return@ConfirmDialog }
                    // Written in one transaction and verified before it commits
                    scope.launch {
                        val report = vm.import(json)
                        if (report != null) {
                            status = "import_done" to false
                            importReport = report
                        } else {
                            status = "import_error" to true
                        }
                    }
                }
            }
            importReport?.let { r ->
                MigrationReportDialog(r, sym, th, tr) { importReport = null }
            }
        }


        // ── 1.0: automatic backup to a folder the user picks ──
        item(key = "autoBackup") {
            val ab by vm.autoBackup.collectAsState()
            var info by remember { mutableStateOf<String?>(null) }
            // What is being typed; the saved password is loaded once when shown
            var pwField by remember { mutableStateOf<String?>(null) }
            LaunchedEffect(autoExpanded) { if (autoExpanded && pwField == null) pwField = vm.autoPassword() }
            val folderPicker = rememberLockAwareLauncher(ActivityResultContracts.OpenDocumentTree()) { uri ->
                if (uri != null) vm.setAutoFolder(uri)
            }
            val locale = remember(st.language) { Formats.locale(st.language) }
            fun time(ms: Long) = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
                .withLocale(locale).format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))

            AccordionSection(
                title    = t(tr, "auto_backup"),
                icon     = FlowiIcons.Refresh,
                subtitle = t(tr, "freq_${ab.frequency.key}") +
                           (ab.lastSuccess?.let { " · ${time(it)}" } ?: ""),
                expanded = autoExpanded,
                th       = th,
                onToggle = { autoExpanded = !autoExpanded; info = null }
            ) {
                Text(
                    t(tr, "auto_backup_desc"),
                    fontSize = 12.sp,
                    color    = th.fg.copy(alpha = 0.5f),
                    modifier = Modifier.padding(bottom = 8.dp)
                )
                SquareSegmented(
                    options     = AutoBackupFrequency.entries.map { it.key to t(tr, "freq_${it.key}") },
                    selectedKey = ab.frequency.key,
                    th          = th
                ) { vm.setAutoFrequency(AutoBackupFrequency.of(it)) }
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        ab.folderName ?: t(tr, "no_folder"),
                        color = th.fg.copy(alpha = if (ab.folderUri == null) 0.5f else 1f),
                        fontSize = 13.sp,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = { folderPicker.launch(null) }) {
                        Text(t(tr, "choose_folder"), color = th.accent, fontWeight = FontWeight.SemiBold)
                    }
                }
                Text(t(tr, "keep_last"), fontSize = 12.sp, color = th.fg.copy(alpha = 0.6f))
                Spacer(Modifier.height(4.dp))
                SquareSegmented(
                    options     = AutoBackupPolicy.KEEP_CHOICES.map { "$it" to "$it" },
                    selectedKey = ab.keep.toString(),
                    th          = th
                ) { vm.setAutoKeep(it.toInt()) }
                Spacer(Modifier.height(6.dp))
                app.flowi.ui.components.SwitchRow(t(tr, "auto_backup_photos"), null, ab.photos, th) { vm.setAutoPhotos(it) }
                Spacer(Modifier.height(6.dp))
                // shown once the saved password has been loaded
                pwField?.let { loaded ->
                    PasswordField(loaded, t(tr, "auto_backup_password"), th) { pwField = it; vm.setAutoPassword(it) }
                }
                if (pwField.isNullOrEmpty()) {
                    Text(t(tr, "export_plain_warning"), color = kWarn, fontSize = 11.sp, lineHeight = 15.sp,
                         modifier = Modifier.padding(top = 4.dp))
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    "${t(tr, "last_backup")}: ${ab.lastSuccess?.let { time(it) } ?: t(tr, "never")}",
                    fontSize = 12.sp, color = th.fg.copy(alpha = 0.6f)
                )
                ab.lastError?.let { (at, key) ->
                    Text(
                        "${t(tr, "last_error")} (${time(at)}): ${t(tr, key)}",
                        fontSize = 12.sp, color = kBad
                    )
                }
                Button(
                    onClick   = { vm.backupNow(); info = t(tr, "backup_now_started") },
                    enabled   = ab.frequency != AutoBackupFrequency.OFF && ab.folderUri != null,
                    modifier  = Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 44.dp),
                    colors    = ButtonDefaults.buttonColors(containerColor = th.fg.copy(alpha = 0.08f), contentColor = th.fg),
                    shape     = RoundedCornerShape(12.dp),
                    elevation = ButtonDefaults.buttonElevation(0.dp)
                ) { Text(t(tr, "backup_now"), fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
                info?.let { Text(it, fontSize = 12.sp, color = kGood, modifier = Modifier.padding(top = 4.dp)) }
            }
        }


        item(key = "csv") { app.flowi.ui.csv.CsvSection(budgetVm, st.language, th, tr) }


        item(key = "data") {
            DeleteDataSection(vm, st.language, sym, th, tr)
        }

        item(key = "h_about") { Spacer(Modifier.height(8.dp)) }

        item(key = "about") {
            AccordionSection(
                title    = t(tr, "about"),
                icon     = FlowiIcons.Info,
                subtitle = "Flowi v${BuildConfig.VERSION_NAME}",
                expanded = aboutExpanded,
                th       = th,
                onToggle = { aboutExpanded = !aboutExpanded }
            ) {
                AboutContent(th, tr, flowiLogoRes(st.theme))
            }
        }
    }

}

@Composable
private fun GroupTitle(text: String, th: AppThemeData) = Text(
    text, color = th.fg.copy(alpha = 0.6f), fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
    modifier = Modifier.padding(start = 6.dp, top = 14.dp, bottom = 2.dp).semantics { heading() },
)

/**
 * The API key. Typing changes nothing: the button saves it, and a saved key is
 * shown as saved, with its last characters only.
 */
@Composable
fun ApiKeyField(saved: String, th: AppThemeData, tr: Map<String, String>, save: suspend (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var editing by remember { mutableStateOf(false) }
    var typed by remember { mutableStateOf("") }
    if (saved.isNotEmpty() && !editing) {
        Row(
            Modifier.fillMaxWidth().background(kGood.copy(alpha = 0.12f), RoundedCornerShape(12.dp)).padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(FlowiIcons.Check, null, Modifier.size(22.dp), tint = kGood)
            Column(Modifier.weight(1f)) {
                Text(t(tr, "ai_key_saved"), color = th.fg, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                // short texts are not real keys: showing their end would show too much of them
                Text("••••••••" + if (saved.length >= 16) saved.takeLast(4) else "", color = th.fg.copy(alpha = 0.6f), fontSize = 12.sp)
            }
            IconButton(onClick = { typed = ""; editing = true }) { Icon(FlowiIcons.Edit, t(tr, "edit"), Modifier.size(20.dp), tint = th.fg.copy(alpha = 0.7f)) }
            IconButton(onClick = { scope.launch { save("") } }) { Icon(FlowiIcons.Delete, t(tr, "delete"), Modifier.size(20.dp), tint = kBad.copy(alpha = 0.8f)) }
        }
        return
    }
    OutlinedTextField(
        value = typed, onValueChange = { typed = it }, label = { Text(t(tr, "ai_api_key")) }, singleLine = true,
        colors = otfColors(th), shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth(),
    )
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (editing) TextButton(onClick = { typed = ""; editing = false }) { Text(t(tr, "cancel"), color = th.fg.copy(alpha = 0.6f)) }
        Button(
            onClick = { scope.launch { save(typed.trim()); typed = ""; editing = false } }, enabled = typed.isNotBlank(),
            modifier = Modifier.weight(1f).heightIn(min = 48.dp), shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = th.accent, contentColor = th.bg, disabledContainerColor = th.fg.copy(alpha = 0.08f), disabledContentColor = th.fg.copy(alpha = 0.4f),
            ),
        ) { Text(t(tr, "ai_key_save"), fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
    }
}

@Composable
fun AboutContent(th: AppThemeData, tr: Map<String, String>, logoRes: Int) {
    val uriHandler = LocalUriHandler.current

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            Modifier
                .fillMaxWidth()
                .background(th.accent.copy(alpha = 0.08f), RoundedCornerShape(14.dp))
                .padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment     = Alignment.CenterVertically
        ) {
            // v0.9.3: the avatar follows the theme (white icon on Matcha)
            Image(
                painter            = painterResource(logoRes),
                contentDescription = null,
                contentScale       = ContentScale.Crop,
                modifier           = Modifier.size(48.dp).clip(RoundedCornerShape(14.dp))
            )
            Column {
                Text("Flowi", fontWeight = FontWeight.Bold, color = th.fg, fontSize = 17.sp)
                Text("${t(tr,"version")} ${BuildConfig.VERSION_NAME}", fontSize = 12.sp, color = th.fg.copy(alpha = 0.5f))
            }
        }

        Row(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment     = Alignment.CenterVertically
        ) {
            Text(t(tr, "author"), color = th.fg.copy(alpha = 0.6f), fontSize = 13.sp)
            Text("skotytaka", color = th.fg, fontWeight = FontWeight.Medium, fontSize = 13.sp)
        }

        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .clickable(role = Role.Button) { uriHandler.openUri("https://github.com/skotytaka") }
                .background(th.fg.copy(alpha = 0.04f))
                .padding(12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment     = Alignment.CenterVertically
        ) {
            Text(t(tr, "open_source"), color = th.accent, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Icon(
                FlowiIcons.Next, null,
                tint = th.accent, modifier = Modifier.size(20.dp)
            )
        }
    }
}
