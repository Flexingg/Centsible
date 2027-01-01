package app.centsible.glance

import android.content.Context
import app.centsible.core.designsystem.component.jarBitmap
import app.centsible.core.designsystem.component.jarFill
import app.centsible.core.model.Money
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.DpSize
import kotlinx.coroutines.flow.first
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.LocalSize
import androidx.glance.action.ActionParameters
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.LinearProgressIndicator
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.ColumnScope
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.compose.ui.graphics.toArgb
import androidx.glance.text.FontWeight
import androidx.glance.text.TextAlign
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import app.centsible.MainActivity
import java.time.LocalDate
import app.centsible.core.ui.chart.ChartFaces
import app.centsible.core.ui.chart.ChartFace
import app.centsible.core.ui.chart.ChartArt
import app.centsible.core.domain.ChartWidgetConfig
import app.centsible.core.domain.ChartKind
import androidx.glance.layout.size
import androidx.glance.appwidget.GlanceAppWidgetManager
import app.centsible.core.designsystem.component.MoneyFormat
import app.centsible.core.designsystem.theme.materialExpressiveTokens
import app.centsible.core.domain.Glanceable
import app.centsible.core.domain.WidgetTheme
import java.text.DateFormat
import java.util.Date

/** Opens a screen in the app through its own centsible://open link. */
internal fun openIntent(context: Context, path: String): Intent =
    Intent(Intent.ACTION_VIEW, Uri.parse("centsible://open/$path"), context, MainActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)

/** The widget's refresh button: reads the bridge now. */
class RefreshAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        GlanceRefresher.refreshSoon(context)
    }
}

private val SMALL = DpSize(110.dp, 110.dp)
private val WIDE = DpSize(250.dp, 110.dp)

/**
 * "This month": what's left to budget (or spent so far, for tracking budgets), how much of
 * the budget is spent, and how many transactions wait for review, with Add and Review.
 */
class BudgetWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Responsive(setOf(SMALL, WIDE))

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val deps = context.glanceDeps()
        val data = deps.store().read()
        val initialTheme = runCatching { deps.widgetSettings().widgetTheme.first() }.getOrDefault(WidgetTheme.Classic)
        provideContent {
            val theme by deps.widgetSettings().widgetTheme.collectAsState(initial = initialTheme)
            GlanceTheme { BudgetContent(context, data, theme) }
        }
    }
}

class BudgetWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = BudgetWidget()

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        GlanceRefresher.schedule(context)
        GlanceRefresher.refreshSoon(context)
    }
}

class JarWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Responsive(setOf(SMALL, WIDE))

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val deps = context.glanceDeps()
        val data = deps.store().read()
        val initialTheme = runCatching { deps.widgetSettings().widgetTheme.first() }.getOrDefault(WidgetTheme.Classic)
        provideContent {
            val theme by deps.widgetSettings().widgetTheme.collectAsState(initial = initialTheme)
            GlanceTheme { JarContent(context, data, theme) }
        }
    }
}

class JarWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = JarWidget()

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        GlanceRefresher.schedule(context)
        GlanceRefresher.refreshSoon(context)
    }
}

