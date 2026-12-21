package app.flowi.ui.smart

import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import app.flowi.ui.components.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import app.flowi.ui.icons.FlowiIcons
import app.flowi.ui.tags.Pill
import app.flowi.ui.components.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flowi.data.ai.aiErrorHintKey
import app.flowi.data.ai.kAiProviders
import app.flowi.domain.budget.BudgetCalculator
import app.flowi.domain.budget.BudgetPeriod
import app.flowi.domain.model.BudgetData
import app.flowi.domain.model.EntryDraft
import app.flowi.domain.model.Money
import app.flowi.domain.model.TxnType
import app.flowi.domain.smart.ReadEntry
import app.flowi.domain.smart.ReadResult
import app.flowi.ui.accounts.AccountPicker
import app.flowi.ui.budget.BudgetViewModel
import app.flowi.ui.components.DateField
import app.flowi.ui.components.SegmentedToggle
import app.flowi.ui.components.fill
import app.flowi.ui.dialogs.spendOptions
import app.flowi.ui.entry.CategoryPicker
import app.flowi.ui.lock.rememberLockAwareLauncher
import app.flowi.ui.components.LocalLanguage
import app.flowi.ui.strings.Formats
import app.flowi.ui.strings.t
import app.flowi.ui.theme.AppThemeData
import app.flowi.ui.theme.kBad
import app.flowi.ui.theme.kWarn
import app.flowi.ui.theme.otfColors
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.File

/** One row of the review list: the amount stays as typed until it is saved. */
data class ReviewRow(val key: Int, val draft: EntryDraft, val amount: String, val otherCurrency: String?) {
    val money: Money? get() = Money.parse(amount)?.takeIf { it.isPositive }

    companion object {
        fun of(r: ReadResult): List<ReviewRow> = r.entries.mapIndexed { i, e: ReadEntry ->
            ReviewRow(i, e.draft, e.draft.amount?.toInputString() ?: "", e.otherCurrency)
        }
    }
}

/** What keeps a row from being saved: a translation key, or null. */
fun rowProblem(row: ReviewRow, over: Set<Int>): String? = when {
    row.money == null -> "smart_need_amount"
    row.draft.type == TxnType.EXPENSE && row.draft.categoryId == null -> "smart_need_category"
    row.key in over -> "over_error"
    else -> null
}

/**
 * Rows that would take more than is left from a category without overdraft.
 * Rows that spend from the same budget are counted together, like in a split.
 */
fun rowsOverBudget(rows: List<ReviewRow>, data: BudgetData, remaining: (Long) -> Money, toMain: (ReviewRow, Money) -> Money?): Set<Int> =
    rows.filter { it.draft.type == TxnType.EXPENSE && it.draft.categoryId != null && it.money != null }
        .groupBy { data.budgetCategory(it.draft.categoryId)?.id }
        .filterKeys { it != null }
        .flatMap { (budget, l) ->
            val overdraft = data.category(budget)?.let { !it.isUnallocated && it.overdraft } ?: false
            val sum = Money.sum(l.map { toMain(it, it.money!!) ?: Money.ZERO })
            if (BudgetCalculator.spendStatus(remaining(budget!!), sum, overdraft) == 2) l.map { it.key } else emptyList()
        }.toSet()

private sealed interface Step {
    data object Input : Step
    data class Reading(val receipt: Boolean) : Step
    data class Review(val receipt: Boolean, val total: Money?, val notice: String?) : Step
}

