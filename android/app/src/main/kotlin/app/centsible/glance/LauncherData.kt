package app.centsible.glance

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import app.centsible.core.designsystem.component.MoneyFormat
import app.centsible.core.domain.Glanceable
import app.centsible.core.domain.LauncherAccess
import app.centsible.core.domain.LauncherApp
import app.centsible.core.model.Money
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.util.Currency
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject

/**
 * The widgets' copy of the budget for launchers, as Omalauncher's `android.app("app.centsible.budget")` reads it: its
 * contract is docs/APP_DATA.md in Omalauncher's repository. call("read") answers `ask` until the user allows the
 * calling launcher in Settings → Widgets & tiles, `locked` while the app lock is on, and otherwise `ok` with
 * [LauncherSummary]'s JSON. It only reads what's already on the phone, never the bridge.
 */
class LauncherDataProvider : ContentProvider() {
    override fun onCreate() = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        if (method != "read") return null
        val context = context ?: return null
        // Android checks the package against the caller's uid.
        val caller = callingPackage ?: return null
        val deps = context.glanceDeps()
        val out = Bundle().apply {
            putInt("contract", CONTRACT)
            putString("allow", ALLOW_LINK)
        }
        val access = deps.launcherAccess()
        if (!access.allowed(caller)) {
            access.asked(caller)
            return out.apply { putString("status", "ask") }
        }
        val data = runBlocking { deps.store().read() }
        if (data?.locked == true) return out.apply { putString("status", "locked") }
        return out.apply {
            putString("status", "ok")
            val currency = data?.currency?.let { runCatching { Currency.getInstance(it) }.getOrNull() } ?: MoneyFormat.currency
            putString("json", LauncherSummary.json(data, currency).toString())
            data?.let { putLong("updated", it.updatedAt) }
        }
    }

    // Answers call() alone: there are no rows to query or change.
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0

    companion object {
        const val CONTRACT = 1
        const val ALLOW_LINK = "centsible://open/widgets"

        /** Launchers showing the summary read it again: after a refresh, a lock change, or an allowed launcher. */
        fun changed(context: Context) {
            runCatching { context.contentResolver.notifyChange(Uri.parse("content://${context.packageName}.omalauncher/data"), null) }
        }
    }
}

/**
 * What launchers get: version 1 of Centsible's summary. Only ever add to it, since widgets on people's phones read
 * these names. Amounts are in the budget's currency, as numbers with cents (12.5 is $12.50); spending is positive.
 */
object LauncherSummary {
    const val VERSION = 1

    fun json(g: Glanceable?, currency: Currency, locale: Locale = Locale.getDefault()): JSONObject {
        val base = JSONObject()
            .put("v", VERSION)
            .put("currency", currency.currencyCode)
            .put("symbol", currency.getSymbol(locale))
            .put("links", links())
        // Signed in to no budget yet: nothing more to say.
        if (g == null) return base.put("budget", JSONObject.NULL)
        val worth = g.netWorth.lastOrNull()
        return base
            .put("budget", g.budgetName ?: JSONObject.NULL)
            .put("month", g.month)
            .put("envelope", g.envelope)
            .put("toBudget", amount(g.toBudget))
            .put("spent", amount(g.spent))
            .put("budgeted", amount(g.budgeted))
            .put("leftInBudget", amount(g.leftInBudget))
            .put("spentToday", g.spentToday?.let(::amount) ?: JSONObject.NULL)
            .put("reviewCount", g.reviewCount)
            .put("netWorth", worth?.let { amount(it.value) } ?: JSONObject.NULL)
            .put("bills", JSONArray(g.bills.map { JSONObject().put("title", it.title).put("amount", amount(it.amount)).put("date", it.date).put("when", it.whenText) }))
            .put("categories", JSONArray(g.categories.map(::category)))
            .put("overspent", JSONArray(g.categories.filter { it.balance.minor < 0 }.sortedBy { it.balance.minor }.map(::category)))
            .put("months", JSONArray(g.months.map { JSONObject().put("month", it.month).put("income", amount(it.income)).put("spending", amount(it.spending)) }))
            .put("netWorthHistory", JSONArray(g.netWorth.map { JSONObject().put("month", it.month).put("value", amount(it.value)) }))
            .put("pace", g.trend?.let { t ->
                JSONObject()
                    .put("monthToDate", JSONArray(t.monthToDate.map(::cents)))
                    .put("lastMonth", JSONArray(t.lastMonth.map(::cents)))
                    .put("daysInMonth", t.daysInMonth)
                    .put("week", JSONArray(t.week.map(::cents)))
                    .put("weekdayToday", t.weekdayToday)
                    .put("weekAllowance", t.weekAllowance?.let(::cents) ?: JSONObject.NULL)
            } ?: JSONObject.NULL)
    }