@Composable
internal fun JarContent(context: Context, data: Glanceable?, theme: WidgetTheme = WidgetTheme.Classic) {
    val expressive = theme == WidgetTheme.MaterialExpressive
    if (data == null || data.locked) {
        if (expressive) ExpressivePlaceholder(context, data) else Placeholder(context, data)
        return
    }
    val wide = LocalSize.current.width >= WIDE.width
    val balance = data.jarBalance
    val ready = data.envelope && data.jarSupported
    val ink = if (expressive) GlanceTheme.colors.onSurface else CG.textPrimary
    val accent = if (expressive) GlanceTheme.colors.primary else CG.accent
    val side = if (wide) 76 else 46
    val art = jarBitmap(jarFill(balance ?: Money.Zero), accent.getColor(context),
        (side * context.resources.displayMetrics.density).toInt())
    Column(
        GlanceModifier.fillMaxSize().cornerRadius(24.dp)
            .background(if (expressive) GlanceTheme.colors.widgetBackground else CG.card)
            .padding(8.dp).clickable(actionStartActivity(openIntent(context, if (ready) "jar" else "budget"))),
        horizontalAlignment = Alignment.CenterHorizontally, verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (wide) {
                Image(ImageProvider(art), null, GlanceModifier.size(side.dp))
                Spacer(GlanceModifier.width(8.dp))
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Savings jar", style = TextStyle(color = ink, fontSize = 12.sp), maxLines = 1)
                if (!wide) Image(ImageProvider(art), null, GlanceModifier.size(side.dp))
                if (balance == null || !ready) {
                    Text(if (ready) "Set up jar" else "Open budget", style = TextStyle(color = ink, fontSize = 13.sp))
                } else {
                    val amount = MoneyFormat.format(balance)
                    Text(if (!wide && amount.length > 9) MoneyFormat.compact(balance) else amount,
                        style = TextStyle(color = ink, fontSize = if (wide) 20.sp else 15.sp, fontWeight = FontWeight.Bold), maxLines = 1)
                    if (wide) {
                        Text("To Budget · ${MoneyFormat.format(data.toBudget)}", style = TextStyle(color = ink, fontSize = 11.sp), maxLines = 1)
                        Spacer(GlanceModifier.height(3.dp))
                        Row {
                            Chip(context, "Save", "jar")
                            Spacer(GlanceModifier.width(6.dp))
                            Chip(context, "Use", "jar-use")
                        }
                    }
                }
            }
        }
    }
}

/** The next bills from recurring schedules, over the coming two weeks. */
class BillsWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val deps = context.glanceDeps()
        val data = deps.store().read()
        val initialTheme = runCatching { deps.widgetSettings().widgetTheme.first() }.getOrDefault(WidgetTheme.Classic)
        provideContent {
            val theme by deps.widgetSettings().widgetTheme.collectAsState(initial = initialTheme)
            GlanceTheme { BillsContent(context, data, theme) }
        }
    }
}

class BillsWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = BillsWidget()

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        GlanceRefresher.schedule(context)
        GlanceRefresher.refreshSoon(context)
    }
}

@Composable
private fun Frame(context: Context, open: String, content: @Composable ColumnScope.() -> Unit) {
    Column(
        GlanceModifier.fillMaxSize().cornerRadius(24.dp).background(CG.card)
            .padding(16.dp).clickable(actionStartActivity(openIntent(context, open))),
    ) { content() }
}

@Composable
private fun Label(text: String) = Text(text, style = TextStyle(color = CG.textSecondary, fontSize = 12.sp, fontWeight = FontWeight.Medium), maxLines = 1)

@Composable
private fun Big(text: String) = Text(text, style = TextStyle(color = CG.textPrimary, fontSize = 26.sp, fontWeight = FontWeight.Bold), maxLines = 1)

@Composable
private fun Small(text: String) = Text(text, style = TextStyle(color = CG.textSecondary, fontSize = 12.sp), maxLines = 2)

@Composable
private fun Chip(context: Context, text: String, open: String) {
    Text(
        text,
        style = TextStyle(color = CG.onAccent, fontSize = 13.sp, fontWeight = FontWeight.Medium),
        modifier = GlanceModifier.cornerRadius(14.dp).background(CG.accent).padding(horizontal = 12.dp, vertical = 6.dp)
            .clickable(actionStartActivity(openIntent(context, open))),
    )
}

/** Shown before the first refresh, signed out, or with the app lock on. */
@Composable
private fun Placeholder(context: Context, data: Glanceable?) {
    Frame(context, if (data?.locked == true) "budget" else "review") {
        Label("Centsible")
        Spacer(GlanceModifier.height(6.dp))
        Small(
            when {
                data?.locked == true -> "App lock is on, so amounts stay hidden. Tap to open Centsible."
                else -> "Open Centsible once to show your budget here."
            },
        )
    }
}

