package app.flowi.data.db

import app.flowi.domain.currency.Currencies
import app.flowi.domain.model.Account
import app.flowi.domain.model.AccountGroup
import app.flowi.domain.model.AppSettings
import app.flowi.domain.model.Transfer
import app.flowi.domain.model.Category
import app.flowi.domain.model.CategoryKind
import app.flowi.domain.model.CategoryMode
import app.flowi.domain.model.Money
import app.flowi.domain.model.Tag
import app.flowi.domain.model.Txn
import app.flowi.domain.model.TxnType

fun CategoryEntity.toDomain() = Category(
    id = id,
    name = name,
    mode = if (isUnallocated) CategoryMode.UNALLOCATED else CategoryMode.of(mode),
    valueBps = valueBps ?: 0,
    fixedAmount = Money(valueMinor ?: 0L),
    overdraft = overdraft,
    kind = CategoryKind.of(kind),
    sortOrder = sortOrder,
    isUnallocated = isUnallocated,
    archivedAt = archivedAt,
    parentId = parentId,
)

fun Category.toEntity() = CategoryEntity(
    id = id,
    name = name,
    mode = mode.key,
    valueBps = if (mode == CategoryMode.PERCENTAGE) valueBps else null,
    valueMinor = if (mode.isFixed) fixedAmount.minor else null,
    overdraft = overdraft,
    kind = kind.key,
    sortOrder = sortOrder,
    isUnallocated = isUnallocated,
    archivedAt = archivedAt,
    parentId = parentId,
)

fun TxnEntity.toDomain(tags: List<Long> = emptyList()) = Txn(
    id = id,
    type = TxnType.of(type),
    categoryId = categoryId,
    source = source,
    amount = Money(amountMinor),
    description = description,
    date = date,
    splitGroup = splitGroup,
    seq = seq,
    accountId = accountId,
    note = note,
    photoPath = photoPath,
    place = place,
    tags = tags,
)

fun Txn.toEntity() = TxnEntity(
    id = id,
    type = type.key,
    categoryId = categoryId,
    source = source,
    amountMinor = amount.minor,
    description = description,
    date = date,
    splitGroup = splitGroup,
    seq = seq,
    accountId = accountId,
    note = note,
    photoPath = photoPath,
    place = place,
)

fun TagEntity.toDomain() = Tag(id, name)

/** Entries with their tags (sorted by tag id). */
fun List<TxnEntity>.toDomain(txnTags: List<TxnTagEntity>): List<Txn> {
    val byTxn = txnTags.groupBy({ it.txnId }, { it.tagId })
    return map { it.toDomain(byTxn[it.id]?.sorted() ?: emptyList()) }
}

fun AccountEntity.toDomain() = Account(
    id = id, name = name, icon = icon, color = color, currency = currency,
    startingBalance = Money(startingBalanceMinor), includeInTotal = includeInTotal,
    groupId = groupId, sortOrder = sortOrder, archivedAt = archivedAt,
)

fun Account.toEntity() = AccountEntity(
    id = id, name = name, icon = icon, color = color, currency = currency,
    startingBalanceMinor = startingBalance.minor, includeInTotal = includeInTotal,
    groupId = groupId, sortOrder = sortOrder, archivedAt = archivedAt,
)

fun AccountGroupEntity.toDomain() = AccountGroup(id, name, sortOrder, collapsed)
fun AccountGroup.toEntity() = AccountGroupEntity(id, name, sortOrder, collapsed)

fun TransferEntity.toDomain() = Transfer(
    id = id, fromAccountId = fromAccount, toAccountId = toAccount,
    fromAmount = Money(fromAmountMinor), toAmount = Money(toAmountMinor),
    rate = rate.toBigDecimalOrNull() ?: java.math.BigDecimal.ONE, date = date, note = note, seq = seq,
)

fun Transfer.toEntity() = TransferEntity(
    id = id, fromAccount = fromAccountId, toAccount = toAccountId,
    fromAmountMinor = fromAmount.minor, toAmountMinor = toAmount.minor,
    rate = rate.stripTrailingZeros().toPlainString(), date = date, note = note, seq = seq,
)

fun Map<String, String>.toAppSettings() = AppSettings(
    language = this[SettingKeys.LANGUAGE] ?: "en",
    theme = this[SettingKeys.THEME] ?: "matcha",
    currency = Currencies.normalize(this[SettingKeys.CURRENCY]),
    monthResetDay = (this[SettingKeys.MONTH_RESET_DAY]?.toIntOrNull() ?: 1).coerceIn(1, 31),
    aiProvider = this[SettingKeys.AI_PROVIDER] ?: "gemini",
    hideAmounts = this[SettingKeys.HIDE_AMOUNTS] == "1",
)
