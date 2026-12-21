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
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.compose.material3.IconButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import app.flowi.ui.lock.BiometricAvailability
import app.flowi.ui.lock.FingerprintIcon
import app.flowi.ui.lock.biometricAvailability
import app.flowi.ui.lock.isBiometricCancel
import app.flowi.ui.lock.showBiometricPrompt
import kotlinx.coroutines.flow.first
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
import app.flowi.data.db.DefaultAccount
import app.flowi.ui.lock.LocalLockManager
import app.flowi.ui.onboarding.Onboarding
import app.flowi.ui.lock.applyHideInRecents
import app.flowi.ui.lock.LockScreen
import app.flowi.ui.lock.rememberLockAwareLauncher
import app.flowi.domain.currency.Currencies
import app.flowi.ui.strings.t
import app.flowi.ui.theme.kThemes

/** A FragmentActivity because the fingerprint prompt (androidx.biometric) needs one. */
class MainActivity : FragmentActivity() {

    private val main: MainViewModel by viewModels { flowiViewModelFactory { MainViewModel(it) } }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        app.flowi.data.notify.OpenTarget.from(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) app.flowi.data.notify.OpenTarget.from(intent)
        val lock = (application as FlowiApplication).lock
        // before the first frame, then on every change
        applyHideInRecents(lock.config.value.hideInRecents)
        lifecycleScope.launch { lock.config.collect { applyHideInRecents(it.hideInRecents) } }
        setContent {
            val boot     by main.boot.collectAsStateWithLifecycle()
            val settings by main.settings.collectAsStateWithLifecycle()
            val report   by main.report.collectAsStateWithLifecycle()
            val onboarding by main.onboarding.collectAsStateWithLifecycle()
            val locked   by lock.locked.collectAsStateWithLifecycle()
            // keeps the open screen while the lock is shown in its place
            val screens  = rememberSaveableStateHolder()
            var forgot   by remember { mutableStateOf(false) }
            var resetting by remember { mutableStateOf(false) }
            var resetError by remember { mutableStateOf<String?>(null) }

            /** Lock screen, with fingerprint/face and "Forgot PIN?" leading to a full reset. */
            @Composable
            fun Locked(theme: String, th: AppThemeData, tr: Map<String, String>) {
                val cfg by lock.config.collectAsStateWithLifecycle()
                var bioError by remember { mutableStateOf<String?>(null) }
                val bioReady = cfg.biometricEnabled &&
                    remember(cfg) { biometricAvailability(this) == BiometricAvailability.AVAILABLE }
                fun startBiometric() {
                    val cipher = lock.biometricCipher() ?: return     // invalidated: the notice explains
                    showBiometricPrompt(this, lock, cipher, t(tr, "bio_prompt_title"), t(tr, "bio_use_pin"),
                        onSuccess = { lock.unlockWithBiometric(it) },
                        onError = { code, msg -> if (!isBiometricCancel(code)) bioError = msg })
                }
                // ask for the fingerprint once when the lock screen appears
                LaunchedEffect(bioReady) {
                    if (!bioReady) return@LaunchedEffect
                    lifecycle.currentStateFlow.first { it.isAtLeast(Lifecycle.State.RESUMED) }
                    if (!forgot) startBiometric()
                }
                LockScreen(
                    lock, theme, th, tr,
                    onForgot = { resetError = null; forgot = true },
                    notice = if (cfg.biometricInvalidated) t(tr, "bio_changed") else bioError,
                    biometricButton = if (bioReady) {
                        {
                            IconButton(onClick = { bioError = null; startBiometric() },
                                       modifier = Modifier.semantics { contentDescription = t(tr, "bio_button") }) {
                                FingerprintIcon(th.accent)
                            }
                        }
                    } else null,
                )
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
                            } else if (onboarding) {
                                Onboarding(s, DefaultAccount.name(s.language), th, tr, main::setLanguage, main::setTheme, main::finishOnboarding)
                            } else {
                                screens.SaveableStateProvider("app") { FlowiApp(s, th, tr) }
                                report?.let { r ->
                                    MigrationReportDialog(r, Currencies.symbol(s.currency), th, tr) { main.dismissReport() }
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