@Composable
internal fun BudgetContent(context: Context, data: Glanceable?, theme: WidgetTheme = WidgetTheme.Classic) {
    if (theme == WidgetTheme.MaterialExpressive) return ExpressiveBudgetContent(context, data)
    if (data == null || data.locked) return Placeholder(context, data)
    val wide = LocalSize.current.width >= WIDE.width
    Frame(context, "budget") {
        Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Label(data.month + (data.budgetName?.let { " · $it" } ?: ""))
            Spacer(GlanceModifier.defaultWeight())
            Text("↻", style = TextStyle(color = CG.textSecondary, fontSize = 14.sp), modifier = GlanceModifier.clickable(actionRunCallback<RefreshAction>()))
        }
        Spacer(GlanceModifier.height(4.dp))
        if (data.envelope) {
            Big(MoneyFormat.format(data.toBudget, showCents = false))
            Small(if (data.toBudget.isNegative) "over-assigned" else "to budget")
        } else {
            Big(MoneyFormat.format(data.spent, showCents = false))
            Small("spent this month")
        }
        data.spentShare?.let { share ->
            Spacer(GlanceModifier.height(8.dp))
            LinearProgressIndicator(
                progress = share,
                modifier = GlanceModifier.fillMaxWidth().height(6.dp),
                color = if (share >= 1f) CG.negative else CG.accent,
                backgroundColor = CG.track,
            )
            Spacer(GlanceModifier.height(4.dp))
            Small("${MoneyFormat.format(data.spent, showCents = false)} of ${MoneyFormat.format(data.budgeted, showCents = false)} spent")
        }
        Spacer(GlanceModifier.defaultWeight())
        Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Chip(context, "+ Add", "new-transaction")
            if (wide || data.reviewCount > 0) {
                Spacer(GlanceModifier.width(8.dp))
                Chip(context, if (data.reviewCount > 0) "Review ${data.reviewCount}" else "Review", "review")
            }
        }
    }
}

@Composable
internal fun BillsContent(context: Context, data: Glanceable?, theme: WidgetTheme = WidgetTheme.Classic) {
    if (theme == WidgetTheme.MaterialExpressive) return ExpressiveBillsContent(context, data)
    if (data == null || data.locked) return Placeholder(context, data)
    Frame(context, "recurring") {
        Label("Upcoming bills")
        Spacer(GlanceModifier.height(6.dp))
        if (data.bills.isEmpty()) {
            Small("Nothing due in the next two weeks.")
        }
        val rows = (LocalSize.current.height.value / 44).toInt().coerceIn(1, 5)
        data.bills.take(rows).forEach { bill ->
            Row(GlanceModifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(GlanceModifier.defaultWeight()) {
                    Text(bill.title, style = TextStyle(color = CG.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium), maxLines = 1)
                    Small(bill.whenText)
                }
                Text(MoneyFormat.format(bill.amount), style = TextStyle(color = CG.textPrimary, fontSize = 14.sp), maxLines = 1)
            }
        }
        Spacer(GlanceModifier.defaultWeight())
        Small("Updated " + DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(data.updatedAt)))
    }
}

// ── Centsible colours ──

/** The app's palette for widgets, switching with the phone's dark mode (not the wallpaper's colours). */
internal object CG {
    private fun dn(l: androidx.compose.ui.graphics.Color, d: androidx.compose.ui.graphics.Color) = androidx.glance.color.ColorProvider(day = l, night = d)
    private val L = app.centsible.core.designsystem.theme.LightCentsibleColors
    private val D = app.centsible.core.designsystem.theme.DarkCentsibleColors
    val card = dn(L.card, D.card)
    val cardMuted = dn(L.cardMuted, D.cardMuted)
    val textPrimary = dn(L.textPrimary, D.textPrimary)
    val textSecondary = dn(L.textSecondary, D.textSecondary)
    val textTertiary = dn(L.textTertiary, D.textTertiary)
    val accent = dn(L.accent, D.accent)
    val accentSoft = dn(L.accentSoft, D.accentSoft)
    val onAccent = dn(androidx.compose.ui.graphics.Color.White, androidx.compose.ui.graphics.Color(0xFF1A1C20))
    val positive = dn(L.positive, D.positive)
    val negative = dn(L.negative, D.negative)
    val track = dn(L.track, D.track)

    fun isDark(context: Context): Boolean =
        context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK == android.content.res.Configuration.UI_MODE_NIGHT_YES

    fun palette(context: Context) = if (isDark(context)) D else L
}

// ── The configurable chart widget ──

