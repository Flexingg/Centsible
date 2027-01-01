package app.centsible.feature.planning

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.centsible.core.designsystem.component.Loadable
import app.centsible.core.domain.BudgetChanges
import app.centsible.core.domain.BudgetEngine
import app.centsible.core.domain.MoveMoney
import app.centsible.core.domain.PlanAheadGateway
import app.centsible.core.domain.SelectedBudget
import app.centsible.core.domain.SessionStore
import app.centsible.core.domain.userMessage
import app.centsible.core.model.BudgetId
import app.centsible.core.model.BudgetPot
import app.centsible.core.model.CategoryId
import app.centsible.core.model.Goal
import app.centsible.core.model.GoalInput
import app.centsible.core.model.Money
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** A category a goal can go on: expense categories that don't have one yet. */
data class GoalCategory(val id: CategoryId, val name: String, val groupName: String)

/** The editor: [goal] is null when adding one. */
data class GoalEditor(val goal: Goal?, val category: GoalCategory?)

data class GoalsUiState(
    val goals: Loadable<List<Goal>> = Loadable.Loading,
    val categories: List<GoalCategory> = emptyList(),
    val canEdit: Boolean = false,
    val editor: GoalEditor? = null,
    /** Goals on accounts and on monthly spending. */
    val targets: List<app.centsible.core.model.Target> = emptyList(),
    val accounts: List<Pair<app.centsible.core.model.AccountId, String>> = emptyList(),
    val categoryNames: Map<String, String> = emptyMap(),
    val choosing: Boolean = false,
    val targetEditor: TargetEditor? = null,
    val busy: Boolean = false,
    val message: String? = null,
    val jar: JarState? = null,
    val budget: BudgetId? = null,
    val compact: Boolean = false,
    val shared: app.centsible.core.model.SharedJar? = null,
) {
    val available get() = (goals as? Loadable.Ready)?.value.orEmpty().map { it.categoryId }.toSet().let { taken -> categories.filter { it.id !in taken } }
}

