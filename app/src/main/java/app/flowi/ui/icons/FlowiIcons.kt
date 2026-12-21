package app.flowi.ui.icons

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * Flowi's own icons: one thin rounded line on a 24 × 24 grid, no fill and no
 * color of their own, so each takes the color of the theme it is shown in.
 * The ones used in widgets are repeated as drawables (ic_widget_*.xml).
 */
object FlowiIcons {
    private fun line(path: String, mirror: Boolean = false): Lazy<ImageVector> = lazy(LazyThreadSafetyMode.NONE) {
        ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f, autoMirror = mirror).addPath(
            pathData = addPathNodes(path), stroke = SolidColor(Color.Black), strokeLineWidth = 1.75f,
            strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
        ).build()
    }

    // ── Actions and signs ──
    val Add by line("M12 5v14M5 12h14")
    val Close by line("M6.5 6.5l11 11M17.5 6.5l-11 11")
    val Check by line("M5 12.5l4.5 4.5L19 7.5")
    val Down by line("M6.5 9.5l5.5 5.5 5.5-5.5")
    val Up by line("M6.5 14.5L12 9l5.5 5.5")
    val Next by line("M9.5 6.5L15 12l-5.5 5.5", mirror = true)
    val Edit by line("M4.5 19.5l1-4L15.8 5.2a1.98 1.98 0 0 1 2.8 2.8L8.5 18.5zM13.8 7.2l3 3")
    val Delete by line("M5 7h14M9.5 7V4.5h5V7M7 7l.8 12.5h8.4L17 7M10.5 10.5v5.5M13.5 10.5v5.5")
    val Search by line("M11 5a6 6 0 1 0 0 12a6 6 0 1 0 0-12zM15.5 15.5L20 20")
    val Calendar by line("M5.5 6h13a1.5 1.5 0 0 1 1.5 1.5v11a1.5 1.5 0 0 1-1.5 1.5h-13A1.5 1.5 0 0 1 4 18.5v-11A1.5 1.5 0 0 1 5.5 6zM4 10.5h16M8.5 4v3.5M15.5 4v3.5")
    val Refresh by line("M19 12a7 7 0 1 1-2-4.9L19.5 9.5M19.5 5v4.5H15")
    val Grip by line("M5 9.5h14M5 14.5h14")
    val Empty by line("M4 13.5L6.5 6h11L20 13.5V19H4zM4 13.5h4.5a3.5 3.5 0 0 0 7 0H20")
    val Copy by line("M9 9h10.5v10.5H9zM15 9V4.5H4.5V15H9")
    val Backspace by line("M9 6h9.5A1.5 1.5 0 0 1 20 7.5v9a1.5 1.5 0 0 1-1.5 1.5H9l-5.5-6zM11.5 9.8l4.4 4.4M15.9 9.8l-4.4 4.4")
    val Expense by line("M12 5v14M6 13l6 6 6-6")
    val Income by line("M12 19V5M6 11l6-6 6 6")
    val Swap by line("M5 8.5h14M16 5.5l3 3-3 3M19 15.5H5M8 12.5l-3 3 3 3")
    val Split by line("M12 20v-6L5.5 7.5M12 14l6.5-6.5M5.5 12V7.5H10M14 7.5h4.5V12")
    val Receipt by line("M6 4h12v16l-2-1.5-2 1.5-2-1.5-2 1.5-2-1.5L6 20zM9.5 8.5h5M9.5 12.5h5")
    val Spark by line("M10.5 4.5c.7 4.6 2.4 6.3 7 7-4.6.7-6.3 2.4-7 7-.7-4.6-2.4-6.3-7-7 4.6-.7 6.3-2.4 7-7zM18.5 16v4M16.5 18h4")
    val Mic by line("M12 4a2.5 2.5 0 0 1 2.5 2.5v5a2.5 2.5 0 0 1-5 0v-5A2.5 2.5 0 0 1 12 4zM6.5 11.5a5.5 5.5 0 0 0 11 0M12 17v3")
    val Camera by line("M5 8h3l1.5-2.5h5L16 8h3a1 1 0 0 1 1 1v9a1 1 0 0 1-1 1H5a1 1 0 0 1-1-1V9a1 1 0 0 1 1-1zM12 10.3a3 3 0 1 0 0 6a3 3 0 1 0 0-6z")
    val Picture by line("M5 5h14a1 1 0 0 1 1 1v12a1 1 0 0 1-1 1H5a1 1 0 0 1-1-1V6a1 1 0 0 1 1-1zM4.5 17l4.5-5 3.5 3.5 2.5-2.5 4.5 4.5M15.5 9h.01")
    val Target by line("M12 4a8 8 0 1 0 0 16a8 8 0 1 0 0-16zM12 8a4 4 0 1 0 0 8a4 4 0 1 0 0-8zM12 12h.01")
    val Warning by line("M12 4.5l8.5 15h-17zM12 10v4.5M12 17h.01")
    val Leaf by line("M7 17.5C4 11 10 5 19.5 5c0 9-5.5 15.5-12.5 12.5zM4.5 20L13 11.5")
    val Podium by line("M9 19.5V5h6v14.5M9 11.5H4v8h16v-5h-5")
    val Bulb by line("M9.5 17v-1.2a6 6 0 1 1 5 0V17zM10.5 20h3")

    val Bell by line("M6.5 16.5V11a5.5 5.5 0 0 1 11 0v5.5L19 18H5zM10 20.5h4M12 5.5V4")
    val Globe by line("M12 4a8 8 0 1 0 0 16a8 8 0 1 0 0-16zM4 12h16M12 4c5 5 5 11 0 16c-5-5-5-11 0-16")
    val Palette by line("M12 4a8 8 0 1 0 0 16c1.6 0 2-1.1 1.4-2.3c-.7-1.5.2-2.7 1.8-2.7H17a3 3 0 0 0 3-3C20 7.5 16.5 4 12 4zM8 12.5h.01M9.5 8.5h.01M14.5 8.5h.01")
    val Info by line("M12 4a8 8 0 1 0 0 16a8 8 0 1 0 0-16zM12 11.2v5M12 8h.01")

    // ── Bottom bar ──
    val Chart by line("M5.5 19v-6M12 19V5M18.5 19v-9", mirror = true)
    val Lines by line("M4.5 7h15M4.5 12h11M4.5 17h7", mirror = true)
    val Sliders by line("M4 8h8.5M17.5 8H20M4 16h2.5M11.5 16H20M15 5.5a2.5 2.5 0 1 0 0 5a2.5 2.5 0 1 0 0-5zM9 13.5a2.5 2.5 0 1 0 0 5a2.5 2.5 0 1 0 0-5z")

    // ── Categories and accounts ──
    val Food by line("M5 4v4.5a2.5 2.5 0 0 0 5 0V4M7.5 4v16M17 20V4c-2 1.2-3 4.2-3 9h3")
    val Groceries by line("M4 10h16l-1.7 9H5.7zM8 10l3-5.5M16 10l-3-5.5M10 13.5v2.2M14 13.5v2.2")
    val Coffee by line("M5 9h11v6a4 4 0 0 1-4 4H9a4 4 0 0 1-4-4zM16 10.5h1.5a2.25 2.25 0 0 1 0 4.5H16M8.5 4v2M12.5 4v2")
    val Drink by line("M5.5 5h13L12 12.5zM12 12.5V19M8.5 19.5h7")
    val Home by line("M4 11.5L12 5l8 6.5M6 10v9.5h12V10M10 19.5V14h4v5.5")
    val Bolt by line("M13 4L6 13.5h5.5L11 20l7-9.5h-5.5z")
    val Bill by line("M7 4h7l4 4v12H7zM14 4v4h4M10 12.5h5M10 16h5")
    val Car by line("M4 16v-4l1.8-5a1.5 1.5 0 0 1 1.4-1h9.6a1.5 1.5 0 0 1 1.4 1l1.8 5v4a1 1 0 0 1-1 1H5a1 1 0 0 1-1-1zM4.2 11.5h15.6M7.5 14.3h.01M16.5 14.3h.01M6.5 17v2M17.5 17v2")
    val Bus by line("M6.5 4.5h11A1.5 1.5 0 0 1 19 6v10a1 1 0 0 1-1 1H6a1 1 0 0 1-1-1V6a1.5 1.5 0 0 1 1.5-1.5zM5 11.5h14M8 14.3h.01M16 14.3h.01M8 17v2.5M16 17v2.5")
    val Fuel by line("M5 20V6a1.5 1.5 0 0 1 1.5-1.5h5A1.5 1.5 0 0 1 13 6v14M4 20h10M5 11h8M13 13h1a1.5 1.5 0 0 1 1.5 1.5v2a1.75 1.75 0 0 0 3.5 0V9l-3-3")
    val Travel by line("M20 4L4 11l6 3 3 6zM20 4L10 14")
    val Health by line("M9.5 4.5h5v5h5v5h-5v5h-5v-5h-5v-5h5z")
    val Sport by line("M8 7.5v9M16 7.5v9M8 12h8M5 9.5v5M19 9.5v5")
    val Clothes by line("M9 5L4 8l1.8 3.5L8 10.5V19h8v-8.5l2.2 1L20 8l-5-3a3 3 0 0 1-6 0z")
    val Shopping by line("M6 8.5h12l1 11.5H5zM9 11V7a3 3 0 0 1 6 0v4")
    val Beauty by line("M7 15a2.3 2.3 0 1 0 0 4.6a2.3 2.3 0 1 0 0-4.6zM17 15a2.3 2.3 0 1 0 0 4.6a2.3 2.3 0 1 0 0-4.6zM8.4 15.4L15.8 4.5M15.6 15.4L8.2 4.5")
    val Games by line("M8 7.5h8a4.5 4.5 0 0 1 4.4 5.4l-.6 3a2 2 0 0 1-3.5.9L14.5 14.5h-5l-1.8 2.3a2 2 0 0 1-3.5-.9l-.6-3A4.5 4.5 0 0 1 8 7.5zM8.3 9.8v2.6M7 11.1h2.6M15.7 11.1h.01")
    val Ticket by line("M4 8a1 1 0 0 1 1-1h14a1 1 0 0 1 1 1v2a2 2 0 0 0 0 4v2a1 1 0 0 1-1 1H5a1 1 0 0 1-1-1v-2a2 2 0 0 0 0-4zM14 7.2v1.6M14 11.2v1.6M14 15.2v1.6")
    val Music by line("M9 17V6l10-2v11M9 17a2.5 2.5 0 1 1-5 0a2.5 2.5 0 1 1 5 0zM19 15a2.5 2.5 0 1 1-5 0a2.5 2.5 0 1 1 5 0z")
    val Book by line("M12 7c-2-1.5-4.5-2-8-2v13c3.5 0 6 .5 8 2 2-1.5 4.5-2 8-2V5c-3.5 0-6 .5-8 2zM12 7v13")
    val Work by line("M5 8h14a1 1 0 0 1 1 1v9a1 1 0 0 1-1 1H5a1 1 0 0 1-1-1V9a1 1 0 0 1 1-1zM9 8V5.5h6V8M4 13h16")
    val Phone by line("M8 4h8a1 1 0 0 1 1 1v14a1 1 0 0 1-1 1H8a1 1 0 0 1-1-1V5a1 1 0 0 1 1-1zM11 17h2")
    val Internet by line("M4 10a11.5 11.5 0 0 1 16 0M6.8 13.2a7.5 7.5 0 0 1 10.4 0M9.6 16.2a3.5 3.5 0 0 1 4.8 0M12 19h.01")
    val Repeat by line("M5 11V9.5A2.5 2.5 0 0 1 7.5 7H19M16 4l3 3-3 3M19 13v1.5a2.5 2.5 0 0 1-2.5 2.5H5M8 14l-3 3 3 3")
    val Gift by line("M5.5 12h13v8h-13zM4 8h16v4H4zM12 8v12M12 8C9 8 7.5 7 7.5 5.6S10.8 3.5 12 8c1.2-4.5 4.5-3.8 4.5-2.4S15 8 12 8")
    val Kids by line("M12 4a8 8 0 1 0 0 16a8 8 0 1 0 0-16zM8.8 14a4 4 0 0 0 6.4 0M9.5 10h.01M14.5 10h.01")
    val Pet by line("M12 12c-2.4 0-4.5 2.6-4.5 4.7 0 1.4 1 2 2.1 2 .9 0 1.5-.4 2.4-.4s1.5.4 2.4.4c1.1 0 2.1-.6 2.1-2C16.5 14.6 14.4 12 12 12zM5.5 10.5v1M9.5 6v1.5M14.5 6v1.5M18.5 10.5v1")
    val Repair by line("M14.5 9.5L6 18a1.7 1.7 0 0 1-2.4-2.4l8.5-8.5a4.5 4.5 0 0 1 5.9-3l-2.7 2.7.5 2.4 2.4.5 2.7-2.7a4.5 4.5 0 0 1-6.4 5.5")
    val Heart by line("M12 19.5C7 16 4 13 4 9.5A4.2 4.2 0 0 1 12 8a4.2 4.2 0 0 1 8 1.5c0 3.5-3 6.5-8 10z")
    val Savings by line("M6 10.5C7 8.3 9.3 7 12.5 7c.9 0 1.7.1 2.5.3L17.5 5.5v3c.9.7 1.5 1.5 1.8 2.5h1.7v4h-2.2c-.4.8-1 1.4-1.8 2v2.5h-3V18h-3.5v1.5h-3V17C5.9 16 5 14.5 5 12.7c0-.8.3-1.5 1-2.2zM5 12.7c-1.2 0-2-.7-2-1.7M15.5 11h.01M9.5 10h3")
    val Coins by line("M4 7.5C4 6.1 6.2 5 9 5s5 1.1 5 2.5S11.8 10 9 10 4 8.9 4 7.5zM4 7.5v6c0 1 1.3 1.9 3.2 2.3M10 14c0-1.4 2.2-2.5 5-2.5s5 1.1 5 2.5-2.2 2.5-5 2.5-5-1.1-5-2.5zM10 14v3.5c0 1.4 2.2 2.5 5 2.5s5-1.1 5-2.5V14")
    val Invest by line("M4 17l5.5-5.5 3.5 3.5L20 8M15 8h5v5")
    val Shield by line("M12 4l7 2.5V12c0 4-3 6.8-7 8.5-4-1.7-7-4.5-7-8.5V6.5z")
    val Umbrella by line("M4 12.5a8 8 0 0 1 16 0zM12 12.5V18a1.75 1.75 0 0 0 3.5 0M12 4.5V3.5")
    val Card by line("M5 6h14a1.5 1.5 0 0 1 1.5 1.5v9A1.5 1.5 0 0 1 19 18H5a1.5 1.5 0 0 1-1.5-1.5v-9A1.5 1.5 0 0 1 5 6zM3.5 10h17M7 14.5h3")
    val Cash by line("M3.5 7h17v10h-17zM12 9.5a2.5 2.5 0 1 0 0 5a2.5 2.5 0 1 0 0-5zM6.5 12h.01M17.5 12h.01")
    val Bank by line("M4 9.5L12 5l8 4.5zM6.5 12.5V17M10.2 12.5V17M13.8 12.5V17M17.5 12.5V17M4 19.5h16")
    val Wallet by line("M17 8V5H5.5a1.5 1.5 0 0 0 0 3H19a1 1 0 0 1 1 1v9a1 1 0 0 1-1 1H6a2 2 0 0 1-2-2V6.5M16 13.5h.01")
    val Lock by line("M6.5 11h11a1 1 0 0 1 1 1v7a1 1 0 0 1-1 1h-11a1 1 0 0 1-1-1v-7a1 1 0 0 1 1-1zM8.5 11V8a3.5 3.5 0 0 1 7 0v3")
    val Person by line("M12 4.5a3.5 3.5 0 1 0 0 7a3.5 3.5 0 1 0 0-7zM5 20a7 7 0 0 1 14 0")
    val Place by line("M12 20.5c4-4 6.5-7 6.5-10a6.5 6.5 0 0 0-13 0c0 3 2.5 6 6.5 10zM12 8a2.5 2.5 0 1 0 0 5a2.5 2.5 0 1 0 0-5z")
    val Star by line("M12 4l2.4 5 5.4.7-4 3.8 1 5.4L12 16.3 7.2 18.9l1-5.4-4-3.8 5.4-.7z")
    val Tag by line("M4.5 4.5H11l9 9L13.5 20l-9-9zM8.5 8.5h.01")
}