/**
 * A chart widget: what it shows is chosen per widget (when it's placed, by long-pressing it
 * to reconfigure, or in Settings → Widgets & tiles). [preset] is the choice for a widget
 * that hasn't been configured (the widget picker's "Spending pace" etc.).
 */
class ChartWidget(private val preset: ChartKind = ChartKind.Pace) : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val deps = context.glanceDeps()
        val widgetId = runCatching { GlanceAppWidgetManager(context).getAppWidgetId(id) }.getOrNull()
        val initialCharts = runCatching { deps.widgetSettings().charts.first() }.getOrDefault(emptyMap())
        val initialTheme = runCatching { deps.widgetSettings().widgetTheme.first() }.getOrDefault(WidgetTheme.Classic)
        val data = deps.store().read()
        provideContent {
            val charts by deps.widgetSettings().charts.collectAsState(initial = initialCharts)
            val theme by deps.widgetSettings().widgetTheme.collectAsState(initial = initialTheme)
            val config = widgetId?.let { charts[it] } ?: ChartWidgetConfig(preset)
            GlanceTheme { ChartContent(context, data, config, LocalDate.now(), theme) }
        }
    }
}

open class ChartReceiver(preset: ChartKind) : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = ChartWidget(preset)

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        GlanceRefresher.schedule(context)
        GlanceRefresher.refreshSoon(context)
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        super.onDeleted(context, appWidgetIds)
        val settings = context.glanceDeps().widgetSettings()
        kotlinx.coroutines.runBlocking { appWidgetIds.forEach { settings.removeChart(it) } }
    }
}

/** "Centsible chart": asks which chart when it's placed. */
class ChartWidgetReceiver : ChartReceiver(ChartKind.Pace)
// The first chart widgets, kept so ones already on home screens carry on (and can be reconfigured).
class PaceWidgetReceiver : ChartReceiver(ChartKind.Pace)
class WeekWidgetReceiver : ChartReceiver(ChartKind.Week)
class CategoriesWidgetReceiver : ChartReceiver(ChartKind.Categories)
/** "Money flow": this month's Sankey, from income down through each level of categories. */
class MoneyFlowWidgetReceiver : ChartReceiver(ChartKind.Sankey)

@Composable
internal fun ChartContent(
    context: Context,
    data: Glanceable?,
    config: ChartWidgetConfig,
    today: LocalDate,
    theme: WidgetTheme = WidgetTheme.Classic,
) {
    val effectiveTheme = config.theme ?: theme
    if (effectiveTheme == WidgetTheme.MaterialExpressive) {
        ExpressiveChartContent(context, data, config, today)
        return
    }
    if (data == null || data.locked) return Placeholder(context, data)
    val art = ChartArt(CG.palette(context), context.resources.displayMetrics.density)
    val face = ChartFaces.face(config, data, today, art)
    val size = LocalSize.current
    val density = context.resources.displayMetrics.density
    Frame(context, face.link) {
        Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(face.title, style = TextStyle(color = CG.textSecondary, fontSize = 12.sp, fontWeight = FontWeight.Medium), maxLines = 1, modifier = GlanceModifier.defaultWeight())
            Text(
                "↻",
                style = TextStyle(color = CG.textTertiary, fontSize = 14.sp),
                modifier = GlanceModifier.padding(start = 8.dp).clickable(actionRunCallback<RefreshAction>()),
            )
        }
        val draw = face.draw
        if (draw == null) {
            Spacer(GlanceModifier.height(8.dp))
            Small(face.emptyMessage.orEmpty())
            return@Frame
        }
        val tone = when (face.tone) {
            ChartFace.Tone.Good -> CG.positive
            ChartFace.Tone.Bad -> CG.negative
            ChartFace.Tone.Neutral -> CG.textSecondary
        }
        if (face.square) {
            // Ring or donut beside the numbers and the legend.
            val ringDp = (minOf(size.height.value - 50, size.width.value * 0.45f)).coerceAtLeast(56f)
            Row(GlanceModifier.fillMaxSize().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Image(
                    provider = ImageProvider(draw(art, (ringDp * density).toInt(), (ringDp * density).toInt())),
                    contentDescription = "${face.title}: ${face.headline}",
                    modifier = GlanceModifier.size(ringDp.dp),
                )
                Spacer(GlanceModifier.width(14.dp))
                Column(GlanceModifier.defaultWeight()) {
                    Text(face.headline, style = TextStyle(color = CG.textPrimary, fontSize = 22.sp, fontWeight = FontWeight.Bold), maxLines = 1)
                    Text(face.subtitle, style = TextStyle(color = tone, fontSize = 11.sp), maxLines = 2)
                    Spacer(GlanceModifier.height(6.dp))
                    val rows = ((size.height.value - 90) / 20).toInt().coerceIn(0, face.legend.size)
                    face.legend.take(rows).forEach { item -> LegendRow(context, item) }
                }
            }
        } else {
            Text(face.headline, style = TextStyle(color = CG.textPrimary, fontSize = 24.sp, fontWeight = FontWeight.Bold), maxLines = 1)
            Text(face.subtitle, style = TextStyle(color = tone, fontSize = 12.sp), maxLines = 1)
            if (face.legend.isNotEmpty() && size.height.value > 150) {
                Row(GlanceModifier.padding(top = 4.dp)) {
                    face.legend.forEach { item ->
                        Text("● ", style = TextStyle(color = androidx.glance.unit.ColorProvider(item.color), fontSize = 10.sp))
                        Text(item.label + "   ", style = TextStyle(color = CG.textSecondary, fontSize = 10.sp))
                    }
                }
            }
            Spacer(GlanceModifier.height(6.dp))
            val reserved = if (face.legend.isNotEmpty() && size.height.value > 150) 86 else 70
            val w = ((size.width.value - 32) * density).toInt().coerceAtLeast(60)
            val h = ((size.height.value - 32 - reserved) * density).toInt().coerceAtLeast(40)
            Image(
                provider = ImageProvider(draw(art, w, h)),
                contentDescription = "${face.title}: ${face.headline}, ${face.subtitle}",
                modifier = GlanceModifier.fillMaxWidth().defaultWeight(),
            )
        }
    }
}

