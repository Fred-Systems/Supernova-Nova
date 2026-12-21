package com.supernova.launcher.search

import android.content.Context
import com.supernova.launcher.data.LauncherPrefs
import com.supernova.launcher.ui.LauncherViewModel
import com.supernova.launcher.ui.settings.SettingsSearchIndex

// Nova: typing in the launcher search also finds Supernova's own settings
// rows, over the same index the Settings screen searches with. A hit is a
// shortcut-shaped result whose id names the settings section; tapping it
// opens Settings at that section (handled in LauncherActivity).
class NovaSettingsSearchProvider(
    private val context: Context,
    private val viewModel: LauncherViewModel,
    private val prefs: () -> LauncherPrefs
) : SearchProvider {

    override val id: String = ID

    @Volatile
    private var index: SettingsSearchIndex? = null

    override fun search(query: String): List<SearchResult> {
        val idx = index ?: synchronized(this) {
            index ?: SettingsSearchIndex.build(context.applicationContext, viewModel)
                .also { index = it }
        }
        val appContext = context.applicationContext
        val current = prefs()
        return idx.search(query, current, limit = MAX_HITS)
            // While the restricted area is hidden, nothing of it comes up
            // in search at all (its rows normally stay listed, naming the
            // hiding setting; a hidden area must not be findable).
            .filterNot { hit ->
                current.restrictedHidden &&
                    hit.entry.hiddenBy(current)?.setting ==
                    com.supernova.launcher.R.string.nova_restricted_hide
            }
            .map { hit ->
            val entry = hit.entry
            SearchResult.Shortcut(
                packageName = appContext.packageName,
                shortcutId = "$PREFIX${entry.sectionTitleRes}:${entry.itemTitleRes}",
                label = entry.itemLabel,
                userSerial = 0L,
                icon = null,
                appName = "Supernova Settings · ${entry.sectionLabel}"
            )
        }
    }

    companion object {
        const val ID = "nova_settings"
        const val PREFIX = "nova_settings:"
        const val MAX_HITS = 5

        fun sectionOf(shortcutId: String): Int? =
            shortcutId.removePrefix(PREFIX).substringBefore(':').toIntOrNull()
    }
}
