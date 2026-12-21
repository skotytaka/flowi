@file:OptIn(ExperimentalMaterial3Api::class)

package app.flowi.ui.components

import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.expand
import android.graphics.Paint as NativePaint
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.platform.LocalLayoutDirection
import app.flowi.domain.budget.normalizeDate
import app.flowi.domain.budget.parseIsoDate
import app.flowi.domain.budget.todayIso
import app.flowi.domain.model.Money
import app.flowi.ui.strings.Formats
import app.flowi.ui.strings.t
import app.flowi.ui.theme.AppThemeData
import app.flowi.ui.theme.kBad
import app.flowi.ui.theme.shades
import app.flowi.ui.theme.kGood
import app.flowi.ui.theme.kWarn
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.EaseOutCubic
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import app.flowi.ui.icons.FlowiIcons
import app.flowi.ui.icons.IconBadge
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import kotlin.math.roundToLong

// ── Animated number ───────────────────────────────────────────────────────────
// Smoothly counts from the previous value to the new one, in whole cents, and
// always lands exactly on the target.

@Composable
fun animateMoney(target: Money): Money {
    var displayed by remember { mutableLongStateOf(target.minor) }
    LaunchedEffect(target) {
        val start = displayed
        if (start == target.minor) return@LaunchedEffect
        val anim = Animatable(0f)
        anim.animateTo(1f, tween(550, easing = EaseOutCubic)) {
            displayed = start + ((target.minor - start) * value.toDouble()).roundToLong()
        }
        displayed = target.minor
    }
    return Money(displayed)
}

// ── Small building blocks ─────────────────────────────────────────────────────

@Composable
fun StatMini(value: String, label: String, tint: Color, modifier: Modifier = Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        FitText(value, tint, 13.sp, FontWeight.SemiBold)
        FitText(label, tint.copy(alpha = 0.65f), 10.sp)
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun PeriodChips(
    options: List<Pair<String, String>>,
    selected: String,
    th: AppThemeData,
    onSelect: (String) -> Unit
) {
    // a second line when a large font does not fit
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (key, label) ->
            FilterChip(
                selected = selected == key,
                onClick  = { onSelect(key) },
                label    = { Text(label, fontSize = 12.sp, fontWeight = FontWeight.Medium) },
                colors   = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = th.accent,
                    selectedLabelColor     = th.bg,
                    labelColor             = th.fg.copy(alpha = 0.55f)
                ),
                shape = RoundedCornerShape(50)
            )
        }
    }
}

// Two-or-more segment pill switch with an animated highlight
@Composable
fun SegmentedToggle(
    options: List<String>,
    selectedIndex: Int,
    th: AppThemeData,
    onSelect: (Int) -> Unit
) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(th.cardBg, RoundedCornerShape(14.dp))
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        options.forEachIndexed { i, label ->
            val selected = i == selectedIndex
            val bg by animateColorAsState(
                if (selected) th.accent else Color.Transparent,
                tween(220), label = "segBg"
            )
            Box(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .background(bg)
                    .selectable(selected, role = Role.Tab) { onSelect(i) }
                    .heightIn(min = 40.dp)
                    .padding(vertical = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                FitText(
                    label, if (selected) th.bg else th.fg.copy(alpha = 0.55f), 13.sp,
                    if (selected) FontWeight.SemiBold else FontWeight.Normal, Modifier.padding(horizontal = 4.dp)
                )
            }
        }
    }
}

@Composable
fun EmptyState(text: String, th: AppThemeData, modifier: Modifier = Modifier) {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    val a by animateFloatAsState(if (shown) 1f else 0f, tween(450), label = "emptyFade")
    Column(
        modifier.alpha(a),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(FlowiIcons.Empty, null, Modifier.size(38.dp), tint = th.fg.copy(alpha = 0.18f))
        Text(text, color = th.fg.copy(alpha = 0.4f), fontSize = 14.sp)
    }
}

// ── Category card ─────────────────────────────────────────────────────────────
// Progress bar fills with a spring animation. Colors (v0.9): red only when the
// budget is truly exceeded, GREEN when it is spent exactly to the cent, accent
// otherwise. Amounts are exact cents.

