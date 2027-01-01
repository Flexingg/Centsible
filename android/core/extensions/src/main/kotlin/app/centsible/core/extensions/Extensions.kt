package app.centsible.core.extensions

import androidx.compose.runtime.Composable
import app.centsible.core.model.Account
import app.centsible.core.model.BudgetId
import app.centsible.core.model.BudgetMonth
import app.centsible.core.model.Capabilities
import app.centsible.core.model.Feature
import app.centsible.core.model.Member
import app.centsible.core.model.Transaction
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.Multibinds

/**
 * Extension points. Core screens and add-on features plug in the same way, via Hilt
 * multibindings, so adding a feature never means editing a core screen:
 *
 *     @Module @InstallIn(SingletonComponent::class)
 *     abstract class MyWidgetModule {
 *         @Binds @IntoSet abstract fun widget(w: MyWidget): DashboardWidget
 *     }
 */
interface DashboardWidget {
    /** Stable id, also used to remember a person's widget order later. */
    val id: String

    /** Lower sorts first. Core widgets use multiples of 100. */
    val order: Int

    /** What it's called when arranging Home. */
    val title: String get() = id

    /** Some widgets only show up when there's something to say (updates, the inbox); they can't be hidden. */
    val alwaysAvailable: Boolean get() = false

    /** Hidden unless the bridge reports all of these. */
    val requires: Set<Feature> get() = emptySet()

    @Composable
    fun Content(context: DashboardContext)
}

/** Data the dashboard already loaded; widgets needing more can load their own. */
data class DashboardContext(
    val budget: BudgetId,
    val member: Member?,
    val capabilities: Capabilities,
    val month: BudgetMonth?,
    val accounts: List<Account>,
    val recentTransactions: List<Transaction>,
    val categoryNames: Map<String, String>,
    val navigate: (Destination) -> Unit,
    /** Today, for anything paced through the month (injectable for tests). */
    val today: java.time.LocalDate = java.time.LocalDate.now(),
    /** How many transactions wait in this person's review inbox (null: the bridge doesn't know). */
    val reviewCount: Int? = null,
    /** The first few waiting, for the card's preview. */
    val reviewPreview: List<Transaction> = emptyList(),
)

/** Places a widget (or any screen) may send the person. */
sealed interface Destination {
    data object Accounts : Destination
    data object Transactions : Destination
    data object Budget : Destination
    data object SharedJar : Destination
    data object UseJar : Destination
    data object Settings : Destination
    data object Recurring : Destination
    data object Reports : Destination
    data object NetWorth : Destination
    data object Trends : Destination
    /** Reports' Money flow tab: the Sankey of where this month's money went. */
    data object MoneyFlow : Destination
    data object YearInReview : Destination
    data object Server : Destination
    /** This person's review inbox. */
    data object Review : Destination
    /**
     * Transactions narrowed to what was tapped: a category or group in a month, a merchant.
     * Dates are yyyy-MM-dd, inclusive.
     */
    data class TransactionsFor(
        val title: String,
        val categoryId: app.centsible.core.model.CategoryId? = null,
        val groupId: app.centsible.core.model.CategoryGroupId? = null,
        val payeeId: app.centsible.core.model.PayeeId? = null,
        val since: String? = null,
        val until: String? = null,
        /** With [categoryId]: only that category, not its sub-categories (a parent's "general" slice). */
        val ownOnly: Boolean = false,
    ) : Destination {
        companion object {
            /** A calendar month, e.g. "Food · September". */
            fun month(
                title: String,
                month: app.centsible.core.model.YearMonth,
                categoryId: app.centsible.core.model.CategoryId? = null,
                groupId: app.centsible.core.model.CategoryGroupId? = null,
                ownOnly: Boolean = false,
            ): TransactionsFor {
                val first = java.time.LocalDate.of(month.year, month.month, 1)
                return TransactionsFor(title, categoryId, groupId, since = first.toString(), until = first.plusMonths(1).minusDays(1).toString(), ownOnly = ownOnly)
            }
        }
    }
    data class Account(val id: app.centsible.core.model.AccountId) : Destination
    /** Opens the editor; a null id starts a new transaction. */
    data class Transaction(val id: app.centsible.core.model.TransactionId?, val account: app.centsible.core.model.AccountId? = null) : Destination
}

@Module
@InstallIn(SingletonComponent::class)
abstract class ExtensionPointsModule {
    // Declares the sets so they exist even when nothing contributes to them.
    @Multibinds abstract fun dashboardWidgets(): Set<DashboardWidget>
}
