package app.centsible.feature.dashboard

import app.centsible.core.model.jarCategory
import app.centsible.core.designsystem.component.SavingsJar
import app.centsible.core.designsystem.component.jarFill
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.centsible.core.designsystem.component.BudgetProgressBar
import app.centsible.core.designsystem.component.CentsibleCard
import app.centsible.core.designsystem.component.CategoryAvatar
import app.centsible.core.designsystem.component.MoneyFormat
import app.centsible.core.designsystem.component.MoneyText
import app.centsible.core.designsystem.component.SectionCard
import app.centsible.core.designsystem.component.StatLabel
import app.centsible.core.designsystem.component.TransactionRow
import app.centsible.core.designsystem.theme.CentsibleTheme
import app.centsible.core.extensions.DashboardContext
import app.centsible.core.extensions.DashboardWidget
import app.centsible.core.extensions.Destination
import app.centsible.core.model.Feature
import app.centsible.core.model.sum
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import javax.inject.Inject

// The dashboard's own cards are registered exactly like extension widgets will be.

class NetWorthWidget @Inject constructor() : DashboardWidget {
    override val id = "core.net-worth"
    override val title = "Net worth"
    override val order = 100
    override val requires = setOf(Feature.AccountsRead)

    @Composable
    override fun Content(context: DashboardContext) {
        val open = context.accounts.filter { !it.closed }
        val assets = open.filter { !it.balance.isNegative }.map { it.balance }.sum()
        val debts = open.filter { it.balance.isNegative }.map { it.balance }.sum()
        CentsibleCard(onClick = { context.navigate(Destination.NetWorth) }, contentPadding = PaddingValues(20.dp)) {
            StatLabel("Net worth")
            MoneyText(assets + debts, style = MaterialTheme.typography.displaySmall, showCents = false, animate = true)
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                Column2("Assets") { MoneyText(assets, style = MaterialTheme.typography.titleSmall, showCents = false, color = CentsibleTheme.colors.positive) }
                Column2("Liabilities") { MoneyText(debts.abs(), style = MaterialTheme.typography.titleSmall, showCents = false, color = CentsibleTheme.colors.negative) }
                Column2("Accounts") { Text("${open.size}", style = MaterialTheme.typography.titleSmall) }
            }
        }
    }
}

class JarWidget @Inject constructor() : DashboardWidget {
    override val id = "core.savings-jar"
    override val title = "Savings jar"
    override val order = 210
    override val requires = setOf(Feature.BudgetEnvelope)

