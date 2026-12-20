package app.flowi.data.db

import app.flowi.domain.model.AppSettings
import app.flowi.domain.model.Category
import app.flowi.domain.model.CategoryKind
import app.flowi.domain.model.CategoryMode
import app.flowi.domain.model.Money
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
)

fun TxnEntity.toDomain() = Txn(
    id = id,
    type = TxnType.of(type),
    categoryId = categoryId,
    source = source,
    amount = Money(amountMinor),
    description = description,
    date = date,
    splitGroup = splitGroup,
    seq = seq,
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
)

fun Map<String, String>.toAppSettings() = AppSettings(
    language = this[SettingKeys.LANGUAGE] ?: "en",
    theme = this[SettingKeys.THEME] ?: "matcha",
    currency = this[SettingKeys.CURRENCY] ?: "Dollar",
    monthResetDay = (this[SettingKeys.MONTH_RESET_DAY]?.toIntOrNull() ?: 1).coerceIn(1, 31),
    aiProvider = this[SettingKeys.AI_PROVIDER] ?: "gemini",
    hideAmounts = this[SettingKeys.HIDE_AMOUNTS] == "1",
)
