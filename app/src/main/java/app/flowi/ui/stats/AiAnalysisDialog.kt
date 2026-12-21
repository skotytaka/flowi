package app.flowi.ui.stats

import app.flowi.ui.components.Text
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import app.flowi.ui.components.AlertDialog
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flowi.data.ai.aiErrorHintKey
import app.flowi.ui.strings.t
import app.flowi.ui.theme.AppThemeData
import app.flowi.ui.theme.kBad

// v0.9: the analysis result. The data leaves the phone only after the user
// confirmed it, and only to the provider chosen in Settings.

@Composable
fun AiAnalysisDialog(
    vm: StatsViewModel,
    th: AppThemeData,
    tr: Map<String, String>,
    sym: String,
    onDismiss: () -> Unit
) {
    var result  by remember { mutableStateOf<String?>(null) }
    var error   by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    var noKey by remember { mutableStateOf(false) }

    LaunchedEffect(attempt) {
        result = null; error = null
        val key = vm.apiKey()
        noKey = key.isBlank()
        if (noKey) { error = t(tr, "ai_no_key"); return@LaunchedEffect }
        vm.analyze(key, t(tr, "ai_prompt"), sym)
            .onSuccess { result = it.trim() }
            .onFailure { e ->
                // v0.9.1: explain common failures in plain words first,
                // then show the technical detail underneath.
                val hint = aiErrorHintKey(e)?.let { t(tr, it) }
                error = buildString {
                    if (hint != null) { append(hint); append("\n\n") }
                    append(t(tr, "ai_error"))
                    e.message?.let { append("\n").append(it.take(280)) }
                }
            }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("✨ ${t(tr, "ai_analysis")}", color = th.fg, fontWeight = FontWeight.Bold) },
        text = {
            Box(Modifier.heightIn(min = 120.dp, max = 420.dp)) {
                when {
                    result != null -> Column(Modifier.verticalScroll(rememberScrollState())) {
                        Text(result!!, color = th.fg, fontSize = 13.sp, lineHeight = 19.sp)
                    }
                    error != null -> Column(Modifier.verticalScroll(rememberScrollState())) {
                        Text(error!!, color = kBad, fontSize = 13.sp, lineHeight = 18.sp)
                    }
                    else -> Column(
                        Modifier.fillMaxWidth().padding(top = 34.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        CircularProgressIndicator(color = th.accent)
                        Text(t(tr, "ai_loading"), color = th.fg.copy(alpha = 0.6f), fontSize = 13.sp)
                    }
                }
            }
        },
        confirmButton = {
            if (error != null && !noKey) {
                TextButton(onClick = { attempt++ }) {
                    Text(t(tr, "retry"), color = th.accent, fontWeight = FontWeight.SemiBold)
                }
            } else if (result != null || noKey) {
                TextButton(onClick = onDismiss) {
                    Text(t(tr, "ok"), color = th.accent, fontWeight = FontWeight.SemiBold)
                }
            }
        },
        dismissButton = {
            // next to "OK" it would do the same thing
            if (result == null && !noKey) TextButton(onClick = onDismiss) { Text(t(tr, "cancel"), color = th.fg.copy(alpha = 0.6f)) }
        },
        containerColor = th.cardBg,
        shape          = RoundedCornerShape(24.dp)
    )
}
