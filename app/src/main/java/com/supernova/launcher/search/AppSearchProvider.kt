package com.supernova.launcher.search

import com.supernova.launcher.data.LaunchableApp

// Matches the drawer's visible apps with the same AppMatcher rules the
// drawer filter uses. Suppliers keep it decoupled from the ViewModel class:
// both are cheap snapshot reads.
class AppSearchProvider(
    private val apps: () -> List<LaunchableApp>,
    private val launchCounts: () -> Map<String, Int> = { emptyMap() },
    // Strata: T9 keypad phones type digits and find apps ("8388464" -> Testing).
    private val t9Enabled: () -> Boolean = { false }
) : SearchProvider {

    override val id: String = ID

    override fun search(query: String): List<SearchResult> {
        val trimmed = query.trim().lowercase()
        if (trimmed.isEmpty()) return emptyList()
        val counts = launchCounts()
        val normal = apps()
            .mapNotNull { app -> AppMatcher.match(app.label, trimmed)?.let { app to it } }
        if (normal.isEmpty() && t9Enabled() && T9Matcher.isT9Query(trimmed)) {
            return apps()
                .filter { T9Matcher.matches(it.label, trimmed) }
                .take(MAX_RESULTS)
                .map { SearchResult.App(it) }
        }
        return normal
            // How well the name matches comes first, so a typo-tolerant hit
            // never outranks a real prefix however often it is launched.
            .sortedWith(
                // A typo stands level with a run here, as it always has.
                compareBy<Pair<LaunchableApp, AppMatcher.Match>> { it.second.tier.coerceAtMost(AppMatcher.TIER_LOOSE) }
                    .thenByDescending { counts[countKey(it.first)] ?: 0 }
                    .then(com.supernova.launcher.data.LabelOrder.by { it.first.label })
            )
            .take(MAX_RESULTS)
            .map { (app, match) -> SearchResult.App(app, match.ranges) }
    }

    companion object {
        const val ID = "apps"
        // Two rows of the search window's grid.
        const val MAX_RESULTS = 10

        // Same "userSerial/pkg/cls" key the launch-count store uses.
        fun countKey(app: LaunchableApp): String =
            "${app.userSerial}/${app.packageName}/${app.className}"
    }
}
