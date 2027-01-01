package app.centsible.feature.planning

import app.centsible.core.model.*
import java.time.LocalDate

internal fun jarMonth() = LocalDate.now().let { YearMonth.of(it.year, it.monthValue) }

data class JarSource(val id: CategoryId?, val name: String, val available: Money) {
    val pot get() = id?.let { BudgetPot.Envelope(it) } ?: BudgetPot.ToBudget
}

data class JarReceipt(
    val source: JarSource,
    val amount: Money,
    val before: Money,
    val after: Money,
    val stamp: String?,
)

data class JarState(
    val budget: BudgetId,
    val goal: Goal,
    val month: YearMonth,
    val sources: List<JarSource> = emptyList(),
    val receipt: JarReceipt? = null,
    val notice: String? = null,
    val loading: Boolean = false,
    val error: String? = null,
    val yesterday: List<Money>? = null,
    val stamps: Set<String> = emptySet(),
)

internal fun BudgetMonth.jarSources(goal: Goal): List<JarSource> {
    if (budgetType != BudgetType.Envelope) return emptyList()
    val visible = expenseGroups.filterNot { it.hidden }.flatMap { group ->
        group.categories.filterNot { it.hidden }.map { it to group.name }
    }
    if (visible.none { it.first.id == goal.categoryId }) return emptyList()
    return listOf(JarSource(null, "To Budget", toBudget)) + visible.mapNotNull { (c, group) ->
        if (c.id == sharedJar?.categoryId || c.id == goal.categoryId || c.balance <= Money.Zero) null
        else JarSource(c.id, "$group · ${c.name}", c.balance)
    }
}

internal fun JarState.limit(source: JarSource) =
    minOf(source.available, goal.remaining).coerceAtLeast(Money.Zero)

internal fun Goal.nextMark(): Money {
    val targetCents = target.minor
    val next = (1..4).firstOrNull { (targetCents * it + 3) / 4 > balance.minor } ?: return Money.Zero
    return Money((targetCents * next + 3) / 4) - balance
}

internal fun Goal.celebration(before: Money): String? {
    val mark = (4 downTo 1).firstOrNull {
        val threshold = Money((target.minor * it + 3) / 4)
        before < threshold && balance >= threshold
    } ?: return null
    return if (mark == 4) "Fully funded!" else "${mark * 25}% funded!"
}

internal fun JarState.canUndo() = receipt != null && receipt.after == goal.balance &&
    receipt.after - receipt.before == receipt.amount

internal fun JarState.validMove(source: JarSource, amount: Money, undo: Boolean): Boolean =
    amount > Money.Zero && if (undo) {
        canUndo() && receipt?.source == source && receipt.amount == amount
    } else {
        source in sources && amount <= limit(source)
    }

internal fun roundUps(purchases: List<Money>) =
    Money(purchases.filter { it.isNegative }.sumOf { (100 + it.minor % 100) % 100 })
