package app.flowi

import android.app.Application
import android.content.Context
import android.content.Intent
import androidx.work.WorkManager
import app.flowi.data.security.AndroidKeyDeleter
import app.flowi.data.security.AppReset
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.flowi.data.crypto.KeystoreSecretCipher
import app.flowi.data.crypto.SecretBox
import app.flowi.data.db.FlowiDatabase
import app.flowi.data.security.AndroidBiometricKey
import app.flowi.data.security.AndroidDeviceClock
import app.flowi.data.security.KeystorePinMac
import app.flowi.data.security.LockManager
import app.flowi.data.security.PinHasher
import app.flowi.data.security.SecurityPrefs
import app.flowi.data.repository.BackupRepository
import app.flowi.data.repository.AccountRepository
import app.flowi.data.repository.BudgetRepository
import app.flowi.data.repository.RateRepository
import app.flowi.data.repository.TransferRepository
import app.flowi.data.repository.RecurringRepository
import app.flowi.data.repository.SettingsRepository
import app.flowi.ui.widget.updateWidgets
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.time.Clock

class FlowiApplication : Application() {
    val container: AppContainer by lazy { AppContainer(this) }

    /** App lock. Needs no database, so it is ready before anything else. */
    val lock: LockManager by lazy {
        LockManager(
            prefs = SecurityPrefs(getSharedPreferences(SecurityPrefs.FILE, MODE_PRIVATE)),
            hasher = PinHasher(KeystorePinMac()),
            clock = AndroidDeviceClock(contentResolver),
            biometricKey = AndroidBiometricKey(),
        )
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var widgetJob: Job? = null

    /** From the app's start on, widgets follow every change of the data, the settings and the lock. */
    fun keepWidgetsCurrent() {
        if (widgetJob != null) return
        widgetJob = scope.launch {
            combine(container.budget.observe(), container.settings.observe(), container.rates.observe(), container.recurring.observePending(), lock.config) { _, _, _, _, _ -> }
                .collectLatest {
                    delay(400)      // several writes in a row redraw once
                    runCatching { updateWidgets(this@FlowiApplication) }.onFailure { Log.e("Flowi", "Widgets were not updated", it) }
                }
        }
    }

    override fun onCreate() {
        super.onCreate()
        ProcessLifecycleOwner.get().lifecycle.addObserver(lock)
    }
}

/** Manual dependency wiring: one instance of each repository for the whole app. */
class AppContainer(context: Context, val clock: Clock = Clock.systemDefaultZone()) {
    val appContext: Context = context.applicationContext

    /** The current day. Screens left open past midnight follow it; [refreshToday] is called while one is visible. */
    val today = kotlinx.coroutines.flow.MutableStateFlow(java.time.LocalDate.now(clock))
    fun refreshToday() { today.value = java.time.LocalDate.now(clock) }
    val database: FlowiDatabase = FlowiDatabase.get(appContext)
    val settings = SettingsRepository(database, SecretBox(KeystoreSecretCipher()))
    val budget = BudgetRepository(database, clock)
    val accounts = AccountRepository(database, clock)
    val rates = RateRepository(database, clock = clock)
    val transfers = TransferRepository(database, clock)
    val recurring = RecurringRepository(database, clock)
    val onboarding = app.flowi.data.repository.OnboardingRepository(database, settings, budget, accounts)
    val savedFilters = app.flowi.data.repository.SavedFilterRepository(database)
    val favourites = app.flowi.data.repository.TemplateRepository(database)
    val tags = app.flowi.data.repository.TagRepository(database)
    val plan = app.flowi.data.repository.PlanRepository(database, budget, rates, clock)
    val notifier = app.flowi.data.notify.Notifier(appContext, settings, budget, recurring, rates, clock)
    val photos = app.flowi.data.photo.PhotoStore(appContext)
    val places = app.flowi.data.place.PlaceFinder(appContext)

    /** There is an app that turns speech into text (Flowi opens it; it needs no microphone permission itself). */
    fun speechAvailable(): Boolean =
        Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH).resolveActivity(appContext.packageManager) != null

    /** Removes photos no entry uses any more. */
    suspend fun cleanPhotos(minAgeMs: Long = 0): Int = photos.cleanup(minAgeMs) { database.txnDao().photoNames().toSet() }

    suspend fun photoFiles(): List<java.io.File> =
        database.txnDao().photoNames().mapNotNull { n -> photos.file(n)?.takeIf { it.isFile } }

    val backup = BackupRepository(database, settings, BuildConfig.VERSION_NAME, clock)

    /** "Forgot PIN": wipes everything back to a fresh install. */
    fun appReset() = AppReset(
        db = database,
        prefs = listOf(SecurityPrefs.FILE, BackupRepository.LEGACY_PREFS_FILE)
            .map { appContext.getSharedPreferences(it, Context.MODE_PRIVATE) },
        dirs = listOf(appContext.filesDir, appContext.cacheDir),
        keys = AndroidKeyDeleter(),
        cancelBackgroundWork = { WorkManager.getInstance(appContext).cancelAllWork() },
        releaseFolderAccess = {
            val cr = appContext.contentResolver
            cr.persistedUriPermissions.forEach {
                cr.releasePersistableUriPermission(it.uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            }
        },
    )
}

/** ViewModel factory that hands the [AppContainer] to [create]. */
inline fun <reified VM : ViewModel> flowiViewModelFactory(
    crossinline create: (AppContainer) -> VM
): ViewModelProvider.Factory = viewModelFactory {
    initializer { create((this[APPLICATION_KEY] as FlowiApplication).container) }
}