    @Composable
    override fun Content(context: DashboardContext) {
        val month = context.month ?: return
        if (month.sharedJar == null) return
        val balance = month.jarCategory?.balance
        val writable = context.member?.role?.canWrite == true
        if (balance == null && !writable) return
        val colors = CentsibleTheme.colors
        SectionCard(title, action = if (balance == null) "Set up" else "Open", onAction = { context.navigate(Destination.SharedJar) }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SavingsJar(jarFill(balance ?: app.centsible.core.model.Money.Zero), 92.dp, colors.accent)
                Spacer(Modifier.width(12.dp))
                androidx.compose.foundation.layout.Column {
                    if (balance == null) {
                        Text("Skipped a purchase? Save that amount from To Budget for later.")
                    } else {
                        MoneyText(balance, style = MaterialTheme.typography.headlineMedium, animate = true)
                        Text("To Budget · ${MoneyFormat.format(month.toBudget)}", color = colors.textSecondary, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            if (balance != null && writable) {
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    androidx.compose.material3.Button({ context.navigate(Destination.SharedJar) }, Modifier.weight(1f)) { Text("Save money") }
                    androidx.compose.material3.OutlinedButton({ context.navigate(Destination.UseJar) }, Modifier.weight(1f)) { Text("Use money") }
                }
            }
        }
    }
}

class JarActivityWidget @Inject constructor() : DashboardWidget {
    override val id = "core.jar-activity"
    override val title = "Jar activity"
    override val order = 220
    override val requires = setOf(Feature.BudgetEnvelope)

    @Composable
    override fun Content(context: DashboardContext) {
        val month = context.month ?: return
        if (month.jarCategory == null) return
        val entries = month.sharedJar?.entries.orEmpty()
        val colors = CentsibleTheme.colors
        var expanded by rememberSaveable(month.month.raw) { mutableStateOf(false) }
        val action = when {
            entries.size <= 3 -> null
            expanded -> "Show less"
            else -> "View all"
        }
        SectionCard(title, action = action, onAction = { expanded = !expanded }) {
            if (entries.isEmpty()) Text("Your first deposit will appear here.", color = colors.textSecondary)
            val dates = DateTimeFormatter.ofPattern("MMM d, yyyy").withZone(ZoneId.systemDefault())
            (if (expanded) entries else entries.take(3)).forEach { entry ->
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.foundation.layout.Column(Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(if (entry.amount.isNegative) "To ${entry.destination}" else entry.note.ifBlank { "From To Budget" }, maxLines = 2)
                        val date = runCatching { dates.format(Instant.parse(entry.date)) }.getOrDefault(entry.date.take(10))
                        Text(date, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                    }
                    Text(MoneyFormat.format(entry.amount, signed = true),
                        color = if (entry.amount.isNegative) colors.textPrimary else colors.positive)
                }
            }
        }
    }
}

class BudgetSummaryWidget @Inject constructor() : DashboardWidget {
    override val id = "core.budget-summary"
    override val title = "Budget this month"
    override val order = 200
    override val requires = setOf(Feature.BudgetEnvelope)

    @Composable
    override fun Content(context: DashboardContext) {
        val month = context.month ?: return
        val colors = CentsibleTheme.colors
        SectionCard("Budget this month", action = "Open", onAction = { context.navigate(Destination.Budget) }) {
            val spent = month.totalSpent.abs()
            val share = if (month.totalBudgeted.minor > 0) spent.minor.toFloat() / month.totalBudgeted.minor else 0f
            Row(verticalAlignment = Alignment.Bottom) {
                MoneyText(spent, style = MaterialTheme.typography.headlineSmall, showCents = false, animate = true)
                Text(
                    "  spent of ${MoneyFormat.format(month.totalBudgeted, showCents = false)}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                    modifier = Modifier.padding(bottom = 3.dp),
                )
            }
            Spacer(Modifier.height(10.dp))
            BudgetProgressBar(share, overspent = share > 1f, height = 8.dp, color = colors.accent.takeIf { share <= 1f })
            Spacer(Modifier.height(10.dp))
            Text(
                if (month.toBudget.isNegative) "Overbudgeted by ${MoneyFormat.format(month.toBudget.abs())}"
                else "${MoneyFormat.format(month.toBudget)} left to budget",
                style = MaterialTheme.typography.labelLarge,
                color = if (month.toBudget.isNegative) colors.negative else colors.positive,
            )
            // Envelopes that need attention: overspent first, then nearly empty.
            val watch = month.expenseGroups.flatMap { it.categories }
                .filter { !it.hidden && it.budgeted.minor > 0 && (it.isOverspent || it.progress >= 0.85f) && !it.balance.isZero }
                .sortedBy { it.balance.minor }
                .take(3)
            if (watch.isNotEmpty()) {
                HorizontalDivider(Modifier.padding(vertical = 12.dp), color = colors.border)
                StatLabel("Keep an eye on")
                watch.forEach { c ->
                    Row(
                        Modifier.fillMaxWidth().padding(top = 4.dp)
                            .clickable { context.navigate(Destination.TransactionsFor.month(c.name, month.month, categoryId = c.id)) }
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CategoryAvatar(c.name, size = 28.dp)
                        Spacer(Modifier.width(10.dp))
                        Text(c.name, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        Text(
                            if (c.isOverspent) "${MoneyFormat.format(c.balance.abs())} over" else "${MoneyFormat.format(c.balance)} left",
                            style = MaterialTheme.typography.labelLarge,
                            color = if (c.isOverspent) colors.negative else colors.warning,
                        )
                    }
                }
            }
        }
    }
}

class RecentTransactionsWidget @Inject constructor() : DashboardWidget {
    override val id = "core.recent-transactions"
    override val title = "Recent transactions"
    override val order = 300
    override val requires = setOf(Feature.TransactionsRead)

    @Composable
    override fun Content(context: DashboardContext) {
        val accountNames = context.accounts.associate { it.id.raw to it.name }
        SectionCard(
            "Recent transactions",
            action = "See all",
            onAction = { context.navigate(Destination.Transactions) },
            contentPadding = PaddingValues(bottom = 4.dp),
        ) {
            context.recentTransactions.take(5).forEachIndexed { i, t ->
                if (i > 0) HorizontalDivider(Modifier.padding(start = 64.dp), color = CentsibleTheme.colors.border)
                TransactionRow(t, context.categoryNames, accountNames, onClick = { context.navigate(Destination.Transaction(t.id)) })
            }
        }
    }
}

@Composable
private fun Column2(label: String, value: @Composable () -> Unit) {
    androidx.compose.foundation.layout.Column {
        StatLabel(label)
        value()
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class CoreWidgetsModule {
    @Binds @IntoSet abstract fun dial(w: BudgetDialWidget): DashboardWidget
    @Binds @IntoSet abstract fun review(w: ReviewWidget): DashboardWidget
    @Binds @IntoSet abstract fun customCharts(w: CustomChartsDashboardWidget): DashboardWidget
    @Binds @IntoSet abstract fun netWorth(w: NetWorthWidget): DashboardWidget
    @Binds @IntoSet abstract fun jar(w: JarWidget): DashboardWidget
    @Binds @IntoSet abstract fun jarActivity(w: JarActivityWidget): DashboardWidget
    @Binds @IntoSet abstract fun budget(w: BudgetSummaryWidget): DashboardWidget
    @Binds @IntoSet abstract fun recent(w: RecentTransactionsWidget): DashboardWidget
}
