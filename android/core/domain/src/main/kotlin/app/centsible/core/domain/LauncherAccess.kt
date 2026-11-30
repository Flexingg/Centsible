package app.centsible.core.domain

import kotlinx.coroutines.flow.Flow

/**
 * Launchers that may read the widgets' copy of the budget, like Omalauncher's `android.app("app.centsible.budget")`
 * widgets. None may until the user allows it in Settings → Widgets & tiles; one that tries is remembered as having
 * asked, so it can be listed there by name.
 */
interface LauncherAccess {
    /** Every launcher that asked or was allowed, with whether it's allowed. */
    val apps: Flow<List<LauncherApp>>

    /** Whether [pkg] may read the summary. Called from the provider's binder thread: never suspends. */
    fun allowed(pkg: String): Boolean

    /** [pkg] asked without being allowed: remembered, to list it. */
    fun asked(pkg: String)

    suspend fun setAllowed(pkg: String, allowed: Boolean)
}

/** A launcher that asked: [label] is its name on the phone, or its package when it has none. */
data class LauncherApp(val pkg: String, val label: String, val allowed: Boolean)
