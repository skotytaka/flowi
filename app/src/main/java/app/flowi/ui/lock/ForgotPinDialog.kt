package app.flowi.ui.lock

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flowi.ui.strings.t
import app.flowi.ui.theme.AppThemeData
import app.flowi.ui.theme.kBad
import app.flowi.ui.theme.otfColors
import java.util.Locale

/** True when [typed] is the confirmation word, ignoring case and spaces around it. */
fun isResetWord(typed: String, word: String): Boolean =
    word.isNotBlank() && typed.trim().uppercase(Locale.ROOT) == word.trim().uppercase(Locale.ROOT)

/**
 * "Forgot PIN?": explains that the data lives only on this phone, so the
 * only way back in is resetting the app, which deletes everything. The user
 * must type a confirmation word in their language.
 */
@Composable
fun ForgotPinDialog(
    th: AppThemeData,
    tr: Map<String, String>,
    busy: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    onReset: () -> Unit,
) {
    val word = t(tr, "reset_word")
    var typed by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(t(tr, "forgot_title"), color = th.fg, fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(t(tr, "forgot_text"), color = th.fg, fontSize = 14.sp, lineHeight = 20.sp)
                Text(t(tr, "forgot_export_first"), color = th.fg.copy(alpha = 0.7f), fontSize = 13.sp, lineHeight = 18.sp)
                Text(t(tr, "forgot_type").replace("{word}", word), color = kBad, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                OutlinedTextField(
                    value = typed, onValueChange = { typed = it }, singleLine = true, enabled = !busy,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false),
                    colors = otfColors(th), shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()
                )
                error?.let { Text(it, color = kBad, fontSize = 12.sp) }
            }
        },
        confirmButton = {
            TextButton(onClick = onReset, enabled = !busy && isResetWord(typed, word)) {
                Text(t(tr, if (busy) "resetting" else "reset_app"), color = kBad, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !busy) { Text(t(tr, "cancel"), color = th.fg.copy(alpha = 0.6f)) }
        },
        containerColor = th.cardBg,
        shape = RoundedCornerShape(24.dp)
    )
}