/**
 * Type or say what was spent, or take a picture of a receipt. What was read is only a proposal: it is shown for checking, and
 * nothing is saved before the user says so.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SmartEntryDialog(
    receipt: Boolean, vm: BudgetViewModel, lang: String, tr: Map<String, String>, th: AppThemeData, onDismiss: () -> Unit,
) {
    val data by vm.data.collectAsState()
    val settings by vm.settings.collectAsState()
    val provider = kAiProviders[settings.aiProvider] ?: settings.aiProvider
    val scope = rememberCoroutineScope()
    var step by remember { mutableStateOf<Step>(Step.Input) }
    var text by rememberSaveable { mutableStateOf("") }
    var hasKey by remember { mutableStateOf<Boolean?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var rows by remember { mutableStateOf(emptyList<ReviewRow>()) }
    var photo by remember { mutableStateOf("") }
    var attach by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    // waiting for the first-use consent before this is sent
    var ask by remember { mutableStateOf<(() -> Unit)?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }

    LaunchedEffect(Unit) { hasKey = vm.hasAiKey() }
    // the picture of the receipt is only kept when it was attached to a saved entry
    val currentPhoto = remember { arrayOf("") }
    currentPhoto[0] = photo
    DisposableEffect(Unit) { onDispose { vm.dropPhoto(currentPhoto[0]) } }

    fun show(r: ReadResult, notice: String? = null) {
        if (r.entries.isEmpty()) { error = t(tr, if (receipt) "smart_nothing_receipt" else "smart_nothing"); step = Step.Input; return }
        rows = ReviewRow.of(r)
        error = null
        step = Step.Review(receipt, r.total, notice)
    }

    fun send() {
        step = Step.Reading(receipt)
        error = null
        job = scope.launch {
            val result = if (receipt) vm.readReceipt(photo) else vm.readText(text)
            result.onSuccess { show(it) }.onFailure { e ->
                val why = t(tr, aiErrorHintKey(e) ?: "smart_failed")
                val local = if (receipt) null else vm.readTextOffline(text).takeIf { it.entries.isNotEmpty() }
                if (local != null) show(local, why + " " + t(tr, "smart_used_offline")) else { error = why; step = Step.Input }
            }
        }
    }

    fun sendWithConsent() { scope.launch { if (vm.aiEntryAllowed(receipt)) send() else ask = { send() } } }

    fun gotPhoto(name: String?) {
        if (name == null) { error = t(tr, "photo_failed"); return }
        vm.dropPhoto(photo)
        photo = name
        sendWithConsent()
    }

    AlertDialog(
        onDismissRequest = { if (step is Step.Input) onDismiss() },
        title = {
            Text(
                t(tr, if (step is Step.Review) "smart_review" else if (receipt) "smart_receipt" else "smart_title"),
                color = th.fg, fontWeight = FontWeight.Bold,
            )
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                when (val s = step) {
                    Step.Input -> {
                        if (receipt) ReceiptInput(vm, hasKey, provider, th, tr, onError = { error = it }) { gotPhoto(it) }
                        else SmartInput(text, vm.canSpeak(), lang, th, tr) { text = it; error = null }
                        if (receipt && photo.isNotEmpty() && hasKey == true) TextButton(onClick = { sendWithConsent() }) {
                            Text(t(tr, "retry"), color = th.accent, fontWeight = FontWeight.SemiBold)
                        }
                        if (!receipt && hasKey == true) FlowRow {
                            TextButton(enabled = text.isNotBlank(), onClick = { sendWithConsent() }) {
                                val c = if (text.isBlank()) th.fg.copy(alpha = 0.4f) else th.accent
                                Icon(FlowiIcons.Spark, null, tint = c, modifier = Modifier.padding(end = 6.dp).size(18.dp))
                                Text(t(tr, "smart_read_with").replace("{provider}", provider), color = c)
                            }
                        }
                        error?.let { Text(it, color = kWarn, fontSize = 13.sp, lineHeight = 18.sp) }
                    }
                    is Step.Reading -> Column(
                        Modifier.fillMaxWidth().padding(vertical = 24.dp), horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        CircularProgressIndicator(color = th.accent)
                        Text(t(tr, "smart_reading").replace("{provider}", provider), color = th.fg.copy(alpha = 0.7f), fontSize = 13.sp)
                    }
                    is Step.Review -> ReviewList(
                        rows, s.total, s.notice, vm, data, lang, th, tr,
                        attach = if (s.receipt) attach else null, onAttach = { attach = it },
                    ) { rows = it }
                }
            }
        },
        confirmButton = {
            when (step) {
                Step.Input -> if (!receipt) TextButton(enabled = text.isNotBlank(), onClick = { scope.launch { show(vm.readTextOffline(text)) } }) {
                    Text(t(tr, "smart_read_offline"), color = if (text.isBlank()) th.fg.copy(alpha = 0.4f) else th.accent, fontWeight = FontWeight.SemiBold)
                }
                is Step.Reading -> {}
                is Step.Review -> {
                    val over = vm.overBudget(rows)
                    val ready = !saving && rows.isNotEmpty() && rows.none { rowProblem(it, over) != null }
                    TextButton(enabled = ready, onClick = {
                        saving = true
                        vm.addReviewed(rows.map { it.draft.copy(amount = it.money) }, receipt, if (attach) photo else "") { ok ->
                            if (ok) onDismiss() else { saving = false; error = t(tr, "smart_not_saved"); step = Step.Input }
                        }
                    }) {
                        Text(t(tr, "smart_save") + " (${rows.size})", color = if (ready) th.accent else th.fg.copy(alpha = 0.4f), fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        },
        dismissButton = {
            TextButton(onClick = {
                if (step is Step.Reading) { job?.cancel(); step = Step.Input } else onDismiss()
            }) { Text(t(tr, "cancel"), color = th.fg.copy(alpha = 0.6f)) }
        },
        containerColor = th.cardBg, shape = RoundedCornerShape(24.dp),
    )

    ask?.let { go ->
        AlertDialog(
            onDismissRequest = { ask = null },
            title = { Text(t(tr, "smart_consent_title").replace("{provider}", provider), color = th.fg, fontWeight = FontWeight.Bold) },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) { ConsentText(receipt, provider, th, tr) } },
            confirmButton = {
                TextButton(onClick = { ask = null; vm.allowAiEntry(receipt); go() }) {
                    Text(t(tr, "smart_consent_yes"), color = th.accent, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = { TextButton(onClick = { ask = null }) { Text(t(tr, "cancel"), color = th.fg.copy(alpha = 0.6f)) } },
            containerColor = th.cardBg, shape = RoundedCornerShape(24.dp),
        )
    }
}

/** Says exactly what leaves the phone and who gets it. */
@Composable
fun ConsentText(receipt: Boolean, provider: String, th: AppThemeData, tr: Map<String, String>) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(t(tr, if (receipt) "smart_consent_receipt" else "smart_consent_text").replace("{provider}", provider), color = th.fg, fontSize = 14.sp, lineHeight = 20.sp)
        Text(t(tr, "smart_consent_names"), color = th.fg, fontSize = 14.sp, lineHeight = 20.sp)
        Text(t(tr, "smart_consent_not"), color = th.fg.copy(alpha = 0.75f), fontSize = 13.sp, lineHeight = 18.sp)
    }
}

