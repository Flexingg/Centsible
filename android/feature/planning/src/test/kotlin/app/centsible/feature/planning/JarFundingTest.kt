package app.centsible.feature.planning

import app.centsible.core.model.*
import org.junit.Assert.*
import org.junit.Test

class JarFundingTest {
    private val goal = Goal(CategoryId("trip"), "Trip", "Saving", Goal.Kind.Balance, Money(10001),
        null, Money(7200), Money(200), .72f, Money(2801), null, Money.Zero, null, Goal.Status.Stalled)
    private val source = JarSource(null, "To Budget", Money(4000))
    private val jar = JarState(BudgetId("a"), goal, YearMonth("2026-10"), listOf(source))

    @Test fun limits_by_available_and_remaining() {
        assertTrue(jar.validMove(source, Money(2801), false))
        assertFalse(jar.validMove(source, Money(2802), false))
        assertFalse(jar.validMove(source, Money.Zero, false))
        assertFalse(jar.validMove(source, Money(-5), false))
        assertFalse(jar.validMove(source.copy(name = "other"), Money(1), false))
        assertEquals(Money.Zero, jar.limit(source.copy(available = Money(-1))))
        assertEquals(Money(40), jar.limit(source.copy(available = Money(40))))
    }

    @Test fun undo_only_reverses_exact_receipt_at_unchanged_balance() {
        val paid = jar.copy(receipt = JarReceipt(source, Money(500), Money(6700), goal.balance, null))
        assertTrue(paid.validMove(source, Money(500), true))
        assertFalse(paid.validMove(source, Money(499), true))
        assertFalse(paid.validMove(source.copy(id = CategoryId("other")), Money(500), true))
        assertFalse(paid.copy(goal = goal.copy(balance = Money(7000))).canUndo())
        assertFalse(jar.canUndo())
    }

    @Test fun fractional_cent_thresholds_round_up_and_celebrate_once() {
        assertEquals(Money(301), goal.nextMark())
        assertNull(goal.copy(balance = Money(7500)).celebration(goal.balance))
        assertEquals("75% funded!", goal.copy(balance = Money(7501)).celebration(goal.balance))
        assertNull(goal.copy(balance = Money(7600)).celebration(Money(7501)))
        assertEquals("Fully funded!", goal.copy(balance = goal.target).celebration(Money.Zero))
    }

    @Test fun round_ups_ignore_income_and_whole_units() {
        assertEquals(Money(101), roundUps(listOf(Money(-398), Money(-501), Money(400), Money(-600))))
    }

    @Test fun sources_exclude_hidden_income_self_and_empty_envelopes() {
        val zero = Money.Zero
        val c = BudgetCategory(goal.categoryId, "Trip", false, zero, zero, goal.balance, zero, false)
        val group = BudgetGroup(CategoryGroupId("g"), "Group", false, false, zero, zero, zero, zero,
            listOf(c, c.copy(id = CategoryId("ok"), name = "Dining"), c.copy(id = CategoryId("hidden"), hidden = true),
                c.copy(id = CategoryId("empty"), balance = zero)))
        val month = BudgetMonth(jar.month, BudgetType.Envelope, Money(4000), zero, zero, zero, zero, zero,
            zero, zero, zero, listOf(group, group.copy(isIncome = true), group.copy(hidden = true)))
        assertEquals(listOf(null, CategoryId("ok")), month.jarSources(goal).map { it.id })
        assertTrue(month.copy(budgetType = BudgetType.Tracking).jarSources(goal).isEmpty())
        assertTrue(month.copy(groups = emptyList()).jarSources(goal).isEmpty())
    }
}