@Composable
fun CategoryCard(
    name: String,
    modeStr: String,
    alloc: Money,
    spent: Money,
    sym: String,
    th: AppThemeData,
    tr: Map<String, String>,
    onSpend: () -> Unit,
    isDragging: Boolean = false,
    /** Subcategories: id, name, spent in the period. */
    children: List<Triple<Long, String, Money>> = emptyList(),
    onSpendChild: (Long) -> Unit = {},
    /** Carried over from the last month or moved to another category. */
    carried: Money = Money.ZERO,
    /** The savings goal. */
    goal: (@Composable () -> Unit)? = null,
    icon: ImageVector = FlowiIcons.Tag,
    /** Money set aside, not spent: marked with a small sign when [icon] does not say it. */
    saving: Boolean = false,
    childIcon: (Long) -> ImageVector? = { null },
    modifier: Modifier = Modifier
) {
    val rem        = alloc + carried - spent
    val overBudget = rem.isNegative
    val exactSpent = rem.isZero && spent.isPositive && (alloc + carried).isPositive
    // Bar fill is a display fraction only; the money stays in cents
    val target     = if ((alloc + carried).isPositive) (spent.minor.toFloat() / (alloc + carried).minor.toFloat()).coerceIn(0f, 1f) else 0f
    // Kept as State objects: their .value is read inside drawBehind only, so the
    // bar animates at the draw phase without recomposing the card every frame.
    val progressState = animateFloatAsState(
        target, spring(stiffness = Spring.StiffnessLow), label = "catProgress"
    )
    val stateColor = when {
        overBudget -> kBad
        exactSpent -> kGood
        else       -> th.accent
    }
    val barColorState = animateColorAsState(stateColor, tween(300), label = "catBarColor")
    val cardElev by animateFloatAsState(if (isDragging) 12f else 0f, tween(180), label = "catElev")

    Card(
        modifier.fillMaxWidth(),
        shape     = RoundedCornerShape(20.dp),
        colors    = CardDefaults.cardColors(containerColor = th.cardBg),
        elevation = CardDefaults.cardElevation(defaultElevation = cardElev.dp)
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {

            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBadge(icon, th.accent, Modifier.padding(end = 12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        name,
                        fontWeight = FontWeight.SemiBold,
                        color      = th.fg,
                        fontSize   = 15.sp,
                        maxLines   = 1,
                        overflow   = TextOverflow.Ellipsis
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (saving && icon != FlowiIcons.Savings) Icon(FlowiIcons.Savings, t(tr, "kind_saving"), tint = th.fg.copy(alpha = 0.55f), modifier = Modifier.size(14.dp))
                        Text(
                            "$modeStr · ${t(tr,"allocated")}: ${alloc.shown(sym)}",
                            fontSize = 11.sp,
                            color    = th.fg.copy(alpha = 0.55f)
                        )
                    }
                    if (!carried.isZero) Text(
                        t(tr, if (carried.isPositive) "carried_in" else "carried_out").replace("{amount}", carried.shown(sym)),
                        fontSize = 11.sp, color = if (carried.isPositive) kGood else kWarn
                    )
                }
                Spacer(Modifier.width(8.dp))
                SmallActionBox(bg = th.accent, onClick = onSpend) {
                    Icon(FlowiIcons.Add, "${t(tr, "add_expense")}: $name", tint = th.bg, modifier = Modifier.size(18.dp))
                }
            }

            // Animated progress bar (fill + color read only at draw time).
            // Fills from the start side: right to left in Arabic.
            val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(50))
                    .background(th.fg.copy(alpha = 0.08f))
                    .drawBehind {
                        val w = size.width * progressState.value
                        if (w > 0f) drawRoundRect(
                            color        = barColorState.value,
                            topLeft      = Offset(if (rtl) size.width - w else 0f, 0f),
                            size         = Size(w, size.height),
                            cornerRadius = CornerRadius(size.height / 2f)
                        )
                    }
            )

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    "${t(tr,"spent")}: ${spent.shown(sym)}",
                    fontSize = 12.sp,
                    color    = th.fg.copy(alpha = 0.5f)
                )
                Text(
                    "${t(tr,"remaining")}: ${rem.shown(sym)}",
                    fontSize   = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color      = stateColor
                )
            }
            goal?.invoke()
            // Subcategories spend from this budget; a tap adds an expense to one
            children.forEach { (id, childName, childSpent) ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button, onClickLabel = t(tr, "add_expense")) { onSpendChild(id) }.heightIn(min = 40.dp).padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    childIcon(id)?.let { Icon(it, null, tint = th.fg.copy(alpha = 0.55f), modifier = Modifier.padding(start = 10.dp).size(18.dp)) }
                    Text(childName, color = th.fg.copy(alpha = 0.75f), fontSize = 13.sp, modifier = Modifier.weight(1f).padding(start = 10.dp))
                    Text(childSpent.shown(sym), color = th.fg.copy(alpha = 0.6f), fontSize = 12.sp)
                }
            }
        }
    }
}

