@file:OptIn(ExperimentalMaterial3Api::class)

package app.flowi

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import android.widget.Toast
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.lifecycle.lifecycleScope
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import app.flowi.data.FlowiStorage
import app.flowi.data.db.FlowiDatabase
import app.flowi.data.legacy.MigrationReport

// ── Main Activity ─────────────────────────────────────────────────────────────

/** Storage handle for screens that read or write the database directly (import). */
val LocalFlowiStorage = staticCompositionLocalOf<FlowiStorage?> { null }

/** Result of opening storage at startup. */
private sealed interface Boot {
    data object Loading : Boot
    /** Normal mode: data lives in Room. */
    data class Ready(val state: AppState, val report: MigrationReport?) : Boot
    /**
     * The 0.9.7 data could not be migrated safely. It stays where it is and the
     * app keeps running on it like 0.9.7 did. [canSave] is false when even the
     * old data could not be parsed: then nothing is written anywhere.
     */
    data class LegacyFallback(val state: AppState, val canSave: Boolean, val error: String) : Boot
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val storage = FlowiStorage(FlowiDatabase.get(this))
        val legacyPrefs = getSharedPreferences(FlowiStorage.LEGACY_PREFS_FILE, Context.MODE_PRIVATE)

        setContent {
            var boot by remember { mutableStateOf<Boot>(Boot.Loading) }
            LaunchedEffect(Unit) {
                boot = withContext(Dispatchers.IO) { openStorage(storage, legacyPrefs) }
            }

            when (val b = boot) {
                Boot.Loading -> Box(
                    Modifier.fillMaxSize().background((kThemes["matcha"] ?: kThemes.getValue("black")).bg)
                )
                is Boot.Ready -> {
                    AutoSaveToDatabase(b.state, storage)
                    var report by remember { mutableStateOf(b.report) }
                    FlowiThemed(b.state, storage) { th, tr ->
                        report?.let { r ->
                            MigrationReportDialog(r, b.state, th, tr) {
                                report = null
                                lifecycleScope.launch(Dispatchers.IO) { storage.clearPendingReport() }
                            }
                        }
                    }
                }
                is Boot.LegacyFallback -> {
                    if (b.canSave) AutoSaveToLegacyPrefs(b.state, legacyPrefs)
                    var shown by remember { mutableStateOf(true) }
                    FlowiThemed(b.state, storage = null) { th, tr ->
                        if (shown) {
                            ConfirmDialog(
                                t(tr, "migration_failed").replace("{error}", b.error), tr, th
                            ) { shown = false }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Startup: move 0.9.7 data into Room if it is still in SharedPreferences, then
 * load from Room. Runs on a background thread.
 */
private suspend fun openStorage(storage: FlowiStorage, legacyPrefs: SharedPreferences): Boot {
    val migrationError = runCatching { storage.migrateLegacyPrefs(legacyPrefs) }.exceptionOrNull()
    if (migrationError != null) {
        Log.e("Flowi", "Legacy migration failed; keeping old data", migrationError)
        val legacy = legacyPrefs.getString(FlowiStorage.LEGACY_PREFS_KEY, null)
            ?.let { runCatching { AppState.fromJson(it) }.getOrNull() }
        return Boot.LegacyFallback(
            state   = legacy ?: AppState(),
            canSave = legacy != null,
            error   = migrationError.message ?: migrationError.javaClass.simpleName
        )
    }
    val state = storage.load() ?: AppState()
    return Boot.Ready(state, storage.pendingReport())
}

/**
 * Debounced auto-save into Room: any change re-serializes the model, and after
 * 300 ms of quiet the whole model is written in one verified transaction.
 * The write itself is not cancelled by newer edits, so a transaction never
 * stops halfway; the next edit simply writes again.
 */
@Composable
private fun AutoSaveToDatabase(state: AppState, storage: FlowiStorage) {
    val ctx = LocalContext.current
    LaunchedEffect(state) {
        snapshotFlow { state.toJson() }
            .drop(1)                        // the first value is what was just loaded
            .collectLatest { json ->
                delay(300)
                val error = withContext(NonCancellable + Dispatchers.IO) {
                    runCatching { storage.replaceAll(AppState.fromJson(json)) }.exceptionOrNull()
                }
                if (error != null) {
                    Log.e("Flowi", "Saving failed", error)
                    val tr = kT[state.language] ?: kT.getValue("en")
                    Toast.makeText(ctx, t(tr, "save_error"), Toast.LENGTH_LONG).show()
                }
            }
    }
}

/** 0.9.7 behaviour, used only when the migration failed and the old data is still in place. */
@Composable
private fun AutoSaveToLegacyPrefs(state: AppState, prefs: SharedPreferences) {
    LaunchedEffect(state) {
        snapshotFlow { state.toJson() }
            .drop(1)
            .collectLatest { json ->
                delay(300)
                prefs.edit().putString(FlowiStorage.LEGACY_PREFS_KEY, json).apply()
            }
    }
}

/** Theme, translations and layout direction around the app. */
@Composable
private fun FlowiThemed(
    state: AppState,
    storage: FlowiStorage?,
    overlay: @Composable (AppThemeData, Map<String, String>) -> Unit
) {
    // Animated theme: switching themes cross-fades every color in the app
    val base = kThemes[state.themeName] ?: kThemes.getValue("black")
    val th = AppThemeData(
        bg     = animateColorAsState(base.bg,     tween(350), label = "thBg").value,
        fg     = animateColorAsState(base.fg,     tween(350), label = "thFg").value,
        cardBg = animateColorAsState(base.cardBg, tween(350), label = "thCard").value,
        accent = animateColorAsState(base.accent, tween(350), label = "thAccent").value
    )
    val tr = kT[state.language] ?: kT.getValue("en")

    MaterialTheme(
        colorScheme = MaterialTheme.colorScheme.copy(
            background = th.bg, surface = th.cardBg,
            primary = th.accent, onBackground = th.fg, onSurface = th.fg
        )
    ) {
        CompositionLocalProvider(LocalFlowiStorage provides storage) {
            FlowiApp(state, th, tr)
            overlay(th, tr)
        }
    }
}

// ── Root app: bottom navigation + quick-add FAB + animated screen switching ──

@Composable
fun FlowiApp(state: AppState, th: AppThemeData, tr: Map<String, String>) {
    var tab          by remember { mutableIntStateOf(0) }
    var fabOpen      by remember { mutableStateOf(false) }
    var quickIncome  by remember { mutableStateOf(false) }
    var quickExpense by remember { mutableStateOf(false) }
    var quickSplit   by remember { mutableStateOf(false) }   // v0.9.3
    val sym = kCurrencies[state.currency] ?: "$"

    LaunchedEffect(tab) { fabOpen = false }

    Scaffold(
        containerColor = th.bg,
        topBar = {
            TopAppBar(
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        // v0.9.3: the avatar follows the theme (white on Matcha)
                        Image(
                            painter            = painterResource(flowiLogoRes(state.themeName)),
                            contentDescription = null,
                            contentScale       = ContentScale.Crop,
                            modifier           = Modifier.size(30.dp).clip(CircleShape)
                        )
                        Text(
                            t(tr, "app_name"),
                            fontWeight = FontWeight.Bold,
                            color      = th.fg,
                            fontSize   = 20.sp,
                            letterSpacing = (-0.5).sp
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = th.bg)
            )
        },
        bottomBar = {
            NavigationBar(containerColor = th.cardBg, tonalElevation = 0.dp) {
                val labels = listOf(t(tr,"budget"), t(tr,"stats"), t(tr,"history"), t(tr,"settings"))
                labels.forEachIndexed { i, label ->
                    NavigationBarItem(
                        selected = tab == i,
                        onClick  = { tab = i },
                        icon = {
                            when (i) {
                                0    -> Icon(Icons.Default.Home, null, Modifier.size(22.dp))
                                1    -> BarChartIcon()
                                2    -> ListLinesIcon()
                                else -> Icon(Icons.Default.Settings, null, Modifier.size(22.dp))
                            }
                        },
                        label  = { Text(label, fontSize = 10.sp, maxLines = 1) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor   = th.accent,
                            selectedTextColor   = th.accent,
                            unselectedIconColor = th.fg.copy(alpha = 0.4f),
                            unselectedTextColor = th.fg.copy(alpha = 0.4f),
                            indicatorColor      = th.accent.copy(alpha = 0.14f)
                        )
                    )
                }
            }
        },
        floatingActionButton = {
            // Quick-add: the + expands into "Add Expense" / "Add Income"
            if (tab != 3) {
                Column(
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    AnimatedVisibility(
                        visible = fabOpen,
                        enter   = fadeIn(tween(140)) + slideInVertically(tween(140)) { it / 3 },
                        exit    = fadeOut(tween(120)) + slideOutVertically(tween(120)) { it / 3 }
                    ) {
                        ExtendedFloatingActionButton(
                            text           = { Text(t(tr,"split_expense"), fontSize = 13.sp) },
                            icon           = { Text("⇄", color = kBad, fontWeight = FontWeight.Bold) },
                            onClick        = { fabOpen = false; quickSplit = true },
                            containerColor = th.cardBg,
                            contentColor   = th.fg
                        )
                    }
                    AnimatedVisibility(
                        visible = fabOpen,
                        enter   = fadeIn(tween(160)) + slideInVertically(tween(160)) { it / 3 },
                        exit    = fadeOut(tween(120)) + slideOutVertically(tween(120)) { it / 3 }
                    ) {
                        ExtendedFloatingActionButton(
                            text           = { Text(t(tr,"add_income"), fontSize = 13.sp) },
                            icon           = { Text("↑", color = kGood, fontWeight = FontWeight.Bold) },
                            onClick        = { fabOpen = false; quickIncome = true },
                            containerColor = th.cardBg,
                            contentColor   = th.fg
                        )
                    }
                    AnimatedVisibility(
                        visible = fabOpen,
                        enter   = fadeIn(tween(200)) + slideInVertically(tween(200)) { it / 3 },
                        exit    = fadeOut(tween(120)) + slideOutVertically(tween(120)) { it / 3 }
                    ) {
                        ExtendedFloatingActionButton(
                            text           = { Text(t(tr,"add_expense"), fontSize = 13.sp) },
                            icon           = { Text("↓", color = kBad, fontWeight = FontWeight.Bold) },
                            onClick        = { fabOpen = false; quickExpense = true },
                            containerColor = th.cardBg,
                            contentColor   = th.fg
                        )
                    }
                    FloatingActionButton(
                        onClick        = { fabOpen = !fabOpen },
                        containerColor = th.accent,
                        contentColor   = th.bg
                    ) {
                        val rot by animateFloatAsState(if (fabOpen) 45f else 0f, tween(220), label = "fabRot")
                        Icon(Icons.Default.Add, null, Modifier.rotate(rot))
                    }
                }
            }
        }
    ) { padding ->
        Box(Modifier.padding(padding)) {
            // Screens slide toward the direction of navigation
            AnimatedContent(
                targetState = tab,
                transitionSpec = {
                    val dir = if (targetState > initialState) 1 else -1
                    (slideInHorizontally(tween(260)) { dir * it / 10 } + fadeIn(tween(260))) togetherWith
                    (slideOutHorizontally(tween(200)) { -dir * it / 10 } + fadeOut(tween(160)))
                },
                label = "screen"
            ) { screen ->
                when (screen) {
                    0    -> HomeScreen(state, th, tr, sym)
                    1    -> StatsScreen(state, th, tr, sym)
                    2    -> HistoryScreen(state, th, tr, sym)
                    else -> SettingsScreen(state, th, tr)
                }
            }
        }
    }

    // Quick-add dialogs (opened from the FAB, usable from any screen)
    if (quickIncome)  IncomeDialog(state, tr, th) { quickIncome = false }
    if (quickExpense) SpendDialog(null, state, tr, th, sym) { quickExpense = false }
    if (quickSplit)   SplitExpenseDialog(state, tr, th, sym) { quickSplit = false }
}

// ── Custom nav icons (drawn, so no extra icon dependency is needed) ──────────

@Composable
fun BarChartIcon() {
    val color = LocalContentColor.current
    Canvas(Modifier.size(22.dp)) {
        val w  = size.width / 5
        val cr = CornerRadius(w / 2, w / 2)
        drawRoundRect(color, Offset(0f,     size.height * 0.45f), Size(w, size.height * 0.55f), cr)
        drawRoundRect(color, Offset(w * 2,  size.height * 0.20f), Size(w, size.height * 0.80f), cr)
        drawRoundRect(color, Offset(w * 4,  0f),                  Size(w, size.height),          cr)
    }
}

@Composable
fun ListLinesIcon() {
    val color = LocalContentColor.current
    Canvas(Modifier.size(22.dp)) {
        val h  = size.height / 6
        val cr = CornerRadius(h / 2, h / 2)
        drawRoundRect(color, Offset(0f, size.height * 0.08f), Size(size.width,         h), cr)
        drawRoundRect(color, Offset(0f, size.height * 0.42f), Size(size.width * 0.78f, h), cr)
        drawRoundRect(color, Offset(0f, size.height * 0.76f), Size(size.width * 0.56f, h), cr)
    }
}
