@file:OptIn(ExperimentalMaterial3Api::class)

package app.flowi.ui.accounts

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flowi.data.repository.AccountInput
import app.flowi.data.repository.SaveAccountResult
import app.flowi.domain.currency.Currencies
import app.flowi.domain.model.Account
import app.flowi.domain.model.BudgetData
import app.flowi.domain.model.Money
import app.flowi.ui.budget.BudgetViewModel
import app.flowi.ui.components.shown
import app.flowi.ui.strings.t
import app.flowi.ui.theme.AppThemeData
import app.flowi.ui.theme.kBad
import app.flowi.ui.theme.kChartColors
import app.flowi.ui.theme.otfColors

// ── Accounts ─────────────────────────────────────────────────────────────────
// Where money is kept. Each account has its own currency; its balance is the
// starting balance plus incomes, minus expenses, plus and minus transfers.

/** Material icons an account can use (stored as "mi:<key>"); anything else is an emoji. */
val kAccountIcons: Map<String, ImageVector> = linkedMapOf(
    "home" to Icons.Default.Home, "cart" to Icons.Default.ShoppingCart, "star" to Icons.Default.Star,
    "person" to Icons.Default.Person, "lock" to Icons.Default.Lock, "place" to Icons.Default.Place,
    "favorite" to Icons.Default.Favorite, "build" to Icons.Default.Build,
)
val kAccountEmoji = listOf("💳", "💵", "🏦", "💰", "🐷", "🪙", "📈", "👛")

fun accountColor(index: Int): Color = kChartColors[Math.floorMod(index, kChartColors.size)]

/** Round coloured badge with the account's icon or emoji. */
@Composable
fun AccountBadge(account: Account?, size: Int = 34) {
    val color = accountColor(account?.color ?: 0)
    Box(
        Modifier.size(size.dp).clip(CircleShape).background(color.copy(alpha = 0.18f)),
        contentAlignment = Alignment.Center
    ) {
        AccountIconContent(account?.icon.orEmpty(), color, size)
    }
}

@Composable
private fun AccountIconContent(icon: String, color: Color, size: Int) {
    val vector = icon.removePrefix("mi:").takeIf { icon.startsWith("mi:") }?.let { kAccountIcons[it] }
    when {
        vector != null   -> Icon(vector, null, tint = color, modifier = Modifier.size((size * 0.55f).dp))
        icon.isNotBlank() -> Text(icon, fontSize = (size * 0.45f).sp, maxLines = 1)
        else             -> Text("💳", fontSize = (size * 0.45f).sp)
    }
}

/** "1 234.56 €" in the account's own currency (hidden when amounts are hidden). */
@Composable
fun Money.inCurrency(code: String): String = shown(Currencies.symbol(code))

/** The accounts card on the Budget screen. */
@Composable
fun AccountsBlock(
    data: BudgetData,
    mainCurrency: String,
    th: AppThemeData,
    tr: Map<String, String>,
    onAdd: () -> Unit,
    onManage: () -> Unit,
    onConvert: () -> Unit,
    onEdit: (Account) -> Unit,
) {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = th.cardBg),
        elevation = CardDefaults.cardElevation(0.dp)
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(t(tr, "accounts"), color = th.fg, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, modifier = Modifier.weight(1f))
                ConverterButton(t(tr, "converter"), th.fg.copy(alpha = 0.6f), onConvert)
                SmallIconButton(Icons.Default.Edit, t(tr, "manage_accounts"), th.fg.copy(alpha = 0.6f), onClick = onManage)
                SmallIconButton(Icons.Default.Add, t(tr, "add_account"), th.accent, onClick = onAdd)
            }
            data.activeAccounts.forEach { a ->
                AccountRow(a, data.balance(a), mainCurrency, th, tr) { onEdit(a) }
            }
        }
    }
}

/** "⇄" text button (no exchange icon in material-icons-core). */
@Composable
fun ConverterButton(label: String, tint: Color, onClick: () -> Unit) {
    Box(
        Modifier.size(40.dp).clip(CircleShape)
            .clickable(role = Role.Button, onClickLabel = label, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center
    ) { Text("⇄", color = tint, fontSize = 18.sp, fontWeight = FontWeight.Bold) }
}

@Composable
fun SmallIconButton(icon: ImageVector, label: String, tint: Color, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        Modifier.size(40.dp).clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClickLabel = label, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center
    ) { Icon(icon, null, tint = if (enabled) tint else tint.copy(alpha = 0.25f), modifier = Modifier.size(22.dp)) }
}

