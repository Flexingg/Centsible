package app.centsible.feature.budget

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import app.centsible.core.designsystem.component.Loadable
import app.centsible.core.designsystem.theme.CentsibleTheme
import app.centsible.core.model.*
import app.centsible.core.testing.SampleHousehold
import com.github.takahirom.roborazzi.captureScreenRoboImage
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class SharedJarTest {
    @get:Rule val compose = createComposeRule()
    private val jarId = CategoryId("c-jar")
    private val jar = BudgetCategory(jarId, "Savings Jar", false, Money(12640), Money.Zero, Money(12640), Money.Zero, false)
    private val month = SampleHousehold.budgetMonth.let { sample ->
        sample.copy(toBudget = Money(8850), sharedJar = SharedJar(jarId),
            groups = sample.groups.map { if (it.id.raw == "g-goals") it.copy(categories = it.categories + jar) else it })
    }
    private val commands = mutableListOf<JarCommand>()

    private fun render(data: BudgetMonth = month, target: CategoryId? = null, write: Boolean = true, withdrawal: Boolean = false) {
        compose.setContent {
            CentsibleTheme(darkTheme = target != null) {
                SharedJarSheet(data, BudgetUiState(month = data.month, data = Loadable.Ready(data), canEdit = write,
                    canMoveMoney = write), target, { commands.add(it) }, {}, startWithdrawal = withdrawal)
            }
        }
    }

    @Test fun widget_withdrawal_needs_amount_category_and_confirmation() {
        render(withdrawal = true)
        compose.onNodeWithText("Choose a category", substring = true).assertExists()
        compose.onNodeWithText("Review withdrawal").assertIsNotEnabled()
        assertTrue(commands.isEmpty())
    }

    @Test fun skipped_coffee_requires_a_separate_confirmation() {
        render()
        compose.onAllNodes(hasSetTextAction())[0].performTextInput("6.25")
        compose.onAllNodes(hasSetTextAction())[1].performTextInput("Skipped Starbucks")
        compose.onNodeWithText("Review deposit").performScrollTo().performClick()
        compose.onNodeWithText("Cancel").performClick()
        compose.runOnIdle { assertTrue(commands.isEmpty()) }
        compose.onNodeWithText("Review deposit").performScrollTo().performClick()
        compose.onNodeWithText("Confirm deposit").performClick()
        compose.runOnIdle {
            assertEquals(JarCommand(JarCommand.Action.Deposit, jarId, amount = Money(625), expectedBalance = jar.balance,
                expectedOther = month.toBudget, note = "Skipped Starbucks"), commands.single())
        }
    }

    @Test fun budget_opens_shared_jar() {
        compose.setContent {
            CentsibleTheme(darkTheme = false) {
                BudgetScreen(BudgetUiState(month = month.month, data = Loadable.Ready(month), canEdit = true, canMoveMoney = true),
                    {}, {}, {}, {}, { _, _ -> }, { _, _, _ -> }, { _, _ -> }, {})
            }
        }
        compose.waitForIdle()
        captureScreenRoboImage("screenshots/shared_jar_budget.png")
        compose.onNodeWithText("Save or fund a category").performClick()
        compose.onNodeWithText("Review deposit").assertExists()
    }

    @Test fun deposit_screen() {
        render()
        compose.waitForIdle()
        captureScreenRoboImage("screenshots/shared_jar.png")
    }

    @Test fun overspending_prefills_only_and_requires_confirmation() {
        render(target = CategoryId("c-dining"))
        compose.waitForIdle()
        captureScreenRoboImage("screenshots/shared_jar_withdraw.png")
        compose.onNodeWithText("Review withdrawal").performScrollTo().performClick()
        compose.runOnIdle { assertTrue(commands.isEmpty()) }
        compose.onNodeWithText("Confirm withdrawal").performClick()
        compose.runOnIdle {
            assertEquals(JarCommand(JarCommand.Action.Withdraw, jarId, categoryId = CategoryId("c-dining"),
                amount = Money(1380), expectedBalance = jar.balance, expectedOther = Money(-1380)), commands.single())
        }
    }

    @Test fun cannot_overdraw_or_spend_without_a_destination() {
        render()
        compose.onAllNodes(hasSetTextAction())[0].performTextInput("88.51")
        compose.onNodeWithText("Review deposit").assertIsNotEnabled()
        compose.onNodeWithText("Use money").performClick()
        compose.onNodeWithText("Max").performClick()
        compose.onNodeWithText("Review withdrawal").assertIsNotEnabled()
        compose.onNodeWithText("Choose a category", substring = true).performClick()
        compose.onNodeWithText("Entertainment", substring = true).performScrollTo().performClick()
        compose.onNodeWithText("Review withdrawal").assertIsEnabled()
        compose.onAllNodes(hasSetTextAction())[0].performTextReplacement("126.41")
        compose.onNodeWithText("Review withdrawal").assertIsNotEnabled()
    }

    @Test fun viewer_cannot_move_money() {
        render(write = false)
        compose.onNodeWithText("View only").assertExists()
        compose.onNodeWithText("Save money").assertDoesNotExist()
        compose.onNodeWithText("Use money").assertDoesNotExist()
    }

    @Test fun setup_does_not_deposit() {
        render(month.copy(sharedJar = SharedJar(null)))
        compose.onNodeWithText("Choose a group", substring = true).performClick()
        compose.onNodeWithText("Lifestyle").performClick()
        compose.onNodeWithText("Set up jar").performClick()
        compose.runOnIdle { assertTrue(commands.isEmpty()) }
        compose.onNodeWithText("Create jar").performClick()
        compose.runOnIdle {
            assertEquals(JarCommand(JarCommand.Action.Create, groupId = CategoryGroupId("g-life")), commands.single())
        }
    }
}
