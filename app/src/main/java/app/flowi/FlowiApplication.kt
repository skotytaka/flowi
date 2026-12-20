package app.flowi

import android.app.Application
import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.flowi.data.crypto.KeystoreSecretCipher
import app.flowi.data.crypto.SecretBox
import app.flowi.data.db.FlowiDatabase
import app.flowi.data.repository.BackupRepository
import app.flowi.data.repository.BudgetRepository
import app.flowi.data.repository.SettingsRepository
import java.time.Clock

class FlowiApplication : Application() {
    val container: AppContainer by lazy { AppContainer(this) }
}

/** Manual dependency wiring: one instance of each repository for the whole app. */
class AppContainer(context: Context, val clock: Clock = Clock.systemDefaultZone()) {
    val appContext: Context = context.applicationContext
    val database: FlowiDatabase = FlowiDatabase.get(appContext)
    val settings = SettingsRepository(database, SecretBox(KeystoreSecretCipher()))
    val budget = BudgetRepository(database, clock)
    val backup = BackupRepository(database, settings, BuildConfig.VERSION_NAME, clock)
}

/** ViewModel factory that hands the [AppContainer] to [create]. */
inline fun <reified VM : ViewModel> flowiViewModelFactory(
    crossinline create: (AppContainer) -> VM
): ViewModelProvider.Factory = viewModelFactory {
    initializer { create((this[APPLICATION_KEY] as FlowiApplication).container) }
}