@Composable
fun AccountRow(
    account: Account,
    balance: Money,
    mainCurrency: String,
    th: AppThemeData,
    tr: Map<String, String>,
    onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClickLabel = t(tr, "edit_account"), onClick = onClick)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        AccountBadge(account)
        Column(Modifier.weight(1f)) {
            Text(account.name, color = th.fg, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val notes = buildList {
                if (account.currency != mainCurrency) add(account.currency)
                if (!account.includeInTotal) add(t(tr, "not_in_total"))
            }
            if (notes.isNotEmpty()) Text(notes.joinToString(" · "), color = th.fg.copy(alpha = 0.5f), fontSize = 11.sp)
        }
        Text(
            balance.inCurrency(account.currency),
            color = if (balance.minor < 0) kBad else th.fg,
            fontWeight = FontWeight.SemiBold, fontSize = 14.sp
        )
    }
}

/** Account chooser for the entry dialogs. Hidden when there is only one account. */
@Composable
fun AccountPicker(
    data: BudgetData,
    selected: Long?,
    th: AppThemeData,
    tr: Map<String, String>,
    label: String = t(tr, "account"),
    extra: Account? = null,
    hideIfSingle: Boolean = true,
    onSelect: (Long) -> Unit,
) {
    val options = (data.activeAccounts + listOfNotNull(extra)).distinctBy { it.id }
    if (options.size <= 1 && hideIfSingle) return
    val current = data.account(selected)
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedTextField(
            value = current?.let { "${it.name} · ${it.currency}" } ?: "", onValueChange = {},
            label = { Text(label) },
            readOnly = true, singleLine = true, colors = otfColors(th),
            shape = RoundedCornerShape(12.dp),
            leadingIcon = { AccountBadge(current, 26) },
            trailingIcon = {
                Icon(Icons.Default.ArrowDropDown, null, tint = th.fg,
                    modifier = Modifier.clickable(role = Role.Button, onClickLabel = label) { expanded = true })
            },
            modifier = Modifier.fillMaxWidth()
        )
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }, modifier = Modifier.background(th.cardBg)) {
            options.forEach { a ->
                DropdownMenuItem(
                    leadingIcon = { AccountBadge(a, 26) },
                    text = { Text("${a.name} · ${a.currency}", color = th.fg) },
                    onClick = { onSelect(a.id); expanded = false }
                )
            }
        }
    }
}

/** Remembers the account a new entry goes to: the last used one, loaded once. */
@Composable
fun rememberEntryAccount(vm: BudgetViewModel): MutableState<Long?> {
    val state = remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(Unit) { if (state.value == null) state.value = vm.lastUsedAccount() }
    return state
}