    private fun category(c: Glanceable.CategorySlice) = JSONObject()
        .put("name", c.name)
        .put("spent", amount(c.spent))
        .put("budgeted", amount(c.budgeted))
        .put("balance", amount(c.balance))
        .put("link", c.id?.let { "centsible://open/category/$it?name=${Uri.encode(c.name)}" } ?: JSONObject.NULL)

    /** The app's own screens, for a widget's taps. */
    private fun links() = JSONObject()
        .put("budget", "centsible://open/budget")
        .put("review", "centsible://open/review")
        .put("add", "centsible://open/new-transaction")
        .put("accounts", "centsible://open/accounts")
        .put("netWorth", "centsible://open/net-worth")
        .put("recurring", "centsible://open/recurring")

    private fun amount(m: Money) = cents(m.minor)

    private fun cents(minor: Long) = minor / 100.0
}

/** Which launchers may read the summary, in the app's private storage (never in backups: the app opts out of them). */
@Singleton
class PrefsLauncherAccess @Inject constructor(@ApplicationContext private val context: Context) : LauncherAccess {
    private val prefs = context.getSharedPreferences("launchers", Context.MODE_PRIVATE)
    private val version = MutableStateFlow(0)

    override val apps: Flow<List<LauncherApp>> = version.map {
        val allowed = prefs.getStringSet(ALLOWED, emptySet()).orEmpty()
        (allowed + prefs.getStringSet(ASKED, emptySet()).orEmpty()).sorted().map { LauncherApp(it, label(it), it in allowed) }
    }

    override fun allowed(pkg: String) = pkg in prefs.getStringSet(ALLOWED, emptySet()).orEmpty()

    override fun asked(pkg: String) {
        synchronized(this) {
            val asked = prefs.getStringSet(ASKED, emptySet()).orEmpty()
            if (pkg in asked) return
            prefs.edit().putStringSet(ASKED, asked + pkg).apply()
        }
        version.value++
    }

    override suspend fun setAllowed(pkg: String, allowed: Boolean) {
        synchronized(this) {
            val set = prefs.getStringSet(ALLOWED, emptySet()).orEmpty()
            prefs.edit()
                .putStringSet(ALLOWED, if (allowed) set + pkg else set - pkg)
                .putStringSet(ASKED, prefs.getStringSet(ASKED, emptySet()).orEmpty() + pkg)
                .apply()
        }
        version.value++
        LauncherDataProvider.changed(context)
    }

    /** A launcher that used the provider is visible to this app, so its name can be shown. */
    private fun label(pkg: String): String = try {
        context.packageManager.run { getApplicationLabel(getApplicationInfo(pkg, 0)).toString() }
    } catch (_: PackageManager.NameNotFoundException) {
        pkg
    }

    private companion object {
        const val ALLOWED = "allowed"
        const val ASKED = "asked"
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class LauncherAccessModule {
    @Binds abstract fun access(impl: PrefsLauncherAccess): LauncherAccess
}
