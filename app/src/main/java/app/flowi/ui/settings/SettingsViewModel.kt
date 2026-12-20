package app.flowi.ui.settings

import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.flowi.AppContainer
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

    fun setLanguage(code: String) = viewModelScope.launch { c.settings.setLanguage(code) }
    fun setTheme(key: String) = viewModelScope.launch { c.settings.setTheme(key) }
    fun setCurrency(name: String) = viewModelScope.launch { c.settings.setCurrency(name) }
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

    /** Writes a backup to [uri]; encrypted when [password] is not empty. */
    suspend fun export(uri: Uri, password: String): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val bytes = c.backup.exportFile(password.toCharArray())
            c.appContext.contentResolver.openOutputStream(uri)?.use { it.write(bytes) } ?: error("no stream")
        }.onFailure { Log.e("Flowi", "Export failed", it) }.isSuccess
    }

    suspend fun readFile(uri: Uri): ByteArray? = withContext(Dispatchers.IO) {
        runCatching {
            c.appContext.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: error("no stream")
        }.onFailure { Log.e("Flowi", "Reading the file failed", it) }.getOrNull()
    }

    /** Decrypts (if needed) and checks a backup file. Nothing is written. */
    suspend fun checkImport(bytes: ByteArray, password: String?): ImportCheck = withContext(Dispatchers.Default) {
        try {
            val text = c.backup.decodeFile(bytes, password?.toCharArray())
            c.backup.check(text)
            ImportCheck.Ok(text)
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
    suspend fun import(text: String): MigrationReport? = withContext(Dispatchers.IO) {
        runCatching { c.backup.importJson(text) }
            .onFailure { Log.e("Flowi", "Import failed", it) }.getOrNull()
    }

    fun deleteEverything() = viewModelScope.launch { c.budget.deleteEverything() }
}

sealed interface ImportCheck {
    data class Ok(val json: String) : ImportCheck
    data object NeedsPassword : ImportCheck
    data object WrongPassword : ImportCheck
    data object Unreadable : ImportCheck
}