/** Create an account, or edit [existing]. */
@Composable
fun AccountDialog(
    existing: Account?,
    vm: BudgetViewModel,
    mainCurrency: String,
    language: String,
    th: AppThemeData,
    tr: Map<String, String>,
    onDismiss: () -> Unit,
) {
    val data by vm.data.collectAsState()
    var name by remember { mutableStateOf(existing?.name ?: "") }
    var icon by remember { mutableStateOf(existing?.icon ?: "") }
    var color by remember { mutableIntStateOf(existing?.color ?: (data.accounts.size % kChartColors.size)) }
    var currency by remember { mutableStateOf(existing?.currency ?: mainCurrency) }
    var startStr by remember { mutableStateOf(existing?.startingBalance?.takeIf { it.minor != 0L }?.toInputString() ?: "") }
    var include by remember { mutableStateOf(existing?.includeInTotal ?: true) }
    var groupId by remember { mutableStateOf(existing?.groupId) }
    var used by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var currencyOpen by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    LaunchedEffect(existing?.id) { used = existing != null && vm.isAccountUsed(existing.id) }
    val canDelete = existing != null && data.activeAccounts.size > 1

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(t(tr, if (existing == null) "add_account" else "edit_account"), color = th.fg, fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name, onValueChange = { name = it; error = null },
                    label = { Text(t(tr, "account_name")) },
                    singleLine = true, colors = otfColors(th), shape = RoundedCornerShape(12.dp),
                    isError = error != null && name.isBlank()
                )
                Text(t(tr, "account_icon"), fontSize = 12.sp, color = th.fg.copy(alpha = 0.6f))
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    (kAccountEmoji + kAccountIcons.keys.map { "mi:$it" }).forEach { key ->
                        val sel = icon == key || (icon.isBlank() && key == kAccountEmoji.first())
                        Box(
                            Modifier.size(40.dp).clip(CircleShape)
                                .border(if (sel) 2.dp else 1.dp, if (sel) th.accent else th.fg.copy(alpha = 0.15f), CircleShape)
                                .clickable(role = Role.RadioButton) { icon = key }
                                .semantics { this.selected = sel },
                            contentAlignment = Alignment.Center
                        ) { AccountIconContent(key, accountColor(color), 40) }
                    }
                }
                OutlinedTextField(
                    value = if (icon.startsWith("mi:")) "" else icon,
                    onValueChange = { icon = it.trim().take(8) },
                    label = { Text(t(tr, "own_emoji")) },
                    singleLine = true, colors = otfColors(th), shape = RoundedCornerShape(12.dp)
                )
                Text(t(tr, "account_color"), fontSize = 12.sp, color = th.fg.copy(alpha = 0.6f))
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    kChartColors.forEachIndexed { i, c ->
                        val sel = i == color
                        Box(
                            Modifier.size(32.dp).clip(CircleShape).background(c)
                                .border(if (sel) 3.dp else 0.dp, th.fg, CircleShape)
                                .clickable(role = Role.RadioButton, onClickLabel = "${i + 1}") { color = i }
                                .semantics { this.selected = sel; contentDescription = "${t(tr, "account_color")} ${i + 1}" }
                        )
                    }
                }
                // Currency: fixed once the account has entries
                Box {
                    OutlinedTextField(
                        value = "${currency}  ${Currencies.symbol(currency)}  ${Currencies.displayName(currency, language)}",
                        onValueChange = {}, readOnly = true, singleLine = true, enabled = !used,
                        label = { Text(t(tr, "account_currency")) },
                        colors = otfColors(th), shape = RoundedCornerShape(12.dp),
                        trailingIcon = {
                            if (!used) Icon(Icons.Default.ArrowDropDown, null, tint = th.fg,
                                modifier = Modifier.clickable(role = Role.Button) { currencyOpen = true })
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                    DropdownMenu(expanded = currencyOpen, onDismissRequest = { currencyOpen = false }, modifier = Modifier.background(th.cardBg)) {
                        Currencies.all.forEach { cur ->
                            DropdownMenuItem(
                                text = { Text("${cur.code}  ${cur.symbol}  ${Currencies.displayName(cur.code, language)}", color = th.fg) },
                                onClick = { currency = cur.code; currencyOpen = false }
                            )
                        }
                    }
                }
                if (used) Text(t(tr, "currency_locked"), fontSize = 11.sp, color = th.fg.copy(alpha = 0.55f))
                OutlinedTextField(
                    value = startStr, onValueChange = { startStr = it; error = null },
                    label = { Text(t(tr, "starting_balance")) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true, colors = otfColors(th), shape = RoundedCornerShape(12.dp),
                    trailingIcon = { Text(Currencies.symbol(currency), color = th.accent, fontWeight = FontWeight.SemiBold) },
                    isError = startStr.isNotBlank() && Money.parse(startStr) == null
                )
                Text(t(tr, "starting_balance_hint"), fontSize = 11.sp, color = th.fg.copy(alpha = 0.45f))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(t(tr, "include_in_total"), color = th.fg, fontSize = 13.sp)
                        Text(t(tr, "include_in_total_hint"), color = th.fg.copy(alpha = 0.45f), fontSize = 11.sp)
                    }
                    Switch(
                        checked = include, onCheckedChange = { include = it },
                        colors = SwitchDefaults.colors(checkedTrackColor = th.accent)
                    )
                }
                AccountGroupPicker(data, groupId, th, tr) { groupId = it }
                error?.let { Text(it, color = kBad, fontSize = 12.sp) }
                if (existing != null) {
                    TextButton(onClick = { confirmDelete = true }, enabled = canDelete) {
                        Text(t(tr, "delete_account"), color = if (canDelete) kBad else th.fg.copy(alpha = 0.3f))
                    }
                    if (!canDelete) Text(t(tr, "last_account_note"), fontSize = 11.sp, color = th.fg.copy(alpha = 0.45f))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val start = if (startStr.isBlank()) Money.ZERO else Money.parse(startStr)
                if (name.isBlank() || start == null) { error = t(tr, "account_invalid"); return@TextButton }
                vm.saveAccount(existing?.id, AccountInput(name, icon, color, currency, start, include, groupId)) { result ->
                    when (result) {
                        SaveAccountResult.SAVED -> onDismiss()
                        SaveAccountResult.DUPLICATE_NAME -> error = t(tr, "account_name_taken")
                        SaveAccountResult.CURRENCY_LOCKED -> error = t(tr, "currency_locked")
                        else -> error = t(tr, "account_invalid")
                    }
                }
            }) { Text(t(tr, "ok"), color = th.accent, fontWeight = FontWeight.SemiBold) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(t(tr, "cancel"), color = th.fg.copy(alpha = 0.6f)) } },
        containerColor = th.cardBg,
        shape = RoundedCornerShape(24.dp)
    )
    if (confirmDelete && existing != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            text = { Text(t(tr, if (used) "confirm_archive_account" else "confirm_delete_account"), color = th.fg) },
            confirmButton = {
                TextButton(onClick = { vm.deleteAccount(existing.id); confirmDelete = false; onDismiss() }) {
                    Text(t(tr, "delete"), color = kBad, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(t(tr, "cancel"), color = th.fg.copy(alpha = 0.6f)) } },
            containerColor = th.cardBg, shape = RoundedCornerShape(24.dp)
        )
    }
}

