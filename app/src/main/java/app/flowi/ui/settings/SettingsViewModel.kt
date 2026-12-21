package app.flowi.ui.settings

import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import android.content.Intent
import androidx.documentfile.provider.DocumentFile
import app.flowi.AppContainer
import app.flowi.data.backup.AutoBackupFrequency
import app.flowi.data.backup.AutoBackupPolicy
import app.flowi.data.backup.FullBackup
import app.flowi.data.backup.AutoBackupWorker
import app.flowi.data.db.SettingKeys
import app.flowi.data.repository.DeletePreview
import app.flowi.domain.currency.MoneyConverter
import app.flowi.domain.model.Category
import app.flowi.data.crypto.BackupDecryptionException
import app.flowi.data.repository.PasswordRequiredException
import app.flowi.data.legacy.MigrationReport
import app.flowi.domain.model.AppSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Settings screen: preferences, AI key, backup export/import. */
class SettingsViewModel(private val c: AppContainer) : ViewModel() {

    val settings: StateFlow<AppSettings> =
        c.settings.observe().stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())

    val apiKey: StateFlow<String> =
        c.settings.observeApiKey().stateIn(viewModelScope, SharingStarted.Eagerly, "")

    val notifyPrefs: StateFlow<app.flowi.domain.notify.NotificationPrefs> = c.settings.observeAll().map { m ->
        app.flowi.domain.notify.NotificationPrefs(
            bills = m[SettingKeys.NOTIFY_BILLS] == "1",
            billDays = m[SettingKeys.NOTIFY_BILL_DAYS]?.toIntOrNull()?.coerceIn(0, 3) ?: 1,
            lowCategory = m[SettingKeys.NOTIFY_LOW] == "1",
            inbox = m[SettingKeys.NOTIFY_INBOX] == "1",
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, app.flowi.domain.notify.NotificationPrefs())

    fun setNotifyPrefs(p: app.flowi.domain.notify.NotificationPrefs) = viewModelScope.launch {
        c.notifier.setPrefs(p)
        c.notifier.createChannels(settings.value.language)
    }

    /** False when Android blocks Flowi's notifications. */
    fun canNotify(): Boolean = c.notifier.canPost()

    fun setLanguage(code: String) = viewModelScope.launch { c.settings.setLanguage(code) }
    fun setTheme(key: String) = viewModelScope.launch { c.settings.setTheme(key) }
    fun setCurrency(code: String) = viewModelScope.launch { c.settings.setCurrency(code) }
    fun setHomeLayout(l: app.flowi.domain.model.HomeLayout) = viewModelScope.launch { c.settings.put(SettingKeys.HOME_LAYOUT, l.save()) }
    fun setMonthResetDay(day: Int) = viewModelScope.launch { c.settings.setMonthResetDay(day) }
    fun setAiProvider(key: String) = viewModelScope.launch { c.settings.setAiProvider(key) }
    // Typing in the key field: the latest value is encrypted and saved after a
    // short pause, so not every keystroke goes through the Keystore.
    private val keyEdits = MutableSharedFlow<String>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    init {
        viewModelScope.launch {
            keyEdits.collectLatest { key ->
                delay(400)
                withContext(NonCancellable) { c.settings.setApiKey(key.trim()) }
            }
        }
    }

    fun setApiKey(key: String) { keyEdits.tryEmit(key) }

    // ── Automatic backup ──

    val autoBackup: StateFlow<AutoBackupUi> = c.settings.observeAll()
        .map { m ->
            val tree = m[SettingKeys.AUTO_BACKUP_TREE_URI]
            AutoBackupUi(
                frequency   = AutoBackupFrequency.of(m[SettingKeys.AUTO_BACKUP_FREQUENCY]),
                folderUri   = tree,
                folderName  = tree?.let { folderName(it) },
                keep        = AutoBackupPolicy.keepFrom(m[SettingKeys.AUTO_BACKUP_KEEP]),
                photos      = m[SettingKeys.AUTO_BACKUP_PHOTOS] == "1",
                hasPassword = m[SettingKeys.AUTO_BACKUP_PASSWORD_ENC] != null,
                lastSuccess = m[SettingKeys.AUTO_BACKUP_LAST_SUCCESS]?.toLongOrNull(),
                lastError   = m[SettingKeys.AUTO_BACKUP_LAST_ERROR]?.let { e ->
                    val (time, key) = e.split('|', limit = 2).let { it[0] to it.getOrElse(1) { "" } }
                    time.toLongOrNull()?.let { it to key }
                },
            )
        }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.Eagerly, AutoBackupUi())

    private fun folderName(uri: String): String? = runCatching {
        DocumentFile.fromTreeUri(c.appContext, Uri.parse(uri))?.name
    }.getOrNull()

    fun setAutoFrequency(f: AutoBackupFrequency) = viewModelScope.launch {
        c.settings.put(SettingKeys.AUTO_BACKUP_FREQUENCY, f.key)
        AutoBackupWorker.sync(c.appContext, f)
    }

    fun setAutoKeep(n: Int) = viewModelScope.launch { c.settings.put(SettingKeys.AUTO_BACKUP_KEEP, n.toString()) }

    /** Keeps access to the chosen folder across restarts and gives up the old one. */
    fun setAutoFolder(uri: Uri) = viewModelScope.launch(Dispatchers.IO) {
        val cr = c.appContext.contentResolver
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching { cr.takePersistableUriPermission(uri, flags) }
            .onFailure { Log.e("Flowi", "Could not keep folder access", it); return@launch }
        val old = c.settings.get(SettingKeys.AUTO_BACKUP_TREE_URI)
        c.settings.put(SettingKeys.AUTO_BACKUP_TREE_URI, uri.toString())
        c.settings.remove(SettingKeys.AUTO_BACKUP_LAST_ERROR)
        if (old != null && old != uri.toString()) runCatching { cr.releasePersistableUriPermission(Uri.parse(old), flags) }
    }

    private val autoPasswordEdits = MutableSharedFlow<String>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    init {
        viewModelScope.launch {
            autoPasswordEdits.collectLatest { pw ->
                delay(400)
                withContext(NonCancellable) { c.settings.putSecret(SettingKeys.AUTO_BACKUP_PASSWORD_ENC, pw) }
            }
        }
    }

    /** Empty = automatic backups are plain JSON. */
    fun setAutoPassword(pw: String) { autoPasswordEdits.tryEmit(pw) }

    suspend fun autoPassword(): String = c.settings.getSecret(SettingKeys.AUTO_BACKUP_PASSWORD_ENC)

    fun setAutoPhotos(on: Boolean) = viewModelScope.launch { c.settings.put(SettingKeys.AUTO_BACKUP_PHOTOS, if (on) "1" else "0") }

    fun backupNow() = AutoBackupWorker.runNow(c.appContext)

    /**
     * Writes a backup to [uri]; encrypted when [password] is not empty, as a
     * full .zip backup when it should have the [photos] in it.
     */
    suspend fun export(uri: Uri, password: String, photos: Boolean = false): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val json = if (photos) c.backup.exportJson() else ""
            val bytes = if (photos) ByteArray(0) else c.backup.exportFile(password.toCharArray())
            val files = if (photos) c.photoFiles() else emptyList()
            c.appContext.contentResolver.openOutputStream(uri)?.use {
                if (photos) FullBackup.write(it, json, files, password.toCharArray()) else it.write(bytes)
            } ?: error("no stream")
        }.onFailure { Log.e("Flowi", "Export failed", it) }.isSuccess
    }

    private val importDir get() = java.io.File(c.appContext.cacheDir, "import")

    /** Copies the chosen file into the app's cache (a full backup can be large). */
    suspend fun readFile(uri: Uri): java.io.File? = withContext(Dispatchers.IO) {
        runCatching {
            importDir.mkdirs()
            val f = java.io.File(importDir, "file")
            c.appContext.contentResolver.openInputStream(uri)?.use { i -> f.outputStream().use { i.copyTo(it) } } ?: error("no stream")
            f
        }.onFailure { Log.e("Flowi", "Reading the file failed", it) }.getOrNull()
    }

    /** Removes the copy and unpacked photos of an import that ended or was cancelled. */
    fun endImport() = viewModelScope.launch(Dispatchers.IO) { importDir.deleteRecursively() }

    /** Decrypts (if needed) and checks a backup file. Nothing is written. */
    suspend fun checkImport(file: java.io.File, password: String?): ImportCheck = withContext(Dispatchers.IO) {
        try {
            val start = file.inputStream().use { s -> ByteArray(8).let { b -> b.copyOf(s.read(b).coerceAtLeast(0)) } }
            if (FullBackup.isFullBackup(start)) {
                val content = FullBackup.read(file, password?.toCharArray(), java.io.File(importDir, "unpacked"))
                c.backup.check(content.json)
                ImportCheck.Ok(content.json, content.photos)
            } else {
                val text = c.backup.decodeFile(file.readBytes(), password?.toCharArray())
                c.backup.check(text)
                ImportCheck.Ok(text)
            }
        } catch (_: PasswordRequiredException) {
            ImportCheck.NeedsPassword
        } catch (e: BackupDecryptionException) {
            Log.w("Flowi", "Backup could not be decrypted", e)
            ImportCheck.WrongPassword
        } catch (e: Exception) {
            Log.e("Flowi", "Import check failed", e)
            ImportCheck.Unreadable
        }
    }

    /** Replaces all data with the file; null (and nothing changed) on failure. */
    suspend fun import(check: ImportCheck.Ok): MigrationReport? = withContext(Dispatchers.IO) {
        // photos first and held, so no entry is ever saved without its photo
        check.photos.keys.forEach { c.photos.hold(it) }
        val report = runCatching {
            check.photos.forEach { (name, file) -> c.photos.restore(name, file) }
            c.backup.importJson(check.json)
        }.onFailure { Log.e("Flowi", "Import failed", it) }.getOrNull()
        check.photos.keys.forEach { c.photos.release(it) }
        runCatching { c.cleanPhotos() }
        importDir.deleteRecursively()
        report
    }

    // ── Delete data ──

    /** All categories, archived ones too (their old expenses can be deleted); Unallocated last. */
    val categories: StateFlow<List<Category>> = c.budget.observe()
        .map { d -> d.spendable + d.categories.filter { it.isArchived }.sortedBy { it.name } + listOfNotNull(d.unallocated) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Totals in previews are in the main currency, like everywhere else. */
    private suspend fun converter() = MoneyConverter(settings.value.currency, c.rates.table())

    suspend fun previewRange(from: String, to: String): DeletePreview? = c.budget.previewRange(from, to, converter())
    suspend fun previewCategory(id: Long): DeletePreview = c.budget.previewCategory(id, converter())
    suspend fun previewAll(): DeletePreview = c.budget.previewAll(converter())
    suspend fun deleteRange(from: String, to: String) = c.budget.deleteRange(from, to).also { cleanPhotos() }
    suspend fun deleteCategoryData(id: Long, alsoCategory: Boolean) = c.budget.deleteCategoryData(id, alsoCategory).also { cleanPhotos() }
    suspend fun deleteAll() = c.budget.deleteEverything().also { cleanPhotos() }

    private suspend fun cleanPhotos() { runCatching { c.cleanPhotos() }.onFailure { Log.e("Flowi", "Photo cleanup failed", it) } }
}

sealed interface ImportCheck {
    data class Ok(val json: String, val photos: Map<String, java.io.File> = emptyMap()) : ImportCheck
    data object NeedsPassword : ImportCheck
    data object WrongPassword : ImportCheck
    data object Unreadable : ImportCheck
}

data class AutoBackupUi(
    val frequency: AutoBackupFrequency = AutoBackupFrequency.OFF,
    val folderUri: String? = null,
    val folderName: String? = null,
    val keep: Int = AutoBackupPolicy.DEFAULT_KEEP,
    val photos: Boolean = false,
    val hasPassword: Boolean = false,
    val lastSuccess: Long? = null,
    /** Time and message key of the last failure, cleared by the next success. */
    val lastError: Pair<Long, String>? = null,
)
