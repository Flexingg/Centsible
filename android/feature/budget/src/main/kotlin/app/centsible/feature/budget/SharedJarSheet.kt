package app.centsible.feature.budget

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.centsible.core.designsystem.component.CentsibleCard
import app.centsible.core.designsystem.component.JarFeedback
import app.centsible.core.designsystem.component.MoneyFormat
import app.centsible.core.designsystem.component.MoneyInput
import app.centsible.core.designsystem.component.MoneyText
import app.centsible.core.designsystem.component.SavingsJar
import app.centsible.core.designsystem.component.jarFill
import app.centsible.core.designsystem.theme.CentsibleTheme
import app.centsible.core.model.*
import app.centsible.core.model.JarCommand.Action
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
internal fun JarCard(month: BudgetMonth, open: () -> Unit) {
    val jar = month.jarCategory
    val colors = CentsibleTheme.colors
    CentsibleCard(onClick = open, contentPadding = PaddingValues(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SavingsJar(jarFill(jar?.balance ?: Money.Zero), 56.dp, colors.accent)
            Column(Modifier.weight(1f)) {
                Text("Savings jar", style = MaterialTheme.typography.titleMedium)
                Text(if (jar == null) "One shared place for everyday savings" else "Save or fund a category",
                    style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
            }
            if (jar == null) Text("Set up", color = colors.accent)
            else MoneyText(jar.balance, style = MaterialTheme.typography.titleLarge)
        }
    }
}

private fun money(value: Money) = MoneyFormat.format(value)

@Composable
private fun <T> Picker(label: String, options: List<T>, enabled: Boolean, name: (T) -> String, pick: (T) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { expanded = true }, enabled = enabled && options.isNotEmpty(), modifier = Modifier.fillMaxWidth()) {
            Text("$label  ▾")
        }
        DropdownMenu(expanded, { expanded = false }, modifier = Modifier.heightIn(max = 340.dp)) {
            for (item in options) DropdownMenuItem(text = { Text(name(item)) }, onClick = {
                expanded = false
                pick(item)
            })
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SharedJarSheet(
    month: BudgetMonth,
    state: BudgetUiState,
    initialTarget: CategoryId?,
    submit: (JarCommand) -> Unit,
    onClose: () -> Unit,
    startWithdrawal: Boolean = false,
) {
    val colors = CentsibleTheme.colors
    val jar = month.jarCategory
    val shared = month.sharedJar
    val canWrite = state.canMoveMoney && state.canEdit
    val busy = state.saving
    val receipt = state.jarReceipt
    val scroll = rememberScrollState()
    val prefs = LocalContext.current.getSharedPreferences("savings-jars", Context.MODE_PRIVATE)
    var sound by remember { mutableStateOf(prefs.getBoolean("sound", true)) }
    val focus = LocalFocusManager.current
    var review by remember { mutableStateOf<JarCommand?>(null) }
    var history by remember { mutableStateOf(false) }
    val groups = month.expenseGroups.filterNot { it.hidden }
    val options = groups.flatMap { g -> g.categories.filter { !it.hidden && it.id != shared?.categoryId }.map { it to g.name } }
        .sortedBy { !it.first.isOverspent }
    var group by remember { mutableStateOf<CategoryGroupId?>(null) }
    var deposit by remember { mutableStateOf(initialTarget == null && !startWithdrawal) }
    var targetId by remember { mutableStateOf(initialTarget) }
    val target = options.find { it.first.id == targetId }
    var input by remember { mutableStateOf(if (deposit) "" else target?.first?.balance?.takeIf { it.isNegative }?.let { MoneyInput.toInput(it.abs()) }.orEmpty()) }
    var note by remember { mutableStateOf("") }
    val amount = MoneyInput.parse(input)
    val available = if (deposit) month.toBudget else jar?.balance ?: Money.Zero
    val valid = amount != null && amount > Money.Zero && amount <= available && (deposit || target != null)
    fun clear() {
        input = ""
        note = ""
        focus.clearFocus()
    }
    LaunchedEffect(receipt, state.jarError) {
        if (receipt != null || state.jarError != null) {
            review = null
            clear()
            scroll.scrollTo(0)
        }
    }
    JarFeedback(receipt?.takeIf { it.amount != null }, sound)
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true, confirmValueChange = { it != SheetValue.Hidden || !busy })
    ModalBottomSheet(onDismissRequest = onClose, sheetState = sheet, containerColor = colors.card) {
        Column(Modifier.fillMaxWidth().verticalScroll(scroll).imePadding().navigationBarsPadding().padding(horizontal = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Savings jar", style = MaterialTheme.typography.titleLarge)
                    Text(java.time.YearMonth.parse(month.month.raw).format(DateTimeFormatter.ofPattern("MMMM yyyy")),
                        color = colors.textSecondary, style = MaterialTheme.typography.bodySmall)
                }
                TextButton(onClick = onClose, enabled = !busy) { Text("Done") }
            }
            SavingsJar(jarFill(jar?.balance ?: Money.Zero), 148.dp, colors.accent, receipt?.takeIf { it.amount != null },
                outgoing = receipt?.action == Action.Withdraw)
            if (jar != null) MoneyText(jar.balance, style = MaterialTheme.typography.headlineLarge, animate = true)
            val status = state.jarError ?: when (receipt?.action) {
                Action.Create -> "Your jar is ready"
                Action.Deposit -> "${money(receipt.amount!!)} saved from To Budget"
                Action.Withdraw -> "${money(receipt.amount!!)} moved to ${shared?.entries?.firstOrNull()?.destination.orEmpty()}"
                null -> null
            }
            if (status != null) Text(status, color = if (state.jarError == null) colors.positive else colors.negative,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            when {
                shared == null -> Text("Update the Centsible bridge to use the shared jar.")
                shared.categoryId != null && jar == null -> Text("The jar category is missing. Check the budget in Actual.")
                !canWrite -> Text("View only")
                jar == null -> {
                    Text("Skipped a coffee? Save the difference from To Budget. Later, move it to any spending category.")
                    Text("Choose where to create the Savings Jar category. Everyone on this budget shares it. No money moves during setup.",
                        color = colors.textSecondary, style = MaterialTheme.typography.bodyMedium)
                    Picker(groups.find { it.id == group }?.name ?: "Choose a group", groups, !busy, { it.name }) { group = it.id }
                    if (groups.isEmpty()) Text("Create an expense group first.")
                    Button(onClick = { review = JarCommand(Action.Create, groupId = group) },
                        enabled = group != null && !busy, modifier = Modifier.fillMaxWidth()) { Text("Set up jar") }
                }
                else -> {
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        listOf("Save money", "Use money").forEachIndexed { i, label ->
                            SegmentedButton(selected = deposit == (i == 0), enabled = !busy,
                                onClick = { if (deposit != (i == 0)) { clear(); deposit = i == 0; targetId = null } },
                                shape = SegmentedButtonDefaults.itemShape(i, 2)) { Text(label) }
                        }
                    }
                    if (deposit) Text("Available from To Budget · ${money(month.toBudget)}", style = MaterialTheme.typography.bodyMedium)
                    else {
                        Picker(target?.let { "To ${it.second} · ${it.first.name}" } ?: "Choose a category",
                            options, !busy, { (c, g) -> "$g · ${c.name} · ${money(c.balance)}" }) { (c, _) ->
                            targetId = c.id
                            if (input.isEmpty() && c.isOverspent) input = MoneyInput.toInput(c.balance.abs())
                        }
                        target?.first?.let { Text("Category balance · ${money(it.balance)}", color = if (it.isOverspent) colors.negative else colors.textSecondary) }
                    }
                    if (available <= Money.Zero) {
                        Text(if (deposit) "Nothing left to budget. Save when more is available." else "The jar is empty. Save money first.")
                    } else {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(5L, 10L, 25L).forEach { n ->
                                val preset = Money(100 * n)
                                OutlinedButton(onClick = { input = MoneyInput.toInput(preset) }, enabled = !busy && preset <= available,
                                    modifier = Modifier.weight(1f), contentPadding = PaddingValues(4.dp)) { Text(MoneyFormat.format(preset, false)) }
                            }
                            OutlinedButton(onClick = { input = MoneyInput.toInput(available) }, enabled = !busy,
                                modifier = Modifier.weight(1f), contentPadding = PaddingValues(4.dp)) { Text("Max") }
                        }
                        OutlinedTextField(input, { if (it.length <= 14 && it.matches(Regex("[0-9]*[.]?[0-9]{0,2}"))) input = it },
                            label = { Text("Amount") }, modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = !busy,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            isError = input.isNotEmpty() && (amount == null || amount <= Money.Zero || amount > available))
                        if (amount != null && amount > available) Text("Only ${money(available)} available", color = colors.negative)
                        OutlinedTextField(note, { if (it.length <= 120) note = it }, singleLine = true, enabled = !busy,
                            label = { Text("Shared note (optional)") }, placeholder = { Text(if (deposit) "Skipped Starbucks" else "Weekend plans") },
                            modifier = Modifier.fillMaxWidth())
                        Button(onClick = {
                            focus.clearFocus()
                            review = JarCommand(if (deposit) Action.Deposit else Action.Withdraw, jarId = jar.id,
                                categoryId = if (deposit) null else target?.first?.id, amount = amount,
                                expectedBalance = jar.balance, expectedOther = if (deposit) month.toBudget else target?.first?.balance,
                                note = note.trim().ifBlank { null })
                        }, enabled = valid && !busy, modifier = Modifier.fillMaxWidth()) {
                            Text(if (busy) "Updating…" else if (deposit) "Review deposit" else "Review withdrawal")
                        }
                    }
                }
            }
            if (shared != null && jar != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { history = !history }, modifier = Modifier.weight(1f)) {
                        Text(if (history) "Hide activity" else "Recent activity")
                    }
                    Text("Sound", style = MaterialTheme.typography.labelMedium)
                    Switch(sound, { sound = it; prefs.edit().putBoolean("sound", it).apply() },
                        modifier = Modifier.semantics { contentDescription = "Coin sound" })
                }
                if (history) {
                    if (shared.entries.isEmpty()) Text("No deposits or withdrawals yet.")
                    shared.entries.forEach { entry ->
                        HorizontalDivider(color = colors.border)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(if (entry.amount.isNegative) "To ${entry.destination}" else "From To Budget")
                                val date = Instant.parse(entry.date).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("MMM d, yyyy"))
                                Text(listOf(date, entry.note).filter(String::isNotBlank).joinToString(" · "), color = colors.textSecondary,
                                    style = MaterialTheme.typography.bodySmall)
                            }
                            MoneyText(entry.amount, signed = true)
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
        }
    }
    review?.let { cmd ->
        val value = cmd.amount
        val source = if (deposit) "To Budget" else "Savings jar"
        val dest = if (deposit) "Savings jar" else target?.let { "${it.second} · ${it.first.name}" }.orEmpty()
        AlertDialog(onDismissRequest = { review = null },
            title = { Text(if (value == null) "Create savings jar?" else "Move ${money(value)}?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (value == null) Text("Add an empty Savings Jar category to ${groups.find { it.id == cmd.groupId }?.name}.")
                    else {
                        val from = if (deposit) cmd.expectedOther!! else cmd.expectedBalance!!
                        val to = if (deposit) cmd.expectedBalance!! else cmd.expectedOther!!
                        Text("$source\n${money(from)} → ${money(from - value)}")
                        Text("$dest\n${money(to)} → ${money(to + value)}")
                        cmd.note?.let { Text(it) }
                        Text("This changes your budget only. No bank transfer.", style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            dismissButton = { TextButton(onClick = { review = null }) { Text("Cancel") } },
            confirmButton = { Button(onClick = { review = null; submit(cmd) }, enabled = !busy) {
                Text(when (cmd.action) { Action.Create -> "Create jar"; Action.Deposit -> "Confirm deposit"; Action.Withdraw -> "Confirm withdrawal" })
            } })
    }
}