/** Optional group of the account. Placeholder until groups exist: shows nothing without groups. */
@Composable
fun AccountGroupPicker(data: BudgetData, groupId: Long?, th: AppThemeData, tr: Map<String, String>, onSelect: (Long?) -> Unit) {
    if (data.groups.isEmpty()) return
    var open by remember { mutableStateOf(false) }
    val current = data.groups.firstOrNull { it.id == groupId }
    Box {
        OutlinedTextField(
            value = current?.name ?: t(tr, "no_group"), onValueChange = {}, readOnly = true, singleLine = true,
            label = { Text(t(tr, "account_group")) }, colors = otfColors(th), shape = RoundedCornerShape(12.dp),
            trailingIcon = { Icon(Icons.Default.ArrowDropDown, null, tint = th.fg, modifier = Modifier.clickable(role = Role.Button) { open = true }) },
            modifier = Modifier.fillMaxWidth()
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, modifier = Modifier.background(th.cardBg)) {
            DropdownMenuItem(text = { Text(t(tr, "no_group"), color = th.fg) }, onClick = { onSelect(null); open = false })
            data.groups.sortedWith(compareBy({ it.sortOrder }, { it.id })).forEach { g ->
                DropdownMenuItem(text = { Text(g.name, color = th.fg) }, onClick = { onSelect(g.id); open = false })
            }
        }
    }
}

/** Reorder accounts and bring archived ones back. */
@Composable
fun ManageAccountsDialog(
    vm: BudgetViewModel,
    mainCurrency: String,
    th: AppThemeData,
    tr: Map<String, String>,
    onEdit: (Account) -> Unit,
    onDismiss: () -> Unit,
) {
    val data by vm.data.collectAsState()
    val active = data.activeAccounts
    val archived = data.accounts.filter { it.isArchived }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(t(tr, "manage_accounts"), color = th.fg, fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                active.forEachIndexed { i, a ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) { AccountRow(a, data.balance(a), mainCurrency, th, tr) { onEdit(a) } }
                        SmallIconButton(Icons.Default.KeyboardArrowUp, "${t(tr, "move_up")}: ${a.name}", th.fg, enabled = i > 0) { vm.moveAccount(a.id, -1) }
                        SmallIconButton(Icons.Default.KeyboardArrowDown, "${t(tr, "move_down")}: ${a.name}", th.fg, enabled = i < active.lastIndex) { vm.moveAccount(a.id, 1) }
                    }
                }
                if (archived.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text(t(tr, "archived_accounts"), color = th.fg.copy(alpha = 0.6f), fontSize = 12.sp)
                    archived.forEach { a ->
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            AccountBadge(a, 28)
                            Column(Modifier.weight(1f)) {
                                Text(a.name, color = th.fg.copy(alpha = 0.7f), fontSize = 13.sp)
                                Text(data.balance(a).inCurrency(a.currency), color = th.fg.copy(alpha = 0.45f), fontSize = 11.sp)
                            }
                            TextButton(onClick = { vm.restoreAccount(a.id) }) { Text(t(tr, "restore"), color = th.accent) }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(t(tr, "ok"), color = th.accent, fontWeight = FontWeight.SemiBold) } },
        containerColor = th.cardBg,
        shape = RoundedCornerShape(24.dp)
    )
}
