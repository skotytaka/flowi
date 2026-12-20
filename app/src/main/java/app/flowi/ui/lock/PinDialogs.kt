package app.flowi.ui.lock

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flowi.data.security.LockManager
import app.flowi.data.security.PinHasher
import app.flowi.data.security.PinResult
import app.flowi.ui.strings.t
import app.flowi.ui.theme.AppThemeData
import app.flowi.ui.theme.kBad
import kotlinx.coroutines.launch

@Composable
private fun PinDialogFrame(
    title: String,
    entered: String,
    slots: Int,
    message: String?,
    busy: Boolean,
    th: AppThemeData,
    tr: Map<String, String>,
    onDigit: (Char) -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
    okKey: (@Composable () -> Unit)?,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, color = th.fg, fontWeight = FontWeight.Bold, fontSize = 17.sp) },
        text = {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                PinDots(slots, entered.length, th)
                Text(
                    if (busy) t(tr, "pin_saving") else message.orEmpty(),
                    color = if (busy) th.fg.copy(alpha = 0.6f) else kBad,
                    fontSize = 13.sp, textAlign = TextAlign.Center
                )
                PinPad(th, t(tr, "pin_delete_digit"), enabled = !busy, onDigit = onDigit, onDelete = onDelete, bottomStart = okKey)
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(t(tr, "cancel"), color = th.fg.copy(alpha = 0.6f)) }
        },
        containerColor = th.cardBg,
        shape = RoundedCornerShape(24.dp)
    )
}

/** Choose a new PIN: 4 to 6 digits, typed twice. [onDone] saves it. */
@Composable
fun PinSetupDialog(
    th: AppThemeData,
    tr: Map<String, String>,
    onDismiss: () -> Unit,
    onDone: suspend (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var first by remember { mutableStateOf<String?>(null) }
    var entered by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    fun next() {
        val f = first
        when {
            f == null -> { first = entered; entered = ""; message = null }
            f == entered -> {
                busy = true
                scope.launch { onDone(f); busy = false }
            }
            else -> { first = null; entered = ""; message = t(tr, "pin_mismatch") }
        }
    }

    PinDialogFrame(
        title = t(tr, if (first == null) "pin_create" else "pin_repeat"),
        entered = entered, slots = first?.length ?: 0, message = message, busy = busy, th = th, tr = tr,
        onDigit = { d ->
            if (entered.length < 6) entered += d
            // the second entry is checked as soon as it is as long as the first
            if (first != null && entered.length == first!!.length) next()
        },
        onDelete = { entered = entered.dropLast(1) },
        onDismiss = { if (!busy) onDismiss() },
        okKey = if (first == null) {
            {
                TextButton(onClick = { next() }, enabled = PinHasher.isValidPin(entered) && !busy) {
                    Text(t(tr, "next"), color = th.accent, fontWeight = FontWeight.Bold, maxLines = 1)
                }
            }
        } else null,
    )
}

/**
 * Asks for the current PIN and runs [action] with it (turn the lock off,
 * change the PIN...). Wrong PINs count towards the same wait as the lock screen.
 */
@Composable
fun PinCheckDialog(
    lock: LockManager,
    th: AppThemeData,
    tr: Map<String, String>,
    onDismiss: () -> Unit,
    action: suspend (String) -> PinResult,
    onOk: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var entered by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var attempt by remember { mutableStateOf(0) }
    val waitLeft = rememberLockoutLeft(lock, attempt)
    val length = lock.pinLength

    PinDialogFrame(
        title = t(tr, "pin_current"),
        entered = entered, slots = length,
        message = if (waitLeft > 0) t(tr, "pin_locked_out").replace("{time}", formatWait(waitLeft)) else message,
        busy = false, th = th, tr = tr,
        onDigit = { d ->
            if (busy || waitLeft > 0 || entered.length >= 6) return@PinDialogFrame
            entered += d
            message = null
            if (entered.length == length) {
                busy = true
                val pin = entered
                scope.launch {
                    val r = action(pin)
                    entered = ""; busy = false; attempt++
                    if (r == PinResult.Ok) onOk() else message = pinMessage(r, tr)
                }
            }
        },
        onDelete = { entered = entered.dropLast(1) },
        onDismiss = onDismiss,
        okKey = null,
    )
}