/** A legend row; tapping it opens that category's transactions when it has one. */
@Composable
private fun LegendRow(context: Context, item: ChartFace.LegendItem) {
    val modifier = GlanceModifier.fillMaxWidth().padding(vertical = 1.dp).let { m -> item.link?.let { m.clickable(actionStartActivity(openIntent(context, it))) } ?: m }
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Text("●", style = TextStyle(color = androidx.glance.unit.ColorProvider(item.color), fontSize = 11.sp))
        Spacer(GlanceModifier.width(6.dp))
        Text(item.label, style = TextStyle(color = CG.textPrimary, fontSize = 12.sp), maxLines = 1, modifier = GlanceModifier.defaultWeight())
        if (item.value.isNotEmpty()) Text(item.value, style = TextStyle(color = CG.textSecondary, fontSize = 12.sp), maxLines = 1)
    }
}

// ── Material 3 Expressive + Material You widget faces ──

@Composable
private fun ExpressiveFrame(context: Context, open: String, content: @Composable ColumnScope.() -> Unit) {
    Column(
        GlanceModifier.fillMaxSize().cornerRadius(28.dp).background(GlanceTheme.colors.widgetBackground)
            .padding(16.dp).clickable(actionStartActivity(openIntent(context, open))),
    ) { content() }
}

@Composable
private fun ExpressivePlaceholder(context: Context, data: Glanceable?) {
    ExpressiveFrame(context, if (data?.locked == true) "budget" else "review") {
        Text(
            "Centsible",
            style = TextStyle(color = GlanceTheme.colors.onPrimaryContainer, fontSize = 12.sp, fontWeight = FontWeight.Bold),
            modifier = GlanceModifier.cornerRadius(16.dp).background(GlanceTheme.colors.primaryContainer).padding(horizontal = 10.dp, vertical = 4.dp),
            maxLines = 1,
        )
        Spacer(GlanceModifier.height(8.dp))
        Text(
            when {
                data?.locked == true -> "App lock is on, so amounts stay hidden. Tap to open Centsible."
                else -> "Open Centsible once to show your budget here."
            },
            style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 12.sp),
            maxLines = 3,
        )
    }
}

