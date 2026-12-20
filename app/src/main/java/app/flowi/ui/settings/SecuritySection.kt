package app.flowi.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flowi.data.security.LockGrace
import app.flowi.ui.components.AccordionSection
import app.flowi.ui.components.SquareSegmented
import app.flowi.ui.lock.LocalLockManager
import app.flowi.ui.lock.PinCheckDialog
import app.flowi.ui.lock.PinSetupDialog
import app.flowi.ui.strings.t
import app.flowi.ui.theme.AppThemeData

/** A label (with an optional note under it) and a switch. */
@Composable
fun SwitchRow(label: String, note: String?, checked: Boolean, th: AppThemeData, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, color = th.fg.copy(alpha = if (enabled) 1f else 0.5f), fontSize = 14.sp)
            note?.let { Text(it, color = th.fg.copy(alpha = 0.5f), fontSize = 11.sp, lineHeight = 15.sp) }
        }
        Spacer(Modifier.width(10.dp))
        Switch(
            checked = checked, onCheckedChange = onChange, enabled = enabled,
            colors = SwitchDefaults.colors(
                checkedThumbColor = th.bg, checkedTrackColor = th.accent,
                uncheckedThumbColor = th.fg.copy(alpha = 0.6f), uncheckedTrackColor = th.fg.copy(alpha = 0.1f),
                uncheckedBorderColor = th.fg.copy(alpha = 0.3f)
            )
        )
    }
}

private enum class PinFlow { NONE, CREATE, DISABLE, CHANGE_CHECK, CHANGE_NEW }

/** Settings → Security: app lock, PIN, grace period. */
@Composable
fun SecuritySection(th: AppThemeData, tr: Map<String, String>) {
    val lock = LocalLockManager.current ?: return
    val cfg by lock.config.collectAsState()
    var expanded by remember { mutableStateOf(false) }
    var flow by remember { mutableStateOf(PinFlow.NONE) }
    var info by remember { mutableStateOf<String?>(null) }

    AccordionSection(
        title    = t(tr, "security"),
        subtitle = t(tr, if (cfg.lockEnabled) "lock_on" else "lock_off"),
        expanded = expanded,
        th       = th,
        onToggle = { expanded = !expanded; info = null }
    ) {
        Text(t(tr, "app_lock_desc"), fontSize = 12.sp, color = th.fg.copy(alpha = 0.5f),
             modifier = Modifier.padding(bottom = 4.dp))
        SwitchRow(t(tr, "app_lock"), null, cfg.lockEnabled, th) { on ->
            info = null
            flow = if (on) PinFlow.CREATE else PinFlow.DISABLE
        }
        if (cfg.lockEnabled) {
            TextButton(onClick = { info = null; flow = PinFlow.CHANGE_CHECK }) {
                Text(t(tr, "change_pin"), color = th.accent, fontWeight = FontWeight.SemiBold)
            }
            Text(t(tr, "lock_after"), fontSize = 12.sp, color = th.fg.copy(alpha = 0.6f))
            Spacer(Modifier.height(4.dp))
            SquareSegmented(
                options     = LockGrace.entries.map { it.key to t(tr, "grace_${it.name.lowercase()}") },
                selectedKey = cfg.grace.key,
                th          = th
            ) { lock.setGrace(LockGrace.of(it)) }
        }
        info?.let { Text(it, fontSize = 12.sp, color = th.accent, modifier = Modifier.padding(top = 6.dp)) }
    }

    when (flow) {
        PinFlow.CREATE, PinFlow.CHANGE_NEW -> PinSetupDialog(th, tr, onDismiss = { flow = PinFlow.NONE }) { pin ->
            val wasOn = cfg.lockEnabled
            lock.setPin(pin)
            info = t(tr, if (wasOn) "pin_changed" else "lock_turned_on")
            flow = PinFlow.NONE
        }
        PinFlow.DISABLE -> PinCheckDialog(
            lock, th, tr, onDismiss = { flow = PinFlow.NONE },
            action = { lock.disable(it) },
            onOk = { flow = PinFlow.NONE; info = t(tr, "lock_turned_off") }
        )
        PinFlow.CHANGE_CHECK -> PinCheckDialog(
            lock, th, tr, onDismiss = { flow = PinFlow.NONE },
            action = { lock.checkPin(it) },
            onOk = { flow = PinFlow.CHANGE_NEW }
        )
        PinFlow.NONE -> Unit
    }
}
