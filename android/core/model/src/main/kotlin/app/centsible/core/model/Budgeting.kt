package app.centsible.core.model

data class SharedJar(val categoryId: CategoryId?, val entries: List<JarEntry> = emptyList())
data class JarEntry(val date: String, val amount: Money, val destination: String, val note: String)

data class JarCommand(
    val action: Action,
    val jarId: CategoryId? = null,
    val groupId: CategoryGroupId? = null,
    val categoryId: CategoryId? = null,
    val expectedBalance: Money? = null,
    val expectedOther: Money? = null,
    val amount: Money? = null,
    val note: String? = null,
) {
    enum class Action { Create, Deposit, Withdraw }
}

val BudgetMonth.jarCategory get() = expenseGroups.flatMap { it.categories }.find { it.id == sharedJar?.categoryId }

enum class BudgetType { Envelope, Tracking, Unknown }

/**
 * One envelope-budget month, as computed by Actual. The app never re-derives these
 * numbers; it only presents them. That is what keeps it correct across Actual updates.
 */
data class BudgetMonth(
    val month: YearMonth,
    val budgetType: BudgetType,
    val toBudget: Money,
    val incomeAvailable: Money,
    val lastMonthOverspent: Money,
    val forNextMonth: Money,
    val fromLastMonth: Money,
    val totalBudgeted: Money,
    val totalIncome: Money,
    val totalSpent: Money,
    val totalBalance: Money,
    val groups: List<BudgetGroup>,
    val sharedJar: SharedJar? = null,
) {
    val expenseGroups get() = groups.filter { !it.isIncome }
    val incomeGroups get() = groups.filter { it.isIncome }
}

data class BudgetGroup(
    val id: CategoryGroupId,
    val name: String,
    val isIncome: Boolean,
    val hidden: Boolean,
    val budgeted: Money,
    val spent: Money,
    val balance: Money,
    val received: Money,
    val categories: List<BudgetCategory>,
)

data class BudgetCategory(
    val id: CategoryId,
    val name: String,
    val hidden: Boolean,
    val budgeted: Money,
    val spent: Money,
    val balance: Money,
    val received: Money,
    val carryover: Boolean,
    /** Parent category (see [Category.parentId]). Amounts here are this category's own. */
    val parentId: CategoryId? = null,
) {
    /**
     * Share of the envelope used, for progress bars. In Actual, balance = budgeted +
     * rollover + spent (spent is negative), so what was available is balance - spent.
     * Display-only arithmetic on Actual's own numbers; no budget math is re-derived.
     */
    val progress: Float
        get() {
            val available = balance.minor - spent.minor
            if (available <= 0) return if (spent.isZero) 0f else 1f
            return ((-spent.minor).toFloat() / available).coerceIn(0f, 1f)
        }
    val isOverspent get() = balance.isNegative
}

/** Source or destination of a "move money" action. */
sealed interface BudgetPot {
    data object ToBudget : BudgetPot
    data class Envelope(val id: CategoryId) : BudgetPot
}

/**
 * The month without [hidden] categories (kept off the books): they leave their groups,
 * and their budgeted, spent and balance come off the group and month totals. For what
 * the app shows (the Home dial, spending summaries); Actual's own numbers are untouched.
 */
fun BudgetMonth.withoutCategories(hidden: Set<CategoryId>): BudgetMonth {
    if (hidden.isEmpty()) return this
    val gone = groups.flatMap { g -> g.categories.filter { it.id in hidden } }
    if (gone.isEmpty()) return this
    fun sum(f: (BudgetCategory) -> Money) = Money(gone.sumOf { f(it).minor })
    return copy(
        totalBudgeted = Money(totalBudgeted.minor - sum { it.budgeted }.minor),
        totalSpent = Money(totalSpent.minor - sum { it.spent }.minor),
        totalBalance = Money(totalBalance.minor - sum { it.balance }.minor),
        groups = groups.map { g ->
            val out = g.categories.filter { it.id in hidden }
            if (out.isEmpty()) g
            else g.copy(
                budgeted = Money(g.budgeted.minor - out.sumOf { it.budgeted.minor }),
                spent = Money(g.spent.minor - out.sumOf { it.spent.minor }),
                balance = Money(g.balance.minor - out.sumOf { it.balance.minor }),
                categories = g.categories - out.toSet(),
            )
        },
    )
}