@Composable
private fun ExpressiveBudgetContent(context: Context, data: Glanceable?) {
    if (data == null || data.locked) return ExpressivePlaceholder(context, data)
    val wide = LocalSize.current.width >= WIDE.width
    val c = GlanceTheme.colors
    ExpressiveFrame(context, "budget") {
        Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                data.month + (data.budgetName?.let { " · $it" } ?: ""),
                style = TextStyle(color = c.onPrimaryContainer, fontSize = 12.sp, fontWeight = FontWeight.Bold),
                modifier = GlanceModifier.cornerRadius(16.dp).background(c.primaryContainer).padding(horizontal = 10.dp, vertical = 4.dp),
                maxLines = 1,
            )
            Spacer(GlanceModifier.defaultWeight())
            Text(
                "↻",
                style = TextStyle(color = c.onSecondaryContainer, fontSize = 14.sp, fontWeight = FontWeight.Bold),
                modifier = GlanceModifier.cornerRadius(16.dp).background(c.secondaryContainer)
                    .padding(horizontal = 8.dp, vertical = 3.dp).clickable(actionRunCallback<RefreshAction>()),
            )
        }
        Spacer(GlanceModifier.height(8.dp))
        if (data.envelope) {
            Text(MoneyFormat.format(data.toBudget, showCents = false), style = TextStyle(color = c.onSurface, fontSize = 28.sp, fontWeight = FontWeight.Bold), maxLines = 1)
            Text(
                if (data.toBudget.isNegative) "over-assigned" else "to budget",
                style = TextStyle(color = if (data.toBudget.isNegative) c.onErrorContainer else c.onSecondaryContainer, fontSize = 11.sp, fontWeight = FontWeight.Medium),
                modifier = GlanceModifier.padding(top = 2.dp).cornerRadius(12.dp)
                    .background(if (data.toBudget.isNegative) c.errorContainer else c.secondaryContainer)
                    .padding(horizontal = 8.dp, vertical = 2.dp),
                maxLines = 1,
            )
        } else {
            Text(MoneyFormat.format(data.spent, showCents = false), style = TextStyle(color = c.onSurface, fontSize = 28.sp, fontWeight = FontWeight.Bold), maxLines = 1)
            Text("spent this month", style = TextStyle(color = c.onSurfaceVariant, fontSize = 12.sp), maxLines = 1)
        }
        data.spentShare?.let { share ->
            Spacer(GlanceModifier.height(10.dp))
            LinearProgressIndicator(
                progress = share,
                modifier = GlanceModifier.fillMaxWidth().height(10.dp).cornerRadius(8.dp),
                color = if (share >= 1f) c.error else c.primary,
                backgroundColor = c.surfaceVariant,
            )
            Spacer(GlanceModifier.height(4.dp))
            Text(
                "${MoneyFormat.format(data.spent, showCents = false)} of ${MoneyFormat.format(data.budgeted, showCents = false)} spent",
                style = TextStyle(color = c.onSurfaceVariant, fontSize = 11.sp),
                maxLines = 1,
            )
        }
        Spacer(GlanceModifier.defaultWeight())
        Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "+ Add",
                style = TextStyle(color = c.onPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold),
                modifier = GlanceModifier.cornerRadius(20.dp).background(c.primary)
                    .padding(horizontal = 14.dp, vertical = 7.dp)
                    .clickable(actionStartActivity(openIntent(context, "new-transaction"))),
            )
            if (wide || data.reviewCount > 0) {
                Spacer(GlanceModifier.width(8.dp))
                Text(
                    if (data.reviewCount > 0) "Review ${data.reviewCount}" else "Review",
                    style = TextStyle(color = c.onTertiaryContainer, fontSize = 13.sp, fontWeight = FontWeight.Medium),
                    modifier = GlanceModifier.cornerRadius(20.dp).background(c.tertiaryContainer)
                        .padding(horizontal = 14.dp, vertical = 7.dp)
                        .clickable(actionStartActivity(openIntent(context, "review"))),
                )
            }
        }
    }
}

