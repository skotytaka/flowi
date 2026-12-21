package app.flowi.ui.lock

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flowi.data.security.LockManager
import app.flowi.data.security.PinResult
import app.flowi.ui.strings.plural
import app.flowi.ui.strings.t
import app.flowi.ui.theme.AppThemeData
import app.flowi.ui.theme.flowiLogoRes
import app.flowi.ui.theme.kBad
import app.flowi.ui.theme.kWarn
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** "1:05" or "1:00:00". */
fun formatWait(ms: Long): String {
    val s = (ms + 999) / 1000
    val h = s / 3600; val m = (s % 3600) / 60; val sec = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
}

/** Message for a PIN check, or null when it succeeded. */
fun pinMessage(r: PinResult, tr: Map<String, String>): String? = when (r) {
    PinResult.Ok -> null
    is PinResult.Wrong -> when {
        r.lockoutMs > 0 -> t(tr, "pin_locked_out").replace("{time}", formatWait(r.lockoutMs))
        r.attemptsLeft in 1..3 -> plural(tr, "pin_wrong_left", r.attemptsLeft)
        else -> t(tr, "pin_wrong")
    }
    is PinResult.LockedOut -> t(tr, "pin_locked_out").replace("{time}", formatWait(r.remainingMs))
    PinResult.KeyMissing -> t(tr, "pin_key_missing")
}

/** Counts down a running wait after wrong PINs; 0 when there is none. */
@Composable
fun rememberLockoutLeft(lock: LockManager, trigger: Any?): Long {
    var left by remember { mutableLongStateOf(lock.lockout.remainingMs()) }
    LaunchedEffect(trigger) {
        while (true) {
            left = lock.lockout.remainingMs()
            if (left <= 0) break
            delay(500)
        }
    }
    return left
}

/**
 * Drawn instead of the app while it is locked: the app's screens are not
 * composed at all. Back sends Flowi to the background; it never skips the lock.
 */
@Composable
fun LockScreen(
    lock: LockManager,
    theme: String,
    th: AppThemeData,
    tr: Map<String, String>,
    onForgot: (() -> Unit)?,
    notice: String? = null,
    biometricButton: (@Composable () -> Unit)? = null,
) {
    val activity = LocalContext.current as? Activity
    BackHandler { activity?.moveTaskToBack(true) }

    val scope = rememberCoroutineScope()
    val length = lock.pinLength
    var entered by remember { mutableStateOf("") }
    var checking by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableStateOf(0) }
    val waitLeft = rememberLockoutLeft(lock, attempt)
    val blocked = waitLeft > 0

    fun submit() {
        if (checking) return
        checking = true
        val pin = entered
        scope.launch {
            val r = lock.unlock(pin)
            entered = ""
            message = pinMessage(r, tr)
            attempt++
            checking = false
        }
    }

    Column(
        Modifier.fillMaxSize().background(th.bg).systemBarsPadding()
            .verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(18.dp, Alignment.CenterVertically)
    ) {
        Image(
            painter = painterResource(flowiLogoRes(theme)), contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(64.dp).clip(RoundedCornerShape(18.dp))
        )
        Text(t(tr, "pin_enter"), color = th.fg, fontSize = 18.sp, fontWeight = FontWeight.SemiBold,
             textAlign = TextAlign.Center)
        notice?.let {
            Text(it, color = kWarn, fontSize = 13.sp, lineHeight = 18.sp, textAlign = TextAlign.Center,
                 modifier = Modifier.fillMaxWidth())
        }
        PinDots(length, entered.length, th)
        Text(
            when {
                blocked -> t(tr, "pin_locked_out").replace("{time}", formatWait(waitLeft))
                else -> message.orEmpty()
            },
            color = kBad, fontSize = 13.sp, textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp)
        )
        PinPad(
            th = th,
            deleteLabel = t(tr, "pin_delete_digit"),
            enabled = !checking && !blocked,
            onDigit = { d ->
                if (entered.length < 6) {
                    entered += d
                    if (message != null) message = null
                    if (length > 0 && entered.length == length) submit()
                }
            },
            onDelete = { entered = entered.dropLast(1) },
            bottomStart = biometricButton,
        )
        onForgot?.let { TextButton(onClick = it) { Text(t(tr, "forgot_pin"), color = th.fg.copy(alpha = 0.6f), fontSize = 13.sp) } }
        Spacer(Modifier.height(4.dp))
    }
}
