package app.centsible.feature.planning

import app.centsible.core.designsystem.component.SavingsJar
import app.centsible.core.designsystem.component.JarFeedback
import app.centsible.core.designsystem.component.jarColors

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.centsible.core.designsystem.component.Loadable
import app.centsible.core.designsystem.component.MoneyFormat
import app.centsible.core.designsystem.component.MoneyInput
import app.centsible.core.designsystem.component.MoneyText
import app.centsible.core.designsystem.theme.CentsibleTheme
import app.centsible.core.model.*
import java.time.LocalDate

@Composable
private fun jarPrefs() = LocalContext.current.getSharedPreferences("savings-jars", Context.MODE_PRIVATE)

@Composable
internal fun jarTint(goal: Goal): androidx.compose.ui.graphics.Color {
    val prefs = jarPrefs()
    val key = "color/${goal.categoryId.raw}"
    fun read() = prefs.getInt(key, Math.floorMod(goal.categoryId.raw.hashCode(), jarColors.size))
    var index by remember(key) { mutableStateOf(read()) }
    DisposableEffect(key) {
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, changed ->
            if (changed == key) index = read()
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return jarColors[index]
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun JarSheet(jar: JarState, state: GoalsUiState, actions: GoalsActions) {
    val colors = CentsibleTheme.colors
    val goal = jar.goal
    val prefs = jarPrefs()
    var tint by remember { mutableStateOf(prefs.getInt("color/${goal.categoryId.raw}", Math.floorMod(goal.categoryId.raw.hashCode(), jarColors.size))) }
    var sound by remember { mutableStateOf(prefs.getBoolean("sound", true)) }
    var options by remember { mutableStateOf(false) }
    val scroll = rememberScrollState()
    LaunchedEffect(jar.receipt, jar.error) { scroll.scrollTo(0) }
    JarFeedback(jar.receipt, sound)
    ModalBottomSheet(
        onDismissRequest = actions.closeJar,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true, confirmValueChange = { it != SheetValue.Hidden || !state.busy }),
        containerColor = colors.card,
    ) {
        Column(Modifier.fillMaxWidth().verticalScroll(scroll).padding(horizontal = 22.dp).navigationBarsPadding().imePadding(),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(goal.name, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                TextButton(onClick = { options = !options }) { Text(if (options) "Done" else "Style") }
                if (state.canEdit) TextButton(enabled = !state.busy, onClick = {
                    actions.closeJar()
                    actions.edit(GoalEditor(goal, GoalCategory(goal.categoryId, goal.name, goal.groupName)))
                }) { Text("Edit") }
            }
            if (options) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    jarColors.forEachIndexed { i, color ->
                        IconButton(onClick = {
                            tint = i
                            prefs.edit().putInt("color/${goal.categoryId.raw}", i).apply()
                        }, modifier = Modifier.semantics {
                            contentDescription = listOf("Orange", "Mint", "Violet", "Blue")[i]
                            selected = tint == i
                        }) {
                            Box(Modifier.size(30.dp).background(color, CircleShape), contentAlignment = Alignment.Center) {
                                if (tint == i) Text("✓")
                            }
                        }
                    }
                    Text("Sound", style = MaterialTheme.typography.labelMedium)
                    Switch(sound, onCheckedChange = {
                        sound = it
                        prefs.edit().putBoolean("sound", it).apply()
                    }, modifier = Modifier.semantics { contentDescription = "Coin sound" })
                }
            }
            SavingsJar(goal.progress, 174.dp, jarColors[tint], jar.receipt, jar.notice != null)
            MoneyText(goal.balance, style = MaterialTheme.typography.headlineLarge, animate = true)
            Text("of ${MoneyFormat.format(goal.target)} · ${(goal.progress * 100).toInt()}% funded", color = colors.textSecondary)
            goal.targetMonth?.let { Text("By ${monthName(it)}", style = MaterialTheme.typography.labelLarge) }
            jar.notice?.let { Text(it, color = colors.positive, style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
            if (jar.error != null) {
                Text(jar.error, color = colors.negative)
                OutlinedButton(onClick = { actions.openJar(goal) }) { Text("Refresh balances") }
            } else if (jar.loading) {
                CircularProgressIndicator()
            } else if (state.canEdit) {
                jar.receipt?.let { receipt ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${MoneyFormat.format(receipt.amount)} from ${receipt.source.name}", Modifier.weight(1f))
                        TextButton(onClick = { actions.fund(receipt.source, receipt.amount, null, true) },
                            enabled = !state.busy && jar.canUndo()) { Text("Undo") }
                    }
                }
                when {
                    goal.remaining.isZero -> if (jar.notice == null) Text("Fully funded!", color = colors.positive)
                    jar.sources.isEmpty() -> Text("Funding requires a visible category in an envelope budget.")
                    else -> JarContribution(jar, state.busy, actions)
                }
            } else Text("View only")
            if (jar.receipt != null && jar.sources.firstOrNull()?.available?.minor?.let { it > 0 } == true) {
                val goals = (state.goals as? Loadable.Ready)?.value.orEmpty()
                val index = goals.indexOfFirst { it.categoryId == goal.categoryId }
                val next = (goals.drop(index + 1) + goals.take(index.coerceAtLeast(0))).firstOrNull { it.remaining > Money.Zero }
                if (next != null) OutlinedButton(onClick = { actions.openJar(next) }, enabled = !state.busy) {
                    Text("Next jar · ${next.name}")
                }
            }
            TextButton(onClick = actions.closeJar, enabled = !state.busy) { Text("Back to goals") }
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun JarContribution(jar: JarState, busy: Boolean, actions: GoalsActions) {
    val goal = jar.goal
    val colors = CentsibleTheme.colors
    var sourceId by remember { mutableStateOf<CategoryId?>(null) }
    val source = jar.sources.find { it.id == sourceId } ?: jar.sources.first()
    val limit = jar.limit(source)
    var menu by remember { mutableStateOf(false) }
    var input by remember(jar.receipt, source) { mutableStateOf("") }
    var stamp by remember(jar.receipt, source) { mutableStateOf<String?>(null) }
    var challenge by remember { mutableStateOf(false) }
    fun choose(value: Money, key: String? = null) {
        input = MoneyInput.toInput(value)
        stamp = key
    }
    val amount = runCatching { MoneyInput.parse(input) }.getOrNull()
    val valid = amount != null && amount > Money.Zero && amount <= limit
    HorizontalDivider(color = colors.border)
    Box {
        OutlinedButton(onClick = { menu = true }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
            Text("From ${source.name} · ${MoneyFormat.format(source.available)}  ▾")
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            jar.sources.forEach { item ->
                DropdownMenuItem(text = { Text("${item.name} · ${MoneyFormat.format(item.available)}") },
                    onClick = { sourceId = item.id; menu = false })
            }
        }
    }
    if (source.id != null && !limit.isZero) {
        TextButton(onClick = { choose(limit) }, enabled = !busy) {
            Text("Sweep available balance · ${MoneyFormat.format(limit)}")
        }
    }
    if (limit.isZero) {
        Text("Choose a funded envelope above or come back on payday.", color = colors.textSecondary)
        return
    }
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    val suggestion = goal.monthlyNeeded?.takeIf { it > Money.Zero } ?: goal.nextMark()
    if (suggestion in Money(1)..limit) {
        TextButton(onClick = { choose(suggestion) }, enabled = !busy) {
            Text(if (suggestion == goal.monthlyNeeded) "Monthly pace · ${MoneyFormat.format(suggestion)}"
                else "Reach the next milestone · ${MoneyFormat.format(suggestion)}")
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(Money(500), Money(1000), Money(2500), limit).distinct().forEach { value ->
            OutlinedButton(onClick = { choose(value) }, enabled = !busy && value <= limit,
                modifier = Modifier.weight(1f), contentPadding = PaddingValues(4.dp)) {
                Text(if (value == limit) "Max" else MoneyFormat.format(value, showCents = false))
            }
        }
    }
    OutlinedTextField(input, {
        if (it.length <= 15 && it.matches(Regex("[0-9]*[.]?[0-9]{0,2}"))) { input = it; stamp = null }
    }, modifier = Modifier.fillMaxWidth(), label = { Text("Amount · up to ${MoneyFormat.format(limit)}") },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true,
        enabled = !busy, isError = input.isNotEmpty() && !valid)
    if (stamp != null) Text("Challenge · $stamp", style = MaterialTheme.typography.labelLarge)
    Button(onClick = { if (valid) { focus.clearFocus(); actions.fund(source, amount, stamp, false) } },
        enabled = valid && !busy, modifier = Modifier.fillMaxWidth()) {
        Text(if (busy) "Updating…" else if (valid) "Set aside ${MoneyFormat.format(amount)}" else "Set aside")
    }
    Text("Moves budget money only. Your bank accounts stay unchanged.", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
    TextButton(onClick = { challenge = !challenge }, enabled = !busy) {
        Text(if (challenge) "Hide challenges" else "Savings challenges")
    }
    if (challenge) JarChallenges(jar, limit, busy) { value, key ->
        choose(value, key)
        challenge = false
    }
}

@Composable
private fun JarChallenges(jar: JarState, limit: Money, busy: Boolean, choose: (Money, String?) -> Unit) {
    val today = LocalDate.now()
    val prefs = jarPrefs()
    val key = "custom/${jar.budget.raw}/${jar.goal.categoryId.raw}"
    var custom by remember { mutableStateOf(prefs.getString(key, "10.00").orEmpty()) }
    var weekly by remember { mutableStateOf(prefs.getBoolean("$key/week", true)) }
    var grid by remember { mutableStateOf(false) }
    Text("Pick an amount, then confirm above. Progress stays on this device.", style = MaterialTheme.typography.labelLarge)
    val filled = jar.stamps.count { it.startsWith("Envelope ") }
    OutlinedButton(onClick = { grid = !grid }, enabled = !busy) { Text("100 envelopes · $filled filled") }
    if (grid) {
        (1..100).chunked(5).forEach { row ->
            Row {
                for (n in row) {
                    val label = "Envelope $n"
                    val done = label in jar.stamps
                    val amount = Money(n * 100L)
                    TextButton(onClick = { choose(amount, label); grid = false },
                        enabled = !busy && !done && amount <= limit, modifier = Modifier.weight(1f).semantics {
                            contentDescription = if (done) "$label filled" else label
                        }, contentPadding = PaddingValues(0.dp)) {
                        val color = if (done) CentsibleTheme.colors.positive else LocalContentColor.current
                        Box(Modifier.size(46.dp, 38.dp), contentAlignment = Alignment.Center) {
                            Canvas(Modifier.matchParentSize()) {
                                drawRoundRect(color.copy(alpha = if (done) .22f else .1f), cornerRadius = CornerRadius(5.dp.toPx()))
                                val tip = Offset(size.width / 2, size.height * .32f)
                                drawLine(color.copy(alpha = .5f), Offset(2.dp.toPx(), 2.dp.toPx()), tip, 1.dp.toPx())
                                drawLine(color.copy(alpha = .5f), Offset(size.width - 2.dp.toPx(), 2.dp.toPx()), tip, 1.dp.toPx())
                            }
                            Text(if (done) "✓" else "$n", Modifier.padding(top = 8.dp), color = color)
                        }
                    }
                }
            }
        }
    }
    @Composable fun option(title: String, stamp: String, amount: Money) {
        val done = stamp in jar.stamps
        OutlinedButton(onClick = { choose(amount, stamp) }, enabled = !busy && !done && amount in Money(1)..limit,
            modifier = Modifier.fillMaxWidth()) {
            Text(if (done) "$title ✓" else "$title · ${MoneyFormat.format(amount)}")
        }
    }
    val week = today.with(java.time.DayOfWeek.MONDAY)
    val step = jar.stamps.count { it.startsWith("Week of ") } + 1
    if (step <= 52) option("52 weeks · step $step", "Week of $week", Money(step * 100L))
    else Text("52 weeks complete!")
    val day = today.minusDays(1)
    jar.yesterday?.let { purchases ->
        if (purchases.isEmpty()) option("No spending yesterday", "No spend $day", Money(500))
        else {
            val extra = roundUps(purchases)
            if (extra > Money.Zero) option("Round up yesterday’s purchases", "Round up $day", extra)
        }
    }
    Text("Custom challenge", style = MaterialTheme.typography.titleMedium)
    OutlinedTextField(custom, {
        if (it.length <= 15 && it.matches(Regex("[0-9]*[.]?[0-9]{0,2}"))) {
            custom = it
            prefs.edit().putString(key, it).apply()
        }
    }, enabled = !busy, label = { Text("Contribution") }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
    Row {
        listOf(false, true).forEach { w ->
            TextButton(onClick = { weekly = w; prefs.edit().putBoolean("$key/week", w).apply() }) {
                Text((if (weekly == w) "✓ " else "") + if (w) "Weekly" else "Daily")
            }
        }
    }
    option("Custom", if (weekly) "Weekly $week" else "Daily $today", MoneyInput.parse(custom) ?: Money.Zero)
}