@Composable
private fun ExpressiveBillsContent(context: Context, data: Glanceable?) {
    if (data == null || data.locked) return ExpressivePlaceholder(context, data)
    val c = GlanceTheme.colors
    ExpressiveFrame(context, "recurring") {
        Text(
            "Upcoming bills",
            style = TextStyle(color = c.onPrimaryContainer, fontSize = 12.sp, fontWeight = FontWeight.Bold),
            modifier = GlanceModifier.cornerRadius(16.dp).background(c.primaryContainer).padding(horizontal = 10.dp, vertical = 4.dp),
            maxLines = 1,
        )
        Spacer(GlanceModifier.height(8.dp))
        if (data.bills.isEmpty()) {
            Text("Nothing due in the next two weeks.", style = TextStyle(color = c.onSurfaceVariant, fontSize = 12.sp), maxLines = 2)
        }
        val rows = (LocalSize.current.height.value / 52).toInt().coerceIn(1, 4)
        data.bills.take(rows).forEach { bill ->
            Row(
                GlanceModifier.fillMaxWidth().padding(bottom = 6.dp).cornerRadius(16.dp)
                    .background(c.surfaceVariant).padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(GlanceModifier.defaultWeight()) {
                    Text(bill.title, style = TextStyle(color = c.onSurface, fontSize = 13.sp, fontWeight = FontWeight.Bold), maxLines = 1)
                    Text(bill.whenText, style = TextStyle(color = c.onSurfaceVariant, fontSize = 11.sp), maxLines = 1)
                }
                Text(
                    MoneyFormat.format(bill.amount),
                    style = TextStyle(color = c.onSecondaryContainer, fontSize = 13.sp, fontWeight = FontWeight.Bold),
                    modifier = GlanceModifier.cornerRadius(12.dp).background(c.secondaryContainer).padding(horizontal = 8.dp, vertical = 3.dp),
                    maxLines = 1,
                )
            }
        }
        Spacer(GlanceModifier.defaultWeight())
        Text(
            "Updated " + DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(data.updatedAt)),
            style = TextStyle(color = c.onSurfaceVariant, fontSize = 11.sp),
            maxLines = 1,
        )
    }
}