@HiltViewModel
class GoalsViewModel @Inject constructor(
    private val plan: PlanAheadGateway,
    private val engine: BudgetEngine,
    private val selectedBudget: SelectedBudget,
    private val sessions: SessionStore,
    changes: BudgetChanges,
    private val moveMoney: MoveMoney,
    @ApplicationContext context: Context,
) : ViewModel() {
    private val state = MutableStateFlow(GoalsUiState())
    val uiState: StateFlow<GoalsUiState> = state.asStateFlow()

    private val prefs = context.getSharedPreferences("savings-jars", Context.MODE_PRIVATE)

    fun compact(value: Boolean) {
        prefs.edit().putBoolean("compact", value).apply()
        state.update { it.copy(compact = value) }
    }

    fun closeJar() {
        if (!state.value.busy) state.update { it.copy(jar = null) }
    }

    private fun stampKey(jar: JarState) = "${jar.budget.raw}/${jar.goal.categoryId.raw}"

    fun openJar(goal: Goal) {
        val budget = state.value.budget ?: return
        if (state.value.busy) return
        val initial = JarState(budget, goal, jarMonth(), loading = true)
        state.update { it.copy(jar = initial) }
        viewModelScope.launch {
            runCatching {
                val month = engine.budgetMonth(budget, initial.month)
                val fresh = plan.goals(budget, initial.month).first { it.categoryId == goal.categoryId }
                val ready = initial.copy(goal = fresh, sources = month.jarSources(fresh), loading = false,
                    stamps = prefs.getStringSet(stampKey(initial), null).orEmpty().toSet())
                state.update { if (it.jar === initial) it.copy(jar = ready) else it }
                val date = java.time.LocalDate.now().minusDays(1).toString()
                val purchases = if (!state.value.canEdit) null else runCatching {
                    val page = engine.transactions(budget, app.centsible.core.domain.TransactionQuery(since = date, until = date))
                    page.takeIf { it.nextCursor == null }?.items?.filter {
                        it.date == date && !it.isTransfer && it.amount.isNegative
                    }?.map { it.amount }
                }.getOrNull()
                state.update { if (it.jar === ready) it.copy(jar = ready.copy(yesterday = purchases)) else it }
            }.onFailure { e ->
                state.update { if (it.jar === initial) it.copy(jar = initial.copy(loading = false, error = e.userMessage())) else it }
            }
        }
    }

    fun fund(source: JarSource, amount: Money, stamp: String?, undo: Boolean) {
        val ui = state.value
        val jar = ui.jar ?: return
        if (ui.busy || !ui.canEdit || jar.loading || jar.error != null ||
            !jar.validMove(source, amount, undo) || stamp in jar.stamps) return
        state.update { it.copy(busy = true) }
        viewModelScope.launch {
            var submitted = false
            try {
                val session = sessions.current()
                check(session?.selectedBudget == jar.budget && session.member.role.canWrite && jar.month == jarMonth())
                val goal = plan.goals(jar.budget, jar.month).first { it.categoryId == jar.goal.categoryId }
                val month = engine.budgetMonth(jar.budget, jar.month)
                val category = month.expenseGroups.flatMap { it.categories }.first { it.id == goal.categoryId }
                val fresh = jar.copy(goal = goal, sources = month.jarSources(goal))
                check(goal.balance == jar.goal.balance && category.balance == goal.balance &&
                    category.budgeted == goal.budgetedThisMonth && goal.target == jar.goal.target &&
                    goal.budgetedThisMonth == jar.goal.budgetedThisMonth &&
                    fresh.sources.isNotEmpty() && fresh.validMove(source, amount, undo))
                val pot = BudgetPot.Envelope(goal.categoryId)
                submitted = true
                val result = moveMoney(jar.budget, jar.month, if (undo) pot else source.pot,
                    if (undo) source.pot else pot, amount)
                val changed = result.expenseGroups.flatMap { it.categories }.first { it.id == goal.categoryId }
                check(changed.balance == goal.balance + if (undo) -amount else amount)
                val stamps = when {
                    undo -> jar.stamps - listOfNotNull(jar.receipt?.stamp).toSet()
                    stamp != null -> jar.stamps + stamp
                    else -> jar.stamps
                }
                prefs.edit().putStringSet(stampKey(jar), stamps).apply()
                val updated = runCatching { plan.goals(jar.budget, jar.month).first { it.categoryId == goal.categoryId } }
                    .getOrNull()?.takeIf { it.balance == changed.balance }
                val current = updated ?: goal.copy(balance = changed.balance, budgetedThisMonth = changed.budgeted,
                    progress = (changed.balance.minor.toFloat() / goal.target.minor).coerceIn(0f, 1f),
                    remaining = (goal.target - changed.balance).coerceAtLeast(Money.Zero))
                val receipt = if (undo) null else JarReceipt(source, amount, goal.balance, changed.balance, stamp)
                val next = jar.copy(goal = current, sources = result.jarSources(current), receipt = receipt,
                    notice = if (undo) "Returned to ${source.name}" else current.celebration(goal.balance),
                    stamps = stamps)
                state.update { s ->
                    val goals = (s.goals as? Loadable.Ready)?.value
                    s.copy(jar = next, goals = goals?.let { list -> Loadable.Ready(list.map {
                        if (it.categoryId == goal.categoryId) current else it
                    }) } ?: s.goals)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                val reason = if (submitted) "Couldn't confirm the transfer. Check the balances before trying again."
                    else if (e is IllegalStateException) "Your budget changed. Refresh before continuing." else e.userMessage()
                state.update { it.copy(jar = jar.copy(error = reason)) }
            } finally {
                state.update { it.copy(busy = false) }
            }
        }
    }

    init {
        viewModelScope.launch {
            state.update { it.copy(compact = prefs.getBoolean("compact", false), canEdit = sessions.current()?.member?.role?.canWrite == true) }
            load()
            changes.changes.collect { load() }
        }
    }

    fun refresh() = viewModelScope.launch { load() }

    fun edit(editor: GoalEditor?) = state.update { it.copy(editor = editor, choosing = false) }
    fun choose(open: Boolean) = state.update { it.copy(choosing = open) }
    fun editTarget(editor: TargetEditor?) = state.update { it.copy(targetEditor = editor, choosing = false) }

    fun saveTarget(id: String?, input: app.centsible.core.model.TargetInput) = act("Goal saved") { plan.saveTarget(selectedBudget(), id, input) }

    fun deleteTarget(id: String) = act("Goal removed") { plan.deleteTarget(selectedBudget(), id) }

    fun save(category: CategoryId, input: GoalInput) = act("Goal saved") { plan.setGoal(selectedBudget(), category, input) }

    fun remove(category: CategoryId) = act("Goal removed. The category and its money stay.") { plan.setGoal(selectedBudget(), category, null) }

    fun messageShown() = state.update { it.copy(message = null) }

    private suspend fun load() {
        runCatching {
            val budget = selectedBudget()
            val goals = plan.goals(budget, jarMonth())
            val groups = engine.categoryGroups(budget)
            val shared = runCatching { engine.budgetMonth(budget, jarMonth()).sharedJar }.getOrNull()
            val categories = groups.filter { !it.isIncome }.flatMap { g ->
                g.categories.filter { !it.hidden && it.id != shared?.categoryId }.map { GoalCategory(it.id, it.name, g.name) }
            }
            // An older bridge has no such goals: show the rest anyway.
            val targets = runCatching { plan.targets(budget) }.getOrDefault(emptyList())
            val accounts = engine.accounts(budget).filter { !it.closed }.map { it.id to it.name }
            Loaded(budget, shared, goals, categories, targets, accounts, groups.flatMap { it.categories }.associate { it.id.raw to it.name })
        }
            .onSuccess { l ->
                state.update {
                    it.copy(budget = l.budget, shared = l.shared, goals = Loadable.Ready(l.goals), categories = l.categories, targets = l.targets, accounts = l.accounts, categoryNames = l.names)
                }
            }
            .onFailure { e -> state.update { it.copy(goals = if (it.goals is Loadable.Ready) it.goals else Loadable.Failed(e.userMessage()), message = e.userMessage()) } }
    }

    private fun act(success: String, block: suspend () -> Unit) = viewModelScope.launch {
        state.update { it.copy(busy = true) }
        runCatching { block() }
            .onSuccess {
                state.update { it.copy(busy = false, editor = null, targetEditor = null, message = success) }
                load()
            }
            .onFailure { e -> state.update { it.copy(busy = false, message = e.userMessage()) } }
    }
}

private data class Loaded(
    val budget: BudgetId,
    val shared: app.centsible.core.model.SharedJar?,
    val goals: List<Goal>,
    val categories: List<GoalCategory>,
    val targets: List<app.centsible.core.model.Target>,
    val accounts: List<Pair<app.centsible.core.model.AccountId, String>>,
    val names: Map<String, String>,
)
