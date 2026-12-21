package app.flowi.ui.settings

import android.Manifest
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.flowi.domain.notify.NotificationPrefs
import app.flowi.ui.components.AccordionSection
import app.flowi.ui.components.SegmentedToggle
import app.flowi.ui.lock.rememberLockAwareLauncher
import app.flowi.ui.strings.t
import app.flowi.ui.theme.AppThemeData
import app.flowi.ui.theme.kWarn

/**
 * Settings → Notifications: three types, all off at first. Android 13+ asks
 * for permission when the first one is turned on; if it is refused the
 * switches stay, the in-app inbox and warnings keep working, and a note
 * explains how to allow notifications later.
 */
@Composable
fun NotificationsSection(vm: SettingsViewModel, th: AppThemeData, tr: Map<String, String>) {
    val p by vm.notifyPrefs.collectAsState()
    var expanded by remember { mutableStateOf(false) }
    var allowed by remember { mutableStateOf(vm.canNotify()) }
    LifecycleResumeEffect(Unit) { allowed = vm.canNotify(); onPauseOrDispose { } }
    val ask = rememberLockAwareLauncher(ActivityResultContracts.RequestPermission()) { allowed = vm.canNotify() }
    val openSettings = rememberLockAwareLauncher(ActivityResultContracts.StartActivityForResult()) { allowed = vm.canNotify() }
    val context = LocalContext.current

    fun update(n: NotificationPrefs) {
        val turningOn = n.anyOn && !p.anyOn
        vm.setNotifyPrefs(n)
        if (turningOn && !vm.canNotify() && Build.VERSION.SDK_INT >= 33) {
            runCatching { ask.launch(Manifest.permission.POST_NOTIFICATIONS) }
        }
    }

    AccordionSection(
        title = t(tr, "notifications"),
        subtitle = t(tr, if (p.anyOn) "notif_on" else "notif_off"),
        expanded = expanded, th = th, onToggle = { expanded = !expanded }
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(t(tr, "notif_hint"), fontSize = 12.sp, color = th.fg.copy(alpha = 0.5f), lineHeight = 16.sp)
            if (p.anyOn && !allowed) {
                Text(t(tr, "notif_blocked"), fontSize = 12.sp, color = kWarn, lineHeight = 16.sp)
                TextButton(onClick = {
                    val i = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                    runCatching { openSettings.launch(i) }
                }) { Text(t(tr, "notif_open_settings"), color = th.accent, fontWeight = FontWeight.SemiBold) }
            }
            NotifySwitch(t(tr, "notif_ch_bills"), p.bills, th) { update(p.copy(bills = it)) }
            if (p.bills || p.debts) {
                Text(t(tr, "notif_days_before"), fontSize = 12.sp, color = th.fg.copy(alpha = 0.6f))
                SegmentedToggle(listOf(t(tr, "notif_same_day"), "1", "2", "3"), p.billDays, th) { update(p.copy(billDays = it)) }
            }
            NotifySwitch(t(tr, "notif_ch_low"), p.lowCategory, th) { update(p.copy(lowCategory = it)) }
            NotifySwitch(t(tr, "notif_ch_debts"), p.debts, th) { update(p.copy(debts = it)) }
            NotifySwitch(t(tr, "notif_ch_inbox"), p.inbox, th) { update(p.copy(inbox = it)) }
        }
    }
}

@Composable
private fun NotifySwitch(label: String, on: Boolean, th: AppThemeData, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = th.fg, fontSize = 14.sp, modifier = Modifier.weight(1f))
        Switch(checked = on, onCheckedChange = onChange,
            colors = SwitchDefaults.colors(checkedThumbColor = th.bg, checkedTrackColor = th.accent))
    }
}
