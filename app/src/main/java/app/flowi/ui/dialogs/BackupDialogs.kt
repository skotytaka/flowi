package app.flowi.ui.dialogs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.drop
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flowi.ui.strings.t
import app.flowi.ui.theme.AppThemeData
import app.flowi.ui.theme.kBad
import app.flowi.ui.theme.kWarn
import app.flowi.ui.theme.otfColors

/**
 * A masked password field. [initial] is shown when it first appears; every
 * change is reported through [onChange].
 */
@Composable
fun PasswordField(initial: String, label: String, th: AppThemeData, onChange: (String) -> Unit) {
    val state = rememberTextFieldState(initial)
    val latest by rememberUpdatedState(onChange)
    LaunchedEffect(state) {
        snapshotFlow { state.text.toString() }.drop(1).collect { latest(it) }
    }
    OutlinedSecureTextField(
        state = state,
        label = { Text(label) },
        colors = otfColors(th),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth()
    )
}

/**
 * Before exporting: an optional password (typed twice). With a password the
 * file is encrypted (.flowi); without one it is plain JSON and a warning says
 * anyone with the file can read it.
 */
@Composable
fun ExportBackupDialog(
    tr: Map<String, String>,
    th: AppThemeData,
    onDismiss: () -> Unit,
    onExport: (password: String, photos: Boolean) -> Unit,
) {
    var password by remember { mutableStateOf("") }
    var repeat   by remember { mutableStateOf("") }
    var mismatch by remember { mutableStateOf(false) }
    var photos   by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(t(tr, "export_data"), color = th.fg, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                androidx.compose.foundation.layout.Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    androidx.compose.material3.Checkbox(
                        photos, { photos = it },
                        colors = androidx.compose.material3.CheckboxDefaults.colors(checkedColor = th.accent, checkmarkColor = th.bg)
                    )
                    Text(t(tr, "export_with_photos"), color = th.fg, fontSize = 13.sp)
                }
                if (!photos) Text(t(tr, "export_no_photos_note"), color = th.fg.copy(alpha = 0.55f), fontSize = 11.sp, lineHeight = 15.sp)
                PasswordField(password, t(tr, "backup_password"), th) { password = it; mismatch = false }
                if (password.isNotEmpty()) {
                    PasswordField(repeat, t(tr, "backup_password_repeat"), th) { repeat = it; mismatch = false }
                }
                when {
                    mismatch -> Text(t(tr, "password_mismatch"), color = kBad, fontSize = 12.sp)
                    password.isEmpty() -> Text(t(tr, "export_plain_warning"), color = kWarn, fontSize = 12.sp, lineHeight = 16.sp)
                    else -> Text(t(tr, "export_encrypted_note"), color = th.fg.copy(alpha = 0.6f), fontSize = 12.sp, lineHeight = 16.sp)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (password.isNotEmpty() && password != repeat) { mismatch = true; return@TextButton }
                onExport(password, photos)
            }) { Text(t(tr, "export_data"), color = th.accent, fontWeight = FontWeight.Bold) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(t(tr, "cancel"), color = th.fg.copy(alpha = 0.6f)) }
        },
        containerColor = th.cardBg,
        shape = RoundedCornerShape(24.dp)
    )
}

/** Asks for the password of an encrypted backup. [error] shows under the field. */
@Composable
fun BackupPasswordDialog(
    error: String?,
    tr: Map<String, String>,
    th: AppThemeData,
    onDismiss: () -> Unit,
    onPassword: (String) -> Unit,
) {
    var password by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(t(tr, "import_password_title"), color = th.fg, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                PasswordField(password, t(tr, "password"), th) { password = it }
                if (error != null) Text(error, color = kBad, fontSize = 12.sp)
            }
        },
        confirmButton = {
            TextButton(onClick = { if (password.isNotEmpty()) onPassword(password) }) {
                Text(t(tr, "ok"), color = th.accent, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(t(tr, "cancel"), color = th.fg.copy(alpha = 0.6f)) }
        },
        containerColor = th.cardBg,
        shape = RoundedCornerShape(24.dp)
    )
}