/** The text field and, where the phone has one, its own speech dialog (no microphone permission needed). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SmartInput(
    text: String, canSpeak: Boolean, lang: String, th: AppThemeData, tr: Map<String, String>, onText: (String) -> Unit,
) {
    var failed by remember { mutableStateOf(false) }
    val speech = rememberLockAwareLauncher(ActivityResultContracts.StartActivityForResult()) { r ->
        val said = r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (r.resultCode == Activity.RESULT_OK && !said.isNullOrBlank()) onText(listOf(text.trim(), said).filter { it.isNotEmpty() }.joinToString("\n"))
    }
    OutlinedTextField(
        value = text, onValueChange = onText, label = { Text(t(tr, "smart_field")) }, placeholder = { Text(t(tr, "smart_example"), color = th.fg.copy(alpha = 0.45f)) },
        colors = otfColors(th), shape = RoundedCornerShape(12.dp), minLines = 2, maxLines = 6, modifier = Modifier.fillMaxWidth(),
    )
    Text(t(tr, "smart_hint"), color = th.fg.copy(alpha = 0.65f), fontSize = 12.sp, lineHeight = 16.sp)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (canSpeak) Pill(t(tr, "smart_speak"), false, th, FlowiIcons.Mic) {
            failed = false
            runCatching {
                speech.launch(
                    Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                        .putExtra(RecognizerIntent.EXTRA_LANGUAGE, speechLanguage(lang))
                        .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                )
            }.onFailure { failed = true }
        }
    }
    if (canSpeak) Text(t(tr, "smart_speak_note"), color = th.fg.copy(alpha = 0.6f), fontSize = 11.sp, lineHeight = 15.sp)
    if (failed) Text(t(tr, "smart_speak_failed"), color = kWarn, fontSize = 12.sp, lineHeight = 16.sp)
}

/** The app's language with a usual region, as speech apps expect it. */
fun speechLanguage(lang: String): String = when (lang) {
    "uk" -> "uk-UA"
    "de" -> "de-DE"
    "ar" -> "ar"
    "zh" -> "zh-CN"
    "sk" -> "sk-SK"
    else -> "en-US"
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReceiptInput(
    vm: BudgetViewModel, hasKey: Boolean?, provider: String, th: AppThemeData, tr: Map<String, String>, onError: (String?) -> Unit, onPhoto: (String?) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var cameraFile by rememberSaveable { mutableStateOf<String?>(null) }
    val hasCamera = remember { vm.photos.hasCameraApp() }
    val camera = rememberLockAwareLauncher(ActivityResultContracts.TakePicture()) { ok ->
        val f = cameraFile?.let { File(it) }
        cameraFile = null
        if (ok && f != null) scope.launch { onPhoto(vm.photos.importFrom(f)) } else f?.delete()
    }
    val picker = rememberLockAwareLauncher(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch { onPhoto(vm.photos.importFrom(uri)) }
    }
    if (hasKey == null) return
    if (!hasKey) { Text(t(tr, "smart_receipt_key"), color = th.fg, fontSize = 14.sp, lineHeight = 20.sp); return }
    Text(t(tr, "smart_receipt_hint").replace("{provider}", provider), color = th.fg, fontSize = 14.sp, lineHeight = 20.sp)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (hasCamera) TextButton(onClick = {
            onError(null)
            val f = vm.photos.newCameraFile()
            cameraFile = f.path
            runCatching { camera.launch(vm.photos.uriFor(f)) }.onFailure { onError(t(tr, "photo_failed")) }
        }) { Text(t(tr, "photo_take"), color = th.accent) }
        TextButton(onClick = {
            onError(null)
            runCatching { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }.onFailure { onError(t(tr, "photo_failed")) }
        }) { Text(t(tr, "photo_pick"), color = th.accent) }
    }
}

