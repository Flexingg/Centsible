package app.centsible.glance

import app.centsible.core.domain.Glanceable
import app.centsible.core.model.Money
import java.util.Currency
import java.util.Locale
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class LauncherDataTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val usd = Currency.getInstance("USD")

    private val data = Glanceable(
        budgetName = "Household", month = "November", envelope = true,
        toBudget = Money(42_000), spent = Money(180_050), budgeted = Money(300_000), reviewCount = 4,
        bills = listOf(Glanceable.Bill("Rent", Money(150_000), "2026-12-01", "due in 3 days")),
        updatedAt = 1_763_650_000_000,
        categories = listOf(
            Glanceable.CategorySlice("Groceries", Money(52_000), Money(60_000), "c1", Money(8_000)),
            Glanceable.CategorySlice("Dining Out", Money(31_000), Money(20_000), "c2", Money(-11_000)),
            Glanceable.CategorySlice("Fun", Money(9_000), Money(5_000), null, Money(-4_000)),
        ),
        leftInBudget = Money(120_000),
        months = listOf(Glanceable.MonthFlow("2026-11", Money(500_000), Money(180_050))),
        netWorth = listOf(Glanceable.NetWorthPoint("2026-10", Money(9_000_000)), Glanceable.NetWorthPoint("2026-11", Money(9_250_000))),
        currency = "USD",
    )

    @Test fun `the summary has the budget's figures in currency units`() {
        val j = LauncherSummary.json(data, usd, Locale.US)
        assertEquals(1, j.getInt("v"))
        assertEquals("USD", j.getString("currency"))
        assertEquals("$", j.getString("symbol"))
        assertEquals("Household", j.getString("budget"))
        assertEquals(420.0, j.getDouble("toBudget"), 0.0)
        assertEquals(1800.5, j.getDouble("spent"), 0.0)
        assertEquals(3000.0, j.getDouble("budgeted"), 0.0)
        assertEquals(1200.0, j.getDouble("leftInBudget"), 0.0)
        assertEquals(4, j.getInt("reviewCount"))
        assertEquals(92500.0, j.getDouble("netWorth"), 0.0)
        assertEquals(2, j.getJSONArray("netWorthHistory").length())
        assertEquals("Rent", j.getJSONArray("bills").getJSONObject(0).getString("title"))
        assertTrue(j.isNull("spentToday"))
        assertTrue(j.isNull("pace"))
        assertEquals("centsible://open/review", j.getJSONObject("links").getString("review"))
    }

    @Test fun `overspent categories come most overspent first, with links where they have an id`() {
        val over = LauncherSummary.json(data, usd, Locale.US).getJSONArray("overspent")
        assertEquals(2, over.length())
        assertEquals("Dining Out", over.getJSONObject(0).getString("name"))
        assertEquals(-110.0, over.getJSONObject(0).getDouble("balance"), 0.0)
        assertEquals("centsible://open/category/c2?name=Dining%20Out", over.getJSONObject(0).getString("link"))
        assertTrue(over.getJSONObject(1).isNull("link"))
    }

    @Test fun `with no budget yet it says only that`() {
        val j = LauncherSummary.json(null, usd, Locale.US)
        assertTrue(j.isNull("budget"))
        assertFalse(j.has("spent"))
    }

    @Test fun `no launcher may read until allowed, and one that asked is listed`() = runBlocking {
        val access = PrefsLauncherAccess(context)
        assertFalse(access.allowed("dev.omalauncher"))
        assertEquals(emptyList<Any>(), access.apps.first())
        access.asked("dev.omalauncher")
        assertEquals(listOf(false), access.apps.first().map { it.allowed })
        access.setAllowed("dev.omalauncher", true)
        assertTrue(access.allowed("dev.omalauncher"))
        assertEquals("dev.omalauncher", access.apps.first().single().pkg)
        access.setAllowed("dev.omalauncher", false)
        assertFalse(access.allowed("dev.omalauncher"))
        // Turned off, it stays listed, to turn on again.
        assertEquals(1, access.apps.first().size)
    }

    @Test fun `the currency is kept with the widgets' copy, and older copies have none`() = runBlocking {
        val store = PrefsGlanceableStore(context)
        store.write(data)
        assertEquals("USD", store.read()!!.currency)
        store.write(data.copy(currency = null))
        assertEquals(null, store.read()!!.currency)
    }
}