@Composable
private fun ExpressiveChartContent(context: Context, data: Glanceable?, config: ChartWidgetConfig, today: LocalDate) {
    if (data == null || data.locked) return ExpressivePlaceholder(context, data)
    val c = GlanceTheme.colors
    val density = context.resources.displayMetrics.density
    val m3 = materialExpressiveTokens(context, CG.isDark(context))
    val art = ChartArt(m3.colors, density, expressive = true, customPalette = m3.palette)
    val face = ChartFaces.face(config, data, today, art)
    val size = LocalSize.current
    ExpressiveFrame(context, face.link) {
        Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                face.title,
                style = TextStyle(color = c.onPrimaryContainer, fontSize = 12.sp, fontWeight = FontWeight.Bold),
                maxLines = 1,
                modifier = GlanceModifier.cornerRadius(16.dp).background(c.primaryContainer).padding(horizontal = 10.dp, vertical = 4.dp),
            )
            Spacer(GlanceModifier.defaultWeight())
            Text(
                "↻",
                style = TextStyle(color = c.onSecondaryContainer, fontSize = 14.sp, fontWeight = FontWeight.Bold),
                modifier = GlanceModifier.cornerRadius(16.dp).background(c.secondaryContainer)
                    .padding(horizontal = 8.dp, vertical = 3.dp).clickable(actionRunCallback<RefreshAction>()),
            )
        }
        val draw = face.draw
        if (draw == null) {
            Spacer(GlanceModifier.height(8.dp))
            Text(face.emptyMessage.orEmpty(), style = TextStyle(color = c.onSurfaceVariant, fontSize = 12.sp), maxLines = 3)
            return@ExpressiveFrame
        }
        val (pillBg, pillFg) = when (face.tone) {
            ChartFace.Tone.Good -> c.tertiaryContainer to c.onTertiaryContainer
            ChartFace.Tone.Bad -> c.errorContainer to c.onErrorContainer
            ChartFace.Tone.Neutral -> c.secondaryContainer to c.onSecondaryContainer
        }
        Spacer(GlanceModifier.height(6.dp))
        if (face.square) {
            val ringDp = (minOf(size.height.value - 66, size.width.value * 0.42f)).coerceAtLeast(54f)
            Row(
                GlanceModifier.fillMaxSize().cornerRadius(20.dp).background(c.surfaceVariant).padding(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Image(
                    provider = ImageProvider(draw(art, (ringDp * density).toInt(), (ringDp * density).toInt())),
                    contentDescription = "${face.title}: ${face.headline}",
                    modifier = GlanceModifier.size(ringDp.dp),
                )
                Spacer(GlanceModifier.width(12.dp))
                Column(GlanceModifier.defaultWeight()) {
                    Text(face.headline, style = TextStyle(color = c.onSurface, fontSize = 23.sp, fontWeight = FontWeight.Bold), maxLines = 1)
                    if (face.subtitle.isNotBlank()) {
                        Spacer(GlanceModifier.height(2.dp))
                        Text(
                            face.subtitle,
                            style = TextStyle(color = pillFg, fontSize = 10.sp, fontWeight = FontWeight.Medium),
                            modifier = GlanceModifier.cornerRadius(10.dp).background(pillBg).padding(horizontal = 7.dp, vertical = 2.dp),
                            maxLines = 1,
                        )
                    }
                    Spacer(GlanceModifier.height(5.dp))
                    val rows = ((size.height.value - 108) / 20).toInt().coerceIn(0, face.legend.size)
                    face.legend.take(rows).forEach { item -> ExpressiveLegendRow(context, item) }
                }
            }
        } else {
            Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(face.headline, style = TextStyle(color = c.onSurface, fontSize = 25.sp, fontWeight = FontWeight.Bold), maxLines = 1)
                if (face.subtitle.isNotBlank() && size.width.value >= 210f) {
                    Spacer(GlanceModifier.width(8.dp))
                    Text(
                        face.subtitle,
                        style = TextStyle(color = pillFg, fontSize = 11.sp, fontWeight = FontWeight.Medium),
                        modifier = GlanceModifier.cornerRadius(12.dp).background(pillBg).padding(horizontal = 8.dp, vertical = 2.dp),
                        maxLines = 1,
                    )
                }
            }
            if (face.subtitle.isNotBlank() && size.width.value < 210f) {
                Text(face.subtitle, style = TextStyle(color = pillFg, fontSize = 11.sp), maxLines = 1)
            }
            if (face.legend.isNotEmpty() && size.height.value > 165) {
                Row(GlanceModifier.padding(top = 3.dp)) {
                    face.legend.forEach { item ->
                        Text("● ", style = TextStyle(color = androidx.glance.unit.ColorProvider(item.color), fontSize = 10.sp))
                        Text(item.label + "   ", style = TextStyle(color = c.onSurfaceVariant, fontSize = 10.sp))
                    }
                }
            }
            Spacer(GlanceModifier.height(6.dp))
            val reserved = if (face.legend.isNotEmpty() && size.height.value > 165) 104 else 88
            val w = ((size.width.value - 48) * density).toInt().coerceAtLeast(60)
            val h = ((size.height.value - 44 - reserved) * density).toInt().coerceAtLeast(40)
            Column(
                GlanceModifier.fillMaxWidth().defaultWeight().cornerRadius(20.dp)
                    .background(c.surfaceVariant).padding(horizontal = 8.dp, vertical = 6.dp),
            ) {
                Image(
                    provider = ImageProvider(draw(art, w, h)),
                    contentDescription = "${face.title}: ${face.headline}, ${face.subtitle}",
                    modifier = GlanceModifier.fillMaxSize(),
                )
            }
        }
    }
}

@Composable
private fun ExpressiveLegendRow(context: Context, item: ChartFace.LegendItem) {
    val c = GlanceTheme.colors
    val modifier = GlanceModifier.fillMaxWidth().padding(vertical = 1.dp).let { m -> item.link?.let { m.clickable(actionStartActivity(openIntent(context, it))) } ?: m }
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Text("●", style = TextStyle(color = androidx.glance.unit.ColorProvider(item.color), fontSize = 11.sp))
        Spacer(GlanceModifier.width(6.dp))
        Text(item.label, style = TextStyle(color = c.onSurface, fontSize = 11.sp, fontWeight = FontWeight.Medium), maxLines = 1, modifier = GlanceModifier.defaultWeight())
        if (item.value.isNotEmpty()) Text(item.value, style = TextStyle(color = c.onSurfaceVariant, fontSize = 11.sp), maxLines = 1)
    }
}
