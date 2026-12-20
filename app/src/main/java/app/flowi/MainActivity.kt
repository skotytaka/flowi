package app.flowi

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.flowi.domain.model.AppSettings
import app.flowi.ui.Boot
import app.flowi.ui.FlowiApp
import app.flowi.ui.FlowiThemed
import app.flowi.ui.MainViewModel
import app.flowi.ui.MigrationFailedScreen
import app.flowi.ui.dialogs.MigrationReportDialog
import app.flowi.ui.strings.kCurrencies
import app.flowi.ui.strings.t
import app.flowi.ui.theme.kThemes

class MainActivity : ComponentActivity() {

    private val main: MainViewModel by viewModels { flowiViewModelFactory { MainViewModel(it) } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val boot     by main.boot.collectAsStateWithLifecycle()
            val settings by main.settings.collectAsStateWithLifecycle()
            val report   by main.report.collectAsStateWithLifecycle()

            when (val b = boot) {
                Boot.Loading -> Box(
                    Modifier.fillMaxSize().background((kThemes["matcha"] ?: kThemes.getValue("black")).bg)
                )
                is Boot.MigrationFailed -> FlowiThemed(AppSettings()) { th, tr ->
                    val exportOld = rememberLauncherForActivityResult(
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
                    val s = settings ?: return@setContent
                    FlowiThemed(s) { th, tr ->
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
