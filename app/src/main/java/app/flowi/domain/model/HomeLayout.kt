package app.flowi.domain.model

/** The parts of the Home screen that can be hidden and moved. */
enum class HomeBlock(val key: String) {
    BALANCE("balance"), PLAN("plan"), ACCOUNTS("accounts"), FAVOURITES("favourites"), BUTTONS("buttons"), CATEGORIES("categories");
}

/** Order of the Home screen's parts, and which are hidden. Holds every [HomeBlock] exactly once. */
data class HomeLayout(val order: List<HomeBlock> = HomeBlock.entries, val hidden: Set<HomeBlock> = emptySet()) {

    val visible: List<HomeBlock> get() = order.filter { it !in hidden }

    fun move(b: HomeBlock, by: Int): HomeLayout {
        val from = order.indexOf(b)
        val to = (from + by).coerceIn(0, order.lastIndex)
        return copy(order = order.toMutableList().apply { add(to, removeAt(from)) })
    }

    fun show(b: HomeBlock, on: Boolean): HomeLayout = copy(hidden = if (on) hidden - b else hidden + b)

    /** "balance,-plan,accounts,…": a minus marks a hidden part. */
    fun save(): String = order.joinToString(",") { (if (it in hidden) "-" else "") + it.key }

    companion object {
        /**
         * Reads [save]'s text. Names this version does not know are left out,
         * parts the text does not name (added later) go where they are by
         * default and are shown.
         */
        fun read(text: String?): HomeLayout {
            if (text.isNullOrBlank()) return HomeLayout()
            val order = mutableListOf<HomeBlock>()
            val hidden = mutableSetOf<HomeBlock>()
            text.split(',').map { it.trim() }.forEach { s ->
                val b = HomeBlock.entries.firstOrNull { it.key == s.removePrefix("-") } ?: return@forEach
                if (b in order) return@forEach
                order += b
                if (s.startsWith("-")) hidden += b
            }
            HomeBlock.entries.forEach { b -> if (b !in order) order.add(b.ordinal.coerceAtMost(order.size), b) }
            return HomeLayout(order, hidden)
        }
    }
}