/** What was read, one editable card per entry. */
@Composable
fun ReviewList(
    rows: List<ReviewRow>, total: Money?, notice: String?, vm: BudgetViewModel, data: BudgetData, lang: String, th: AppThemeData, tr: Map<String, String>,
    /** Keep the picture of the receipt; null = there is none. */
    attach: Boolean?, onAttach: (Boolean) -> Unit, onChange: (List<ReviewRow>) -> Unit,
) {
    val options = remember(data) { spendOptions(vm) }
    val over = vm.overBudget(rows)
    fun put(r: ReviewRow) = onChange(rows.map { if (it.key == r.key) r else it })

    notice?.let { Text(it, color = kWarn, fontSize = 12.sp, lineHeight = 17.sp) }
    Text(t(tr, "smart_check"), color = th.fg.copy(alpha = 0.7f), fontSize = 13.sp, lineHeight = 18.sp)
    val sum = Money.sum(rows.map { it.money ?: Money.ZERO })
    if (total != null && total != sum) Text(
        t(tr, "smart_total_differs").fill("total", Formats.number(total, LocalLanguage.current)).fill("sum", Formats.number(sum, LocalLanguage.current)), color = kWarn, fontSize = 13.sp, lineHeight = 18.sp,
    )
    rows.forEach { row ->
        val d = row.draft
        Column(
            Modifier.fillMaxWidth().border(1.dp, th.fg.copy(alpha = 0.18f), RoundedCornerShape(16.dp)).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SegmentedToggle(listOf(t(tr, "expenses_lbl"), t(tr, "income_lbl")), if (d.type == TxnType.INCOME) 1 else 0, th) {
                put(row.copy(draft = d.copy(type = if (it == 1) TxnType.INCOME else TxnType.EXPENSE)))
            }
            OutlinedTextField(
                value = row.amount, onValueChange = { put(row.copy(amount = it)) }, label = { Text(t(tr, "amount")) }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), colors = otfColors(th), shape = RoundedCornerShape(12.dp),
                trailingIcon = { Text(data.account(d.accountId)?.currency ?: "", color = th.fg.copy(alpha = 0.6f), fontSize = 12.sp, modifier = Modifier.padding(end = 10.dp)) },
                isError = row.money == null || row.key in over, modifier = Modifier.fillMaxWidth(),
            )
            row.otherCurrency?.let {
                Text(t(tr, "smart_other_currency").fill("currency", it), color = kWarn, fontSize = 12.sp, lineHeight = 16.sp)
            }
            if (d.type == TxnType.EXPENSE) CategoryPicker(data, d.categoryId, options, th, tr, noneLabel = t(tr, "smart_choose")) { put(row.copy(draft = d.copy(categoryId = it))) }
            AccountPicker(data, d.accountId, th, tr) { put(row.copy(draft = d.copy(accountId = it), otherCurrency = null)) }
            OutlinedTextField(
                value = d.text, onValueChange = { put(row.copy(draft = d.copy(text = it))) }, label = { Text(t(tr, if (d.type == TxnType.INCOME) "source" else "description")) },
                singleLine = true, colors = otfColors(th), shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth(),
            )
            DateField(d.date, t(tr, "date"), lang, th, tr) { put(row.copy(draft = d.copy(date = it))) }
            if (d.tags.isNotEmpty()) Text(
                d.tags.mapNotNull { id -> data.tags.firstOrNull { it.id == id }?.let { "#" + it.name } }.joinToString(" "), color = th.accent, fontSize = 12.sp,
            )
            rowProblem(row, over)?.let { Text(t(tr, it), color = kBad, fontSize = 12.sp, lineHeight = 16.sp) }
            if (rows.size > 1) TextButton(onClick = { onChange(rows.filter { it.key != row.key }) }) {
                Text(t(tr, "smart_remove"), color = th.fg.copy(alpha = 0.65f))
            }
        }
    }
    if (attach != null) Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(attach, role = Role.Checkbox, onValueChange = onAttach),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(attach, null, colors = CheckboxDefaults.colors(checkedColor = th.accent, checkmarkColor = th.bg))
        Text(t(tr, "smart_attach"), color = th.fg, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(start = 10.dp))
    }
}
