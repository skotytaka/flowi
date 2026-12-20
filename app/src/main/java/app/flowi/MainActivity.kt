package app.flowi

import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import app.flowi.ui.lock.ForgotPinDialog
import app.flowi.ui.theme.AppThemeData
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.Modifier
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.flowi.domain.model.AppSettings
import app.flowi.ui.Boot
import app.flowi.ui.FlowiApp
import app.flowi.ui.FlowiThemed
import app.flowi.ui.MainViewModel
import app.flowi.ui.MigrationFailedScreen
import app.flowi.ui.dialogs.MigrationReportDialog
import app.flowi.ui.lock.LocalLockManager
import app.flowi.ui.lock.LockScreen
import app.flowi.ui.lock.rememberLockAwareLauncher
import app.flowi.ui.strings.kCurrencies
import app.flowi.ui.strings.t
import app.flowi.ui.theme.kThemes

/** A FragmentActivity because the fingerprint prompt (androidx.biometric) needs one. */
class MainActivity : FragmentActivity() {

    private val main: MainViewModel by viewModels { flowiViewModelFactory { MainViewModel(it) } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val lock = (application as FlowiApplication).lock
        setContent {
            val boot     by main.boot.collectAsStateWithLifecycle()
            val settings by main.settings.collectAsStateWithLifecycle()
            val report   by main.report.collectAsStateWithLifecycle()
            val locked   by lock.locked.collectAsStateWithLifecycle()
            var forgot   by remember { mutableStateOf(false) }
            var resetting by remember { mutableStateOf(false) }
            var resetError by remember { mutableStateOf<String?>(null) }

            /** Lock screen, with "Forgot PIN?" leading to a full reset. */
            @Composable
            fun Locked(theme: String, th: AppThemeData, tr: Map<String, String>) {
                LockScreen(lock, theme, th, tr, onForgot = { resetError = null; forgot = true })
                if (forgot) ForgotPinDialog(th, tr, resetting, resetError, onDismiss = { forgot = false }) {
                    resetting = true
                    lifecycleScope.launch {
                        val failed = withContext(Dispatchers.IO) {
                            (application as FlowiApplication).container.appReset().wipe()
                        }
                        if (failed.isEmpty()) restartFresh()
                        else { resetting = false; resetError = t(tr, "reset_failed").replace("{steps}", failed.joinToString()) }
                    }
                }
            }

            CompositionLocalProvider(LocalLockManager provides lock) {
                when (val b = boot) {
                    Boot.Loading -> Box(
                        Modifier.fillMaxSize().background((kThemes["matcha"] ?: kThemes.getValue("black")).bg)
                    )
                    is Boot.MigrationFailed -> FlowiThemed(AppSettings()) { th, tr ->
                        if (locked) {
                            Locked(AppSettings().theme, th, tr)
                            return@FlowiThemed
                        }
                        val exportOld = rememberLockAwareLauncher(
                            ActivityResultContracts.CreateDocument("application/json")
                        ) { uri ->
                            val json = main.legacyJson()
                            if (uri != null && json != null) {
                                val ok = runCatching {
                                    contentResolver.openOutputStream(uri)?.use { it.write(json.toByteArray(Charsets.UTF_8)) }
                                        ?: error("no stream")
                                }.isSuccess
                                Toast.makeText(this, t(tr, if (ok) "export_done" else "import_error"), Toast.LENGTH_LONG).show()
                            }
                        }
                        MigrationFailedScreen(
                            error = b.error, th = th, tr = tr,
                            onExport = { exportOld.launch("flowi_old_data.json") },
                            onRetry = { main.start() },
                        )
                    }
                    Boot.Ready -> {
                        val s = settings ?: return@CompositionLocalProvider
                        FlowiThemed(s) { th, tr ->
                            if (locked) {
                                // the app's screens are not composed while locked
                                Locked(s.theme, th, tr)
                            } else {
                                FlowiApp(s, th, tr)
                                report?.let { r ->
                                    MigrationReportDialog(r, kCurrencies[s.currency] ?: "$", th, tr) { main.dismissReport() }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    /** Starts Flowi again in a new process, as after a fresh install. */
    private fun restartFresh() {
        startActivity(Intent.makeRestartActivityTask(ComponentName(this, MainActivity::class.java)))
        Runtime.getRuntime().exit(0)
    }
}
