package app.centsible.feature.planning

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.centsible.core.designsystem.component.Loadable
import app.centsible.core.designsystem.theme.CentsibleTheme
import app.centsible.core.model.AccountId
import app.centsible.core.model.CategoryId
import app.centsible.core.model.Forecast
import app.centsible.core.model.ForecastDay
import app.centsible.core.model.ForecastEvent
import app.centsible.core.model.Goal
import app.centsible.core.model.Target
import app.centsible.core.model.Money
import app.centsible.core.model.YearMonth
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import java.time.LocalDate
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class PlanAheadScreenshotTest {
    @get:Rule val compose = createComposeRule()
    private val today = LocalDate.of(2026, 9, 27)

    private fun goal(id: String, name: String, kind: Goal.Kind, target: Long, balance: Long, month: String?, needed: Long?, avg: Long, projected: String?, status: Goal.Status) = Goal(
        CategoryId(id), name, "Savings", kind, Money(target), month?.let(::YearMonth), Money(balance), Money(avg),
        (balance.toFloat() / target).coerceIn(0f, 1f), Money((target - balance).coerceAtLeast(0)), needed?.let(::Money), Money(avg), projected?.let(::YearMonth), status,
    )

    private val goals = listOf(
        goal("c-emergency", "Emergency fund", Goal.Kind.Balance, 1_500_000, 940_000, null, null, 50_000, "2027-09", Goal.Status.OnTrack),
        goal("c-japan", "Japan trip", Goal.Kind.By, 600_000, 180_000, "2027-04", 52_500, 30_000, "2027-11", Goal.Status.Behind),
        goal("c-car", "New tires", Goal.Kind.By, 90_000, 90_000, "2026-11", 0, 15_000, "2026-09", Goal.Status.Reached),
        goal("c-couch", "Couch", Goal.Kind.Balance, 200_000, 20_000, null, null, 0, null, Goal.Status.Stalled),
    )
    private val categories = listOf(GoalCategory(CategoryId("c-gifts"), "Gifts", "Savings"))

    @Test fun jar_contribution_requires_confirmation() {
        val source = JarSource(null, "To Budget", Money(32000))
        val jar = JarState(app.centsible.core.model.BudgetId("test"), goals[1], YearMonth("2026-09"), listOf(source))
        var contribution: Money? = null
        compose.setContent {
            CentsibleTheme(darkTheme = false) {
                GoalsScreen(GoalsUiState(Loadable.Ready(goals), canEdit = true, jar = jar),
                    GoalsActions(fund = { from, amount, stamp, undo ->
                        check(from == source && stamp == null && !undo)
                        contribution = amount
                    }))
            }
        }
        compose.waitForIdle()
        captureScreenRoboImage("screenshots/jar.png")
        compose.onNodeWithText("$25").performClick()
        compose.runOnIdle { check(contribution == null) }
        compose.onNodeWithText("Set aside $25.00").performScrollTo().performClick()
        compose.runOnIdle { check(contribution == Money(2500)) }
    }

    @Test fun jar_envelope_prefills_without_spending() {
        val source = JarSource(null, "To Budget", Money(32000))
        val jar = JarState(app.centsible.core.model.BudgetId("test"), goals[1], YearMonth("2026-09"), listOf(source))
        var submission: String? = null
        compose.setContent {
            CentsibleTheme(darkTheme = false) {
                GoalsScreen(GoalsUiState(Loadable.Ready(goals), canEdit = true, jar = jar),
                    GoalsActions(fund = { _, amount, stamp, _ ->
                        check(amount == Money(100))
                        submission = stamp
                    }))
            }
        }
        compose.onNodeWithText("Savings challenges").performScrollTo().performClick()
        compose.onNodeWithText("100 envelopes · 0 filled").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Envelope 1").performScrollTo().performClick()
        compose.runOnIdle { check(submission == null) }
        compose.onNodeWithText("Set aside $1.00").performScrollTo().performClick()
        compose.runOnIdle { check(submission == "Envelope 1") }
    }

    @Test fun jar_undo_after_reaching_goal() {
        val source = JarSource(null, "To Budget", Money(1500))
        val goal = goals[2]
        val receipt = JarReceipt(source, Money(1500), goal.balance - Money(1500), goal.balance, null)
        val jar = JarState(app.centsible.core.model.BudgetId("test"), goal, YearMonth("2026-09"), receipt = receipt)
        var undone = false
        compose.setContent {
            CentsibleTheme(darkTheme = true) {
                GoalsScreen(GoalsUiState(Loadable.Ready(goals), canEdit = true, jar = jar),
                    GoalsActions(fund = { from, amount, _, undo ->
                        undone = undo && from == source && amount == receipt.amount
                    }))
            }
        }
        compose.onNodeWithText("Undo").performScrollTo().performClick()
        compose.runOnIdle { check(undone) }
    }

    @Test fun jar_view_only() {
        val jar = JarState(app.centsible.core.model.BudgetId("test"), goals[0], YearMonth("2026-09"))
        compose.setContent {
            CentsibleTheme(darkTheme = true) {
                GoalsScreen(GoalsUiState(Loadable.Ready(goals), jar = jar), GoalsActions())
            }
        }
        compose.onNodeWithText("View only").assertExists()
        compose.onNodeWithText("Set aside").assertDoesNotExist()
        compose.onNodeWithText("Edit").assertDoesNotExist()
    }

    @Test fun goals_list() {
        compose.setContent { CentsibleTheme(darkTheme = false) { GoalsScreen(GoalsUiState(Loadable.Ready(goals), categories, canEdit = true), GoalsActions()) } }
        compose.onRoot().captureRoboImage("screenshots/goals.png")
        app.centsible.core.uitesting.A11y.assertOk(compose)
    }

    @Test fun goals_dark() {
        compose.setContent { CentsibleTheme(darkTheme = true) { GoalsScreen(GoalsUiState(Loadable.Ready(goals), categories, canEdit = true), GoalsActions()) } }
        compose.onRoot().captureRoboImage("screenshots/goals_dark.png")
        app.centsible.core.uitesting.A11y.assertOk(compose)
    }

    @Test fun goals_empty() {
        compose.setContent { CentsibleTheme(darkTheme = false) { GoalsScreen(GoalsUiState(Loadable.Ready(emptyList()), categories, canEdit = true), GoalsActions()) } }
        compose.onRoot().captureRoboImage("screenshots/goals_empty.png")
        app.centsible.core.uitesting.A11y.assertOk(compose)
    }

    @Test fun goals_editor() {
        val g = goals[0]
        compose.setContent {
            CentsibleTheme(darkTheme = false) {
                GoalsScreen(GoalsUiState(Loadable.Ready(goals), categories, canEdit = true, editor = GoalEditor(g, GoalCategory(g.categoryId, g.name, g.groupName))), GoalsActions())
            }
        }
        compose.waitForIdle()
        captureScreenRoboImage("screenshots/goals_editor.png")
        app.centsible.core.uitesting.A11y.assertOk(compose)
    }

    private fun target(id: String, kind: Target.Kind, name: String, current: Long, goal: Long, status: Target.Status, pace: Float, history: List<Pair<Int, Int>> = emptyList(), percent: Double? = null, month: String? = null) = Target(
        id = id, kind = kind, name = name, accountId = null, categoryId = null, amount = Money(goal), percentOfIncome = percent,
        targetMonth = month?.let(::YearMonth), current = Money(current), goal = Money(goal), progress = (current.toFloat() / goal).coerceIn(0f, 1f),
        status = status, remaining = Money((goal - current).coerceAtLeast(0)), monthlyNeeded = if (kind == Target.Kind.Account) Money(40000) else null,
        avgChange = Money(52000), projectedMonth = YearMonth("2027-04"), income = Money(820000), pace = pace,
        monthsKept = history.count { (v, g) -> if (kind == Target.Kind.SpendUnder) v <= g else v >= g },
        missing = false,
        history = history.mapIndexed { i, (v, g) -> Target.Month(YearMonth("2026-0${4 + i}"), Money(v.toLong()), Money(g.toLong())) },
    )

    private val targets = listOf(
        target("t1", Target.Kind.Account, "High-Yield Savings", 1_240_000, 2_000_000, Target.Status.OnTrack, 1f, month = "2027-06"),
        target("t2", Target.Kind.SpendUnder, "Eating out", 14357, 20000, Target.Status.Behind, 0.55f, listOf(18000 to 20000, 23100 to 20000, 19500 to 20000, 16000 to 20000, 21000 to 20000, 14357 to 20000)),
        target("t3", Target.Kind.SpendAtLeast, "Giving", 82000, 123000, Target.Status.OnTrack, 0.55f, listOf(120000 to 118000, 125000 to 123000, 90000 to 121000, 82000 to 123000), percent = 15.0),
    )

    @Test fun goals_with_targets() {
        compose.setContent { CentsibleTheme(darkTheme = false) { GoalsScreen(GoalsUiState(Loadable.Ready(goals.take(1)), categories, canEdit = true, targets = targets), GoalsActions()) } }
        compose.onRoot().captureRoboImage("screenshots/goals_targets.png")
        app.centsible.core.uitesting.A11y.assertOk(compose)
    }

    @Test fun goals_kind_chooser() {
        compose.setContent { CentsibleTheme(darkTheme = false) { GoalsScreen(GoalsUiState(Loadable.Ready(goals), categories, canEdit = true, choosing = true), GoalsActions()) } }
        compose.waitForIdle()
        captureScreenRoboImage("screenshots/goals_kind_chooser.png")
    }

    // A checking account: paid on the 1st and 15th, rent on the 1st, a few bills, everyday spending in between.
    private val forecast: Forecast = run {
        val events = mutableListOf<ForecastEvent>()
        fun add(date: LocalDate, name: String, amount: Long, overdue: Boolean = false) =
            events.add(ForecastEvent(date.toString(), name, name, "Joint Checking", Money(amount), false, overdue))
        add(today.minusDays(2).let { today }, "Internet", -6_500, overdue = true)
        var d = today
        while (d <= today.plusDays(90)) {
            if (d.dayOfMonth == 1) { add(d, "Paycheck", 310_000); add(d, "Rent", -185_000) }
            if (d.dayOfMonth == 15) add(d, "Paycheck", 310_000)
            if (d.dayOfMonth == 5) add(d, "Car loan", -42_000)
            if (d.dayOfMonth == 20) add(d, "Phone", -8_500)
            if (d.dayOfMonth == 28) add(d, "Streaming", -1_599)
            d = d.plusDays(1)
        }
        val typical = -14_000L
        var balance = 212_000L
        val days = (0..90).map { i ->
            val date = today.plusDays(i.toLong()).toString()
            val scheduled = events.filter { it.date == date }.sumOf { it.amount.minor }
            balance += scheduled + if (i == 0) 0 else typical
            ForecastDay(date, Money(balance), Money(scheduled), Money(if (i == 0) 0 else typical))
        }
        val low = days.minBy { it.balance.minor }
        val paid = listOf(1 to "Rent", 5 to "Car loan", 20 to "Phone").map { (day, name) ->
            app.centsible.core.model.PaidBill(today.withDayOfMonth(day).toString(), name, name, Money(-10_000))
        }
        Forecast(today.toString(), today.plusDays(90).toString(), listOf(AccountId("a")), Money(212_000), Money(typical), events, days, low, paid)
    }

    @Test fun forecast() {
        compose.setContent { CentsibleTheme(darkTheme = false) { ForecastScreen(ForecastUiState(today = today, data = Loadable.Ready(forecast)), ForecastActions()) } }
        compose.onRoot().captureRoboImage("screenshots/forecast.png")
        app.centsible.core.uitesting.A11y.assertOk(compose)
    }

    @Test fun forecast_dark_selected() {
        compose.setContent { CentsibleTheme(darkTheme = true) { ForecastScreen(ForecastUiState(today = today, data = Loadable.Ready(forecast), selectedIndex = 34), ForecastActions()) } }
        compose.onRoot().captureRoboImage("screenshots/forecast_dark.png")
        app.centsible.core.uitesting.A11y.assertOk(compose)
    }

    @Config(qualifiers = "w411dp-h1100dp-xxhdpi")
    @Test fun bill_calendar() {
        compose.setContent {
            CentsibleTheme(darkTheme = false) {
                BillCalendarScreen(ForecastUiState(today = today, data = Loadable.Ready(forecast), calendarMonth = YearMonth("2026-10")), CalendarActions())
            }
        }
        compose.onRoot().captureRoboImage("screenshots/bill_calendar.png")
        app.centsible.core.uitesting.A11y.assertOk(compose)
    }

    @Config(qualifiers = "w411dp-h1100dp-xxhdpi")
    @Test fun bill_calendar_day() {
        compose.setContent {
            CentsibleTheme(darkTheme = false) {
                BillCalendarScreen(ForecastUiState(today = today, data = Loadable.Ready(forecast), calendarMonth = YearMonth("2026-10"), selectedDate = "2026-10-01"), CalendarActions())
            }
        }
        compose.onRoot().captureRoboImage("screenshots/bill_calendar_day.png")
        app.centsible.core.uitesting.A11y.assertOk(compose)
    }

    @Config(qualifiers = "w411dp-h1100dp-xxhdpi")
    @Test fun bill_calendar_this_month() {
        compose.setContent {
            CentsibleTheme(darkTheme = false) {
                BillCalendarScreen(ForecastUiState(today = today, data = Loadable.Ready(forecast), calendarMonth = YearMonth("2026-09")), CalendarActions())
            }
        }
        compose.onRoot().captureRoboImage("screenshots/bill_calendar_this_month.png")
        app.centsible.core.uitesting.A11y.assertOk(compose)
    }
}