/** The icons a category or an account can have, by the key that is stored. */
val kPickIcons: Map<String, ImageVector> by lazy(LazyThreadSafetyMode.NONE) {
    with(FlowiIcons) {
        linkedMapOf(
            "groceries" to Groceries, "food" to Food, "coffee" to Coffee, "drink" to Drink,
            "home" to Home, "bolt" to Bolt, "bill" to Bill, "repair" to Repair,
            "car" to Car, "bus" to Bus, "fuel" to Fuel, "travel" to Travel,
            "health" to Health, "sport" to Sport, "beauty" to Beauty, "heart" to Heart,
            "clothes" to Clothes, "shopping" to Shopping, "gift" to Gift, "tag" to Tag,
            "games" to Games, "ticket" to Ticket, "music" to Music, "book" to Book,
            "work" to Work, "phone" to Phone, "internet" to Internet, "repeat" to Repeat,
            "kids" to Kids, "pet" to Pet, "person" to Person, "place" to Place,
            "savings" to Savings, "coins" to Coins, "invest" to Invest, "target" to Target,
            "shield" to Shield, "umbrella" to Umbrella, "bank" to Bank, "card" to Card,
            "cash" to Cash, "wallet" to Wallet, "lock" to Lock, "star" to Star,
        )
    }
}