// 32dp tappable icon box (IconButton forces a 48dp touch target that overlaps)
@Composable
fun SmallActionBox(bg: Color, onClick: () -> Unit, content: @Composable () -> Unit) {
    Box(
        Modifier
            .minimumInteractiveComponentSize()      // a 48 dp target around the small box
            .size(32.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) { content() }
}

// ── History row ───────────────────────────────────────────────────────────────

@Composable
fun HistoryRow(
    title: String,
    subtitle: String,
    amountText: String,
    amountColor: Color,
    th: AppThemeData,
    tr: Map<String, String>,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector = FlowiIcons.Tag,
    /** One part of a split purchase. */
    split: Boolean = false,
) {
    Card(
        modifier.fillMaxWidth(),
        shape     = RoundedCornerShape(16.dp),
        colors    = CardDefaults.cardColors(containerColor = th.cardBg),
        elevation = CardDefaults.cardElevation(0.dp)
    ) {
        Row(
            Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment     = Alignment.CenterVertically
        ) {
            val large = LocalDensity.current.fontScale >= 1.3f      // the amount goes under the title
            // read out as one entry
            Row(
                Modifier.weight(1f).semantics(mergeDescendants = true) {},
                verticalAlignment     = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
            IconBadge(icon, th.accent)
            Column(Modifier.weight(1f)) {
                Text(
                    title, fontWeight = FontWeight.SemiBold, color = th.fg,
                    fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                if (large) Text(amountText, color = amountColor, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (split) Icon(FlowiIcons.Split, t(tr, "split_expense"), tint = th.fg.copy(alpha = 0.55f), modifier = Modifier.padding(top = 1.dp).size(13.dp))
                    Text(
                        subtitle, color = th.fg.copy(alpha = 0.45f), fontSize = 11.sp,
                        maxLines = 3, overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (!large) Text(amountText, color = amountColor, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            }
            Row(Modifier.padding(start = 2.dp)) {
                SmallActionBox(bg = th.fg.copy(alpha = 0.07f), onClick = onEdit) {
                    Icon(FlowiIcons.Edit, "${t(tr, "edit")}: $title", tint = th.fg.copy(alpha = 0.6f), modifier = Modifier.size(15.dp))
                }
                SmallActionBox(bg = kBad.copy(alpha = 0.12f), onClick = onDelete) {
                    Icon(FlowiIcons.Delete, "${t(tr, "delete")}: $title", tint = kBad, modifier = Modifier.size(15.dp))
                }
            }
        }
    }
}

// ── Accordion section (Settings) ──────────────────────────────────────────────

@Composable
fun AccordionSection(
    title: String,
    subtitle: String,
    expanded: Boolean,
    th: AppThemeData,
    onToggle: () -> Unit,
    icon: ImageVector? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    Card(
        shape     = RoundedCornerShape(20.dp),
        colors    = CardDefaults.cardColors(containerColor = th.cardBg),
        elevation = CardDefaults.cardElevation(0.dp)
    ) {
        Column {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable(role = Role.Button, onClick = onToggle)
                    .semantics { if (expanded) collapse { onToggle(); true } else expand { onToggle(); true } }
                    .padding(16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment     = Alignment.CenterVertically
            ) {
                if (icon != null) IconBadge(icon, th.accent)
                Column(Modifier.weight(1f)) {
                    Text(title, fontWeight = FontWeight.SemiBold, color = th.fg, fontSize = 15.sp)
                    Spacer(Modifier.height(2.dp))
                    Text(subtitle, fontSize = 12.sp, color = th.fg.copy(alpha = 0.6f))
                }
                val rot by animateFloatAsState(if (expanded) 180f else 0f, tween(250), label = "arrowRot")
                Icon(
                    imageVector = FlowiIcons.Down,
                    contentDescription = null,
                    tint     = th.fg.copy(alpha = 0.5f),
                    modifier = Modifier.size(24.dp).rotate(rot)
                )
            }

            AnimatedVisibility(
                visible = expanded,
                enter   = expandVertically(tween(240)) + fadeIn(tween(240)),
                exit    = shrinkVertically(tween(200)) + fadeOut(tween(120))
            ) {
                Column {
                    HorizontalDivider(color = th.fg.copy(alpha = 0.06f))
                    Column(
                        Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                        content = content
                    )
                }
            }
        }
    }
}

// Square selection row (v0.9 redesign): replaces the old round radio buttons in
// Settings and pickers with a compact square check box that fits the card style.
@Composable
fun SquareOptionRow(
    label: String,
    selected: Boolean,
    th: AppThemeData,
    trailing: (@Composable () -> Unit)? = null,
    onClick: () -> Unit
) {
    val boxBg by animateColorAsState(
        if (selected) th.accent else Color.Transparent, tween(180), label = "sqBg"
    )
    val boxBorder by animateColorAsState(
        if (selected) th.accent else th.fg.copy(alpha = 0.35f), tween(180), label = "sqBorder"
    )
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .selectable(selected, role = Role.RadioButton, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(vertical = 9.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(20.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(boxBg)
                .border(1.5.dp, boxBorder, RoundedCornerShape(6.dp)),
            contentAlignment = Alignment.Center
        ) {
            if (selected) {
                Icon(FlowiIcons.Check, null, tint = th.bg, modifier = Modifier.size(14.dp))
            }
        }
        Spacer(Modifier.width(12.dp))
        Text(label, color = th.fg, fontSize = 14.sp, modifier = Modifier.weight(1f))
        trailing?.invoke()
    }
}

// Square segmented selector (v0.9 redesign): used for percentage/monthly/annual
// when creating a category, and for the AI provider choice in Settings.
@Composable
fun SquareSegmented(
    options: List<Pair<String, String>>,
    selectedKey: String,
    th: AppThemeData,
    onSelect: (String) -> Unit
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (key, label) ->
            val sel = key == selectedKey
            val bg by animateColorAsState(
                if (sel) th.accent else Color.Transparent, tween(180), label = "segSqBg"
            )
            val bd by animateColorAsState(
                if (sel) th.accent else th.fg.copy(alpha = 0.25f), tween(180), label = "segSqBd"
            )
            Box(
                Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(bg)
                    .border(1.dp, bd, RoundedCornerShape(10.dp))
                    .selectable(sel, role = Role.RadioButton) { onSelect(key) },
                contentAlignment = Alignment.Center
            ) {
                FitText(
                    label, if (sel) th.bg else th.fg.copy(alpha = 0.75f), 12.sp,
                    if (sel) FontWeight.SemiBold else FontWeight.Normal, Modifier.padding(horizontal = 3.dp)
                )
            }
        }
    }
}

// ── Charts ────────────────────────────────────────────────────────────────────
// Both charts animate in whenever their data changes: the donut sweeps
// clockwise, the bars grow from the baseline.

@Composable
fun AnimatedDonutChart(
    entries: List<Pair<String, Money>>,
    centerLabel: String,
    centerValue: String,
    th: AppThemeData
) {
    val anim = remember(entries) { Animatable(0f) }
    LaunchedEffect(entries) { anim.animateTo(1f, tween(900, easing = EaseOutCubic)) }

    val shades = remember(th) { th.shades() }
    Box(contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(195.dp)) {
            val total = entries.sumOf { it.second.minor }.toDouble()
            if (total <= 0) return@Canvas
            val stroke  = 30.dp.toPx()
            val inset   = stroke / 2
            val arcSize = Size(size.width - stroke, size.height - stroke)
            var start   = -90f
            entries.forEachIndexed { i, (_, v) ->
                val sweep = (v.minor / total * 360.0 * anim.value).toFloat()
                drawArc(
                    color      = shades[i % shades.size],
                    startAngle = start,
                    sweepAngle = sweep,
                    useCenter  = false,
                    topLeft    = Offset(inset, inset),
                    size       = arcSize,
                    style      = Stroke(width = stroke)
                )
                start += sweep
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(centerLabel, fontSize = 11.sp, color = th.fg.copy(alpha = 0.45f))
            Text(centerValue, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = th.fg)
        }
    }
}

@Composable
fun AnimatedBarChart(entries: List<Pair<String, Money>>, th: AppThemeData, sym: String) {
    if (entries.isEmpty()) return
    // a drawing says nothing to a screen reader: read out the bars that are not empty
    val inWords = entries.filter { !it.second.isZero }.map { (label, m) -> "$label: ${m.shown(sym)}" }.joinToString(", ")
    val spoken = Spoken.of(inWords, LocalLanguage.current) ?: inWords
    val anim = remember(entries) { Animatable(0f) }
    LaunchedEffect(entries) { anim.animateTo(1f, tween(750, easing = EaseOutCubic)) }

    val maxVal = entries.maxOf { it.second.minor }.coerceAtLeast(1L).toDouble()

    Canvas(Modifier.fillMaxWidth().height(210.dp).padding(bottom = 4.dp).semantics { contentDescription = spoken }) {
        val labelH = 22.dp.toPx()
        val chartH = size.height - labelH
        val total  = entries.size.coerceAtLeast(1)
        val barW   = (size.width / (total * 1.4f)).coerceAtMost(32.dp.toPx())
        val gap    = (size.width - barW * total) / (total + 1)
        val corner = CornerRadius(3.dp.toPx(), 3.dp.toPx())
        val paint  = NativePaint().apply {
            color       = th.fg.copy(alpha = 0.55f).toArgb()
            textSize    = 8.5.sp.toPx()
            textAlign   = NativePaint.Align.CENTER
            isAntiAlias = true
        }
        entries.forEachIndexed { i, (label, value) ->
            val barH = (value.minor / maxVal * chartH * anim.value).toFloat().coerceAtLeast(2f)
            val x    = gap + i * (barW + gap)
            drawRoundRect(
                color        = th.accent,     // time has no categories: one color is enough
                topLeft      = Offset(x, chartH - barH),
                size         = Size(barW, barH),
                cornerRadius = corner
            )
            val step = when { total > 20 -> 5; total > 10 -> 3; else -> 1 }
            if (i % step == 0) {
                drawContext.canvas.nativeCanvas.drawText(label, x + barW / 2f, size.height - 2.dp.toPx(), paint)
            }
        }
    }
}

@Composable
fun LegendRow(color: Color, label: String, value: String, share: String, th: AppThemeData) {
    Row(
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.padding(vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(12.dp).background(color, RoundedCornerShape(4.dp)))
        Spacer(Modifier.width(10.dp))
        Text(label, Modifier.weight(1f), color = th.fg, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(value, fontWeight = FontWeight.SemiBold, color = th.fg, fontSize = 13.sp)
        Spacer(Modifier.width(8.dp))
        Text(share, color = th.fg.copy(alpha = 0.4f), fontSize = 11.sp)
    }
}

// ── Swipe-to-reveal (v0.9) ────────────────────────────────────────────────────
// Telegram-style: dragging the card to the left reveals action buttons behind
// it. The card snaps open/closed with a spring; only one card is open at a time
// (the parent keeps the open key and closes the others).

@Composable
fun SwipeRevealBox(
    isOpen: Boolean,
    enabled: Boolean,
    onOpen: () -> Unit,
    onClose: () -> Unit,
    actions: @Composable RowScope.() -> Unit,
    modifier: Modifier = Modifier,
    actionWidth: Dp = 132.dp,
    content: @Composable () -> Unit
) {
    val revealPx = with(LocalDensity.current) { actionWidth.toPx() }
    val offsetX  = remember { Animatable(0f) }
    // offsetX is in layout direction (offset{} mirrors it in RTL), drag deltas
    // are physical: in Arabic the card is swiped to the right to open.
    val dirSign  = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1f else 1f
    val scope    = rememberCoroutineScope()

    // Follow external open/close state (e.g. another card was opened)
    LaunchedEffect(isOpen, enabled) {
        val target = if (isOpen && enabled) -revealPx else 0f
        if (offsetX.targetValue != target) {
            offsetX.animateTo(target, spring(stiffness = Spring.StiffnessMediumLow))
        }
    }

    Box(modifier.fillMaxWidth()) {
        // Action buttons behind the card. The reveal fraction is computed inside
        // graphicsLayer, so swiping animates at the draw phase only.
        Row(
            Modifier
                .matchParentSize()
                .then(if (isOpen) Modifier else Modifier.clearAndSetSemantics {})     // invisible: not for screen readers either
                .graphicsLayer {
                    val progress = (-offsetX.value / revealPx).coerceIn(0f, 1f)
                    alpha  = progress
                    scaleX = 0.85f + 0.15f * progress
                    scaleY = 0.85f + 0.15f * progress
                },
            horizontalArrangement = Arrangement.End,
            verticalAlignment     = Alignment.CenterVertically
        ) { actions() }

        Box(
            Modifier
                .offset { IntOffset(offsetX.value.roundToInt(), 0) }
                .then(
                    if (enabled) Modifier.pointerInput(dirSign) {
                        detectHorizontalDragGestures(
                            onDragEnd = {
                                scope.launch {
                                    if (offsetX.value < -revealPx / 2) {
                                        offsetX.animateTo(-revealPx, spring(stiffness = Spring.StiffnessMediumLow))
                                        onOpen()
                                    } else {
                                        offsetX.animateTo(0f, spring(stiffness = Spring.StiffnessMediumLow))
                                        onClose()
                                    }
                                }
                            },
                            onDragCancel = {
                                scope.launch {
                                    offsetX.animateTo(0f, spring(stiffness = Spring.StiffnessMediumLow))
                                    onClose()
                                }
                            },
                            onHorizontalDrag = { change, dx ->
                                change.consume()
                                val next = (offsetX.value + dirSign * dx).coerceIn(-revealPx * 1.12f, 0f)
                                scope.launch { offsetX.snapTo(next) }
                            }
                        )
                    } else Modifier
                )
                .then(
                    if (enabled && isOpen) Modifier.pointerInput(isOpen) {
                        detectTapGestures { onClose() }   // tap the card to close it
                    } else Modifier
                )
        ) { content() }
    }
}

// One revealed action: a colored square with an icon and a tiny label.
@Composable
fun SwipeActionButton(
    icon: ImageVector,
    label: String,
    bg: Color,
    fg: Color,
    onClick: () -> Unit
) {
    Column(
        Modifier
            .width(58.dp)
            .fillMaxHeight()
            .padding(vertical = 2.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(bg)
            .clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(icon, null, tint = fg, modifier = Modifier.size(20.dp))
        Spacer(Modifier.height(3.dp))
        Text(label, color = fg, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

// ── Drag & drop reorder (v0.9) ───────────────────────────────────────────────
// Long-press a category card, then drag it up/down; the other cards animate out
// of the way (they keep Modifier.animateItem, the dragged one is translated by
// hand). Only keys accepted by [isDraggableKey] participate, so the header
// items of the LazyColumn are never swap targets.

class DragDropState(
    private val listState: LazyListState,
    private val isDraggableKey: (Any?) -> Boolean,
    private val onMove: (fromKey: String, toKey: String) -> Unit
) {
    var draggingKey by mutableStateOf<String?>(null)
        private set
    private var draggedDelta  by mutableFloatStateOf(0f)
    private var initialOffset by mutableIntStateOf(0)

    /** Set while dragging near the top/bottom edge; the screen scrolls the list. */
    var scrollSpeed by mutableFloatStateOf(0f)
        private set

    private val draggingInfo: LazyListItemInfo?
        get() = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == draggingKey }

    /** Visual translation of the dragged item (self-corrects after each swap). */
    val draggingOffset: Float
        get() = draggingInfo?.let { initialOffset + draggedDelta - it.offset } ?: 0f

    fun onDragStart(key: String) {
        draggingKey   = key
        draggedDelta  = 0f
        initialOffset = draggingInfo?.offset ?: 0
    }

    fun onDragStop() {
        draggingKey = null
        draggedDelta = 0f
        scrollSpeed = 0f
    }

    fun onDrag(dy: Float) {
        draggedDelta += dy
        val item   = draggingInfo ?: return
        val top    = item.offset + draggingOffset
        val bottom = top + item.size
        val middle = (top + bottom) / 2f

        val target = listState.layoutInfo.visibleItemsInfo.firstOrNull { other ->
            other.key != draggingKey && isDraggableKey(other.key) &&
                middle >= other.offset && middle <= other.offset + other.size
        }
        if (target != null) {
            onMove(
                (draggingKey as String).removePrefix(kCatKeyPrefix),
                (target.key as String).removePrefix(kCatKeyPrefix)
            )
        }

        val vpTop    = listState.layoutInfo.viewportStartOffset.toFloat()
        val vpBottom = listState.layoutInfo.viewportEndOffset.toFloat()
        scrollSpeed = when {
            bottom > vpBottom - 56f && draggedDelta > 0 ->  16f
            top    < vpTop    + 56f && draggedDelta < 0 -> -16f
            else                                        ->  0f
        }
    }
}

/** LazyColumn item keys for categories are prefixed to avoid clashing with header keys. */
const val kCatKeyPrefix = "cat::"

// ── "No-no" shake (v0.9.6) ───────────────────────────────────────────────────
// Bump [trigger] to make the content wobble left-right like a head shake —
// used by dialogs when OK is pressed while the input is invalid.

@Composable
fun Modifier.shakeOnTrigger(trigger: Int): Modifier {
    val shift = remember { Animatable(0f) }
    LaunchedEffect(trigger) {
        if (trigger > 0) {
            listOf(-16f, 14f, -10f, 7f, -4f, 0f).forEach { target ->
                shift.animateTo(target, tween(45))
            }
        }
    }
    return this.offset { IntOffset(shift.value.roundToInt(), 0) }
}

// ── Date picking (v0.9) ──────────────────────────────────────────────────────
// Replaces the hand-typed "YYYY-MM-DD" fields. The grid intentionally mirrors
// the "Month Reset Day" grid in Settings that users already know.

@Composable
fun DateField(
    value: String,                 // "" means "today"
    label: String,
    langCode: String,
    th: AppThemeData,
    tr: Map<String, String>,
    /** Shown for "" where an empty date means "none" instead of today. */
    emptyText: String? = null,
    onChange: (String) -> Unit
) {
    var showPicker by remember { mutableStateOf(false) }
    val display = if (value.isBlank() && emptyText != null) emptyText else if (value.isBlank()) "${t(tr, "today")} · ${Formats.date(todayIso(), langCode)}" else Formats.date(value, langCode)

    Column {
        Text(label, fontSize = 12.sp, color = th.fg.copy(alpha = 0.6f))
        Spacer(Modifier.height(4.dp))
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .border(1.dp, th.fg.copy(alpha = 0.3f), RoundedCornerShape(12.dp))
                .clickable(role = Role.Button, onClickLabel = t(tr, "pick_date")) { showPicker = true }
                .padding(horizontal = 14.dp, vertical = 13.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment     = Alignment.CenterVertically
        ) {
            Text(display, color = th.fg, fontSize = 14.sp)
            Icon(FlowiIcons.Calendar, null, tint = th.accent, modifier = Modifier.size(18.dp))
        }
    }

    if (showPicker) {
        CalendarPickerDialog(
            initial   = value.ifBlank { todayIso() },
            langCode  = langCode,
            th = th, tr = tr,
            onDismiss = { showPicker = false },
            onPick    = { onChange(it); showPicker = false }
        )
    }
}

@Composable
fun CalendarPickerDialog(
    initial: String,
    langCode: String,
    th: AppThemeData,
    tr: Map<String, String>,
    onDismiss: () -> Unit,
    onPick: (String) -> Unit
) {
    val locale = remember(langCode) { Formats.locale(langCode) }
    val todayStr = todayIso()
    var selected by remember { mutableStateOf(normalizeDate(initial) ?: todayStr) }
    var shownMonth by remember {
        mutableStateOf(YearMonth.from(parseIsoDate(normalizeDate(initial) ?: todayStr) ?: LocalDate.now()))
    }
    val monthTitle = remember(shownMonth, locale) {
        shownMonth.format(DateTimeFormatter.ofPattern("LLLL yyyy", locale))
            .replaceFirstChar { if (it.isLowerCase()) it.titlecase(locale) else it.toString() }
    }
    val weekdayInitials = remember(locale) {
        val fmt = DateTimeFormatter.ofPattern("EEEEE", locale)
        (0..6).map { i -> LocalDate.of(2024, 1, 1 + i).format(fmt) }   // 2024-01-01 was a Monday
    }
    val today = todayStr

    fun shiftMonth(by: Int) {
        shownMonth = shownMonth.plusMonths(by.toLong())
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(t(tr, "pick_date"), color = th.fg, fontWeight = FontWeight.Bold) },
        text = {
            Column {
                // ‹  July 2026  ›
                Row(
                    Modifier.fillMaxWidth().padding(bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        Modifier.minimumInteractiveComponentSize().size(36.dp).clip(RoundedCornerShape(10.dp))
                            .background(th.fg.copy(alpha = 0.06f))
                            .clickable(role = Role.Button) { shiftMonth(-1) }.clearAndSetSemantics { contentDescription = t(tr, "month_before"); role = Role.Button; onClick { shiftMonth(-1); true } },
                        contentAlignment = Alignment.Center
                    ) { Text("‹", color = th.fg, fontSize = 20.sp) }
                    Text(
                        monthTitle,
                        modifier   = Modifier.weight(1f),
                        color      = th.fg,
                        fontWeight = FontWeight.SemiBold,
                        fontSize   = 15.sp,
                        textAlign  = TextAlign.Center
                    )
                    Box(
                        Modifier.minimumInteractiveComponentSize().size(36.dp).clip(RoundedCornerShape(10.dp))
                            .background(th.fg.copy(alpha = 0.06f))
                            .clickable(role = Role.Button) { shiftMonth(1) }.clearAndSetSemantics { contentDescription = t(tr, "month_after"); role = Role.Button; onClick { shiftMonth(1); true } },
                        contentAlignment = Alignment.Center
                    ) { Text("›", color = th.fg, fontSize = 20.sp) }
                }

                Row(
                    Modifier.fillMaxWidth().padding(vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    weekdayInitials.forEach { wd ->
                        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                            Text(wd, fontSize = 11.sp, color = th.fg.copy(alpha = 0.4f))
                        }
                    }
                }

                val daysInMonth = shownMonth.lengthOfMonth()
                val firstDow = shownMonth.atDay(1).dayOfWeek.value - 1          // Monday = 0
                val cells: List<Int?> = List(firstDow) { null } + (1..daysInMonth).toList()

                cells.chunked(7).forEach { week ->
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        week.forEach { day ->
                            if (day == null) {
                                Spacer(Modifier.weight(1f).aspectRatio(1f))
                            } else {
                                val dateStr = shownMonth.atDay(day).toString()
                                val isSel   = dateStr == selected
                                val isToday = dateStr == today
                                Box(
                                    Modifier
                                        .weight(1f)
                                        .aspectRatio(1f)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(if (isSel) th.accent else th.fg.copy(alpha = 0.06f))
                                        .then(
                                            if (isToday && !isSel)
                                                Modifier.border(1.dp, th.accent, RoundedCornerShape(10.dp))
                                            else Modifier
                                        )
                                        .selectable(isSel, role = Role.RadioButton) { selected = dateStr }
                                        .semantics { contentDescription = Formats.date(dateStr, langCode) },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        "$day",
                                        fontSize   = 13.sp,
                                        fontWeight = if (isSel) FontWeight.Bold else FontWeight.Normal,
                                        color      = if (isSel) th.bg else th.fg
                                    )
                                }
                            }
                        }
                        repeat(7 - week.size) { Spacer(Modifier.weight(1f).aspectRatio(1f)) }
                    }
                }

                TextButton(onClick = {
                    selected = today
                    shownMonth = YearMonth.from(parseIsoDate(today) ?: LocalDate.now())
                }) { Text(t(tr, "today"), color = th.accent, fontSize = 13.sp) }
            }
        },
        confirmButton = {
            TextButton(onClick = { onPick(selected) }) {
                Text(t(tr, "ok"), color = th.accent, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(t(tr, "cancel"), color = th.fg.copy(alpha = 0.6f)) }
        },
        containerColor = th.cardBg,
        shape          = RoundedCornerShape(24.dp)
    )
}
