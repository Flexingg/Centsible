package app.centsible.feature.dashboard

import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.AccountBalance
import androidx.compose.material.icons.rounded.PieChart
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import app.centsible.core.designsystem.component.Loadable
import app.centsible.core.designsystem.theme.CentsibleTheme
import app.centsible.core.testing.SampleHousehold
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import app.centsible.core.extensions.DashboardContext
import app.centsible.core.model.Member
import app.centsible.core.model.MemberId
import app.centsible.core.model.Role
import app.centsible.core.testing.FakeBudgetEngine
import java.time.LocalTime
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import org.junit.Rule
import org.junit.Test
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import app.centsible.core.model.spendingDrillTree
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class DashboardScreenshotTest {
    @get:Rule val compose = createComposeRule()

    @Test fun jarCards() {
        val month = SampleHousehold.budgetMonth
        val jar = month.expenseGroups.flatMap { it.categories }.first { it.balance.minor > 0 }
        val history = listOf(
            app.centsible.core.model.JarEntry("2026-11-18T12:00:00Z", app.centsible.core.model.Money(-2000), "Fun money", ""),
            app.centsible.core.model.JarEntry("2026-11-17T12:00:00Z", app.centsible.core.model.Money(625), "", "Skipped coffee"),
            app.centsible.core.model.JarEntry("2026-11-16T12:00:00Z", app.centsible.core.model.Money(1500), "", "Packed lunch"),
            app.centsible.core.model.JarEntry("2026-11-15T12:00:00Z", app.centsible.core.model.Money(2500), "", "First deposit"),
        )
        val opened = mutableListOf<app.centsible.core.extensions.Destination>()
        val home = context.copy(month = month.copy(sharedJar = app.centsible.core.model.SharedJar(jar.id, history)), navigate = { opened.add(it) })
        compose.setContent {
            CentsibleTheme(darkTheme = false) {
                androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.padding(16.dp)) {
                    JarWidget().Content(home)
                    androidx.compose.foundation.layout.Spacer(androidx.compose.ui.Modifier.padding(6.dp))
                    JarActivityWidget().Content(home)
                }
            }
        }
        compose.onRoot().captureRoboImage("screenshots/jar_cards.png")
        compose.onNodeWithText("First deposit").assertDoesNotExist()
        compose.onNodeWithText("View all").performClick()
        compose.onNodeWithText("First deposit").assertExists()
        compose.onNodeWithText("Show less").performClick()
        compose.onNodeWithText("Save money").performClick()
        compose.onNodeWithText("Use money").performClick()
        org.junit.Assert.assertEquals(listOf(app.centsible.core.extensions.Destination.SharedJar, app.centsible.core.extensions.Destination.UseJar), opened)
    }

    private val context = DashboardContext(
        budget = SampleHousehold.budget.id,
        member = Member(MemberId("m"), "Jo", Role.Owner, false, emptyList()),
        capabilities = FakeBudgetEngine().capabilities,
        month = SampleHousehold.budgetMonth.copy(sharedJar = app.centsible.core.model.SharedJar(null)),
        accounts = SampleHousehold.accounts,
        recentTransactions = SampleHousehold.transactions,
        categoryNames = SampleHousehold.budgetMonth.groups.flatMap { it.categories }.associate { it.id.raw to it.name },
        navigate = {},
        today = java.time.LocalDate.of(SampleHousehold.budgetMonth.month.year, SampleHousehold.budgetMonth.month.month, 18),
        reviewCount = 7,
        reviewPreview = SampleHousehold.transactions.take(3),
    )

    @Test fun dashboard_light() {
        compose.setContent {
            CentsibleTheme(darkTheme = false) {
                DashboardScreen(
                    DashboardUiState("Jo", Loadable.Ready(context), listOf(ReviewWidget(), BudgetDialWidget(), NetWorthWidget(), BudgetSummaryWidget(), RecentTransactionsWidget())),
                    onNavigate = {}, onRetry = {}, now = LocalTime.of(9, 0),
                )
            }
        }
        compose.onRoot().captureRoboImage("screenshots/dashboard_light.png")
        app.centsible.core.uitesting.A11y.assertOk(compose)
    }

    /** A 10" tablet in landscape: navigation rail, content kept to a readable width. */
    @Test
    @Config(sdk = [35], qualifiers = "w1280dp-h800dp-xhdpi")
    fun dashboard_tablet() {
        compose.setContent {
            CentsibleTheme(darkTheme = false) {
                app.centsible.core.designsystem.component.AdaptiveNavScaffold(
                    tabs = listOf(
                        app.centsible.core.designsystem.component.NavTab("home", "Home", androidx.compose.material.icons.Icons.Rounded.Home),
                        app.centsible.core.designsystem.component.NavTab("accounts", "Accounts", androidx.compose.material.icons.Icons.Rounded.AccountBalance),
                        app.centsible.core.designsystem.component.NavTab("transactions", "Transactions", androidx.compose.material.icons.Icons.AutoMirrored.Rounded.ReceiptLong),
                        app.centsible.core.designsystem.component.NavTab("budget", "Budget", androidx.compose.material.icons.Icons.Rounded.PieChart),
                        app.centsible.core.designsystem.component.NavTab("more", "More", androidx.compose.material.icons.Icons.Rounded.Menu),
                    ),
                    selected = "home",
                    onSelect = {},
                    addButton = {
                        androidx.compose.material3.FloatingActionButton(onClick = {}) {
                            androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Rounded.Add, contentDescription = "Add transaction")
                        }
                    },
                ) {
                    DashboardScreen(
                        DashboardUiState("Jo", Loadable.Ready(context), listOf(ReviewWidget(), BudgetDialWidget(), NetWorthWidget(), BudgetSummaryWidget(), RecentTransactionsWidget())),
                        onNavigate = {}, onRetry = {}, now = LocalTime.of(9, 0),
                    )
                }
            }
        }
        compose.onRoot().captureRoboImage("screenshots/dashboard_tablet.png")
        app.centsible.core.uitesting.A11y.assertOk(compose)
    }

    @Test fun budget_dial_dark() {
        compose.setContent {
            CentsibleTheme(darkTheme = true) {
                androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.padding(16.dp)) { BudgetDialWidget().Content(context) }
            }
        }
        compose.onRoot().captureRoboImage("screenshots/budget_dial_dark.png")
        app.centsible.core.uitesting.A11y.assertOk(compose)
    }

    /** Tapping Food zooms the dial into Food's categories, then Groceries into its sub-categories. */
    @Test fun budget_dial_zoomed() {
        compose.setContent {
            CentsibleTheme(darkTheme = false) {
                androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.padding(16.dp)) { BudgetDialWidget().Content(context) }
            }
        }
        compose.onNodeWithText("Food").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Groceries").assertExists()
        compose.onRoot().captureRoboImage("screenshots/budget_dial_zoomed.png")
        compose.onNodeWithText("Groceries").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Costco").assertExists()
        compose.onNodeWithText("Groceries (general)").assertExists()
        compose.onNodeWithContentDescription("Zoom out").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Dining Out").assertExists()
        app.centsible.core.uitesting.A11y.assertOk(compose)
    }

    @Test fun `the dial measures a zoomed-in group against its own budget`() {
        val month = SampleHousehold.budgetMonth
        val roots = month.spendingDrillTree()
        val food = roots.first { it.name == "Food" }
        val dial = BudgetDial.of(month, java.time.LocalDate.of(2026, 9, 15), listOf(food), roots)
        org.junit.Assert.assertEquals("Food", dial.title)
        org.junit.Assert.assertEquals(food.amount, dial.spent.minor)
        org.junit.Assert.assertEquals(126_000L, dial.budgeted.minor) // 90,000 + 30,000 + 6,000 across the branch
        org.junit.Assert.assertEquals(listOf("Groceries", "Dining Out", "Coffee"), dial.slices.map { it.name })
        org.junit.Assert.assertTrue(dial.slices.first().node!!.canDrill)
        org.junit.Assert.assertEquals(listOf(food), BudgetDial.resolve(roots, listOf(food)))
    }

    @Test fun dashboard_arranging() {
        val list = listOf(ReviewWidget() to true, BudgetDialWidget() to true, NetWorthWidget() to false, BudgetSummaryWidget() to true, RecentTransactionsWidget() to true)
        compose.setContent {
            CentsibleTheme(darkTheme = false) {
                DashboardScreen(DashboardUiState("Jo", Loadable.Ready(context), emptyList(), arranging = list), onNavigate = {}, onRetry = {}, now = LocalTime.of(9, 0))
            }
        }
        compose.onRoot().captureRoboImage("screenshots/dashboard_arranging.png")
        app.centsible.core.uitesting.A11y.assertOk(compose)
    }

    /** The household chose colors and emoji: the dial and avatars follow them. */
    @Test fun budget_dial_custom_colors() {
        val groups = SampleHousehold.budgetMonth.expenseGroups
        val home = groups.first { it.name == "Home" }
        val food = groups.first { it.name == "Food" }
        val look = app.centsible.core.designsystem.component.CategoryLook.of(
            mapOf(
                home.id.raw to app.centsible.core.model.Appearance(0xFFB79CE8),
                food.id.raw to app.centsible.core.model.Appearance(0xFFEFA3C1),
                food.categories.first().id.raw to app.centsible.core.model.Appearance(0xFFEFA3C1, "🥑"),
            ),
            groups.flatMap { g -> listOf(g.id.raw to g.name) + g.categories.map { it.id.raw to it.name } }.toMap(),
        )
        compose.setContent {
            androidx.compose.runtime.CompositionLocalProvider(app.centsible.core.designsystem.component.LocalCategoryLook provides look) {
                CentsibleTheme(darkTheme = false) {
                    androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.padding(16.dp)) {
                        BudgetDialWidget().Content(context)
                        androidx.compose.foundation.layout.Spacer(androidx.compose.ui.Modifier.padding(6.dp))
                        BudgetSummaryWidget().Content(context)
                    }
                }
            }
        }
        compose.onRoot().captureRoboImage("screenshots/budget_dial_custom_colors.png")
        app.centsible.core.uitesting.A11y.assertOk(compose)
    }
}
