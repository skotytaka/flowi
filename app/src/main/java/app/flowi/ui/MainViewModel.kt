package app.flowi.ui

import android.content.Context
import android.util.Log
import app.flowi.data.fx.RatesWorker
import app.flowi.data.recurring.RecurringWorker
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.flowi.AppContainer
import app.flowi.data.backup.AutoBackupFrequency
import app.flowi.data.backup.AutoBackupWorker
import app.flowi.data.db.SettingKeys
import app.flowi.data.legacy.MigrationReport
import app.flowi.data.repository.BackupRepository
import app.flowi.data.repository.FirstSteps
import app.flowi.domain.model.AppSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Startup state of the app. */
sealed interface Boot {
    data object Loading : Boot
    data object Ready : Boot
    /**
     * The 0.9.7 data could not be moved safely. It stays where it is, untouched;
     * the user can export it or try again. Nothing is written to the database.
     */
    data class MigrationFailed(val error: String) : Boot
}

/** App-wide state: startup, settings (theme, language, currency) and the one-time report. */
class MainViewModel(private val c: AppContainer) : ViewModel() {

    private val _boot = MutableStateFlow<Boot>(Boot.Loading)
    val boot: StateFlow<Boot> = _boot.asStateFlow()

    val settings: StateFlow<AppSettings?> =
        c.settings.observe().stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val _report = MutableStateFlow<MigrationReport?>(null)
    val report: StateFlow<MigrationReport?> = _report.asStateFlow()

    /** The first-start pages are shown (fresh install only). */
    private val _onboarding = MutableStateFlow(false)
    val onboarding: StateFlow<Boolean> = _onboarding.asStateFlow()

    fun setLanguage(code: String) { viewModelScope.launch { c.settings.setLanguage(code) } }
    fun setTheme(key: String) { viewModelScope.launch { c.settings.setTheme(key) } }

    fun finishOnboarding(steps: FirstSteps?, importBackup: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { if (steps == null) c.onboarding.markDone() else c.onboarding.apply(steps) }
                .onFailure { Log.e("Flowi", "First steps were not saved", it) }
            if (importBackup) app.flowi.data.notify.OpenTarget.request.value = app.flowi.data.notify.OpenTarget.SETTINGS
            _onboarding.value = false
        }
    }

    init { start() }

    fun start() {
        _boot.value = Boot.Loading
        viewModelScope.launch(Dispatchers.IO) {
            val prefs = c.appContext.getSharedPreferences(BackupRepository.LEGACY_PREFS_FILE, Context.MODE_PRIVATE)
            val error = runCatching { c.backup.migrateLegacyPrefs(prefs) }.exceptionOrNull()
            if (error != null) {
                Log.e("Flowi", "Legacy migration failed; keeping old data", error)
                _boot.value = Boot.MigrationFailed(error.message ?: error.javaClass.simpleName)
                return@launch
            }
            // before the first account gets its name
            val first = c.onboarding.isNeeded()
            if (first) c.onboarding.suggestLanguage(java.util.Locale.getDefault().language, app.flowi.ui.strings.kLanguageNames.keys)
            _onboarding.value = first
            c.budget.ensureUnallocated()
            c.budget.ensureDefaultAccount()
            // 1.0.0-alpha01 kept the API key in plain text
            runCatching { c.settings.encryptPlainApiKey() }
                .onFailure { Log.e("Flowi", "Could not encrypt the API key; left as it was", it) }
            _report.value = c.backup.pendingReport()
            // keep the daily automatic-backup check scheduled (or cancelled)
            runCatching {
                AutoBackupWorker.sync(c.appContext, AutoBackupFrequency.of(c.settings.get(SettingKeys.AUTO_BACKUP_FREQUENCY)))
            }.onFailure { Log.e("Flowi", "Could not schedule automatic backup", it) }
            runCatching { RatesWorker.schedule(c.appContext) }
                .onFailure { Log.e("Flowi", "Could not schedule exchange-rate updates", it) }
            // recurring entries due since the last run (the phone may have been off)
            runCatching { c.recurring.catchUp() }
                .onFailure { Log.e("Flowi", "Recurring catch-up failed", it) }
            // money carried into budget months that began since the last start
            runCatching { c.plan.updateRollovers() }
                .onFailure { Log.e("Flowi", "Rollover failed", it) }
            runCatching { c.notifier.afterChange() }
                .onFailure { Log.e("Flowi", "Notifications failed", it) }
            runCatching { RecurringWorker.schedule(c.appContext) }
                .onFailure { Log.e("Flowi", "Could not schedule recurring entries", it) }
            _boot.value = Boot.Ready
            (c.appContext as? app.flowi.FlowiApplication)?.keepWidgetsCurrent()
            // photos of deleted entries, or of a dialog that was never saved; not new
            // ones: Android may have closed the app while that dialog was open
            runCatching { c.cleanPhotos(minAgeMs = 24 * 3600_000L) }.onFailure { Log.e("Flowi", "Photo cleanup failed", it) }
        }
    }

    fun dismissReport() {
        _report.value = null
        viewModelScope.launch(Dispatchers.IO) { c.backup.clearPendingReport() }
    }

    /** The untouched 0.9.7 data, for "export old data" after a failed migration. */
    fun legacyJson(): String? =
        c.appContext.getSharedPreferences(BackupRepository.LEGACY_PREFS_FILE, Context.MODE_PRIVATE)
            .getString(BackupRepository.LEGACY_PREFS_KEY, null)
}
