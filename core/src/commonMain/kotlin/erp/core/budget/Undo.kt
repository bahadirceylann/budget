package erp.core.budget

/**
 * Değişiklik bazlı geri alma. [before] → [after] değişikliğini, o arada yapılmış başka değişiklikleri
 * bozmadan [current] üzerinde geri çevirir: yalnızca bu değişikliğin dokunduğu kayıtlar eski hâline döner.
 */
object Undo {
    fun revert(before: UserData, after: UserData, current: UserData): UserData = current.copy(
        subscriptions = list(before.subscriptions, after.subscriptions, current.subscriptions) { it.id },
        bills = list(before.bills, after.bills, current.bills) { it.id },
        people = list(before.people, after.people, current.people) { it.id },
        settlements = list(before.settlements, after.settlements, current.settlements) { it.id },
        incomes = list(before.incomes, after.incomes, current.incomes) { it.id },
        cardPayments = list(before.cardPayments, after.cardPayments, current.cardPayments) { it.id },
        goals = list(before.goals, after.goals, current.goals) { it.id },
        accounts = list(before.accounts, after.accounts, current.accounts) { it.id },
        holdings = list(before.holdings, after.holdings, current.holdings) { it.id },
        cash = list(before.cash, after.cash, current.cash) { it.id },
        sales = list(before.sales, after.sales, current.sales) { it.id },
        shopping = list(before.shopping, after.shopping, current.shopping) { it.id },
        shoppingHistory = map(before.shoppingHistory, after.shoppingHistory, current.shoppingHistory),
        netWorthHistory = list(before.netWorthHistory, after.netWorthHistory, current.netWorthHistory) { it.month },
        cardCycles = map(before.cardCycles, after.cardCycles, current.cardCycles),
        fxRates = map(before.fxRates, after.fxRates, current.fxRates),
        budgets = map(before.budgets, after.budgets, current.budgets),
        categoryRules = map(before.categoryRules, after.categoryRules, current.categoryRules),
        merchantAliases = map(before.merchantAliases, after.merchantAliases, current.merchantAliases),
        txNotes = map(before.txNotes, after.txNotes, current.txNotes),
        dismissedSuggestions = set(before.dismissedSuggestions, after.dismissedSuggestions, current.dismissedSuggestions),
    )

    private fun <T : Any, K> list(before: List<T>, after: List<T>, current: List<T>, key: (T) -> K): List<T> {
        if (before == after) return current
        val b = before.associateBy(key)
        val a = after.associateBy(key)
        val touched = (b.keys + a.keys).filter { b[it] != a[it] }.toSet()
        // Dokunulan kayıtları önceki hâline döndür; silinmişleri eski sırasına yakın yere geri koy
        val out = current.mapNotNull { item -> val k = key(item); if (k in touched) b[k] else item }.toMutableList()
        before.forEachIndexed { i, item ->
            val k = key(item)
            if (k in touched && out.none { key(it) == k }) out.add(i.coerceAtMost(out.size), item)
        }
        return out
    }

    private fun <K, V> map(before: Map<K, V>, after: Map<K, V>, current: Map<K, V>): Map<K, V> {
        if (before == after) return current
        val out = current.toMutableMap()
        (before.keys + after.keys).filter { before[it] != after[it] }.forEach { k ->
            val v = before[k]
            if (v == null) out.remove(k) else out[k] = v
        }
        return out
    }

    private fun <T> set(before: Set<T>, after: Set<T>, current: Set<T>): Set<T> =
        current - (after - before) + (before - after)
}
