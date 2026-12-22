package com.supernova.launcher.features

import android.content.Context
import android.content.Intent
import com.supernova.launcher.SupernovaApp
import com.supernova.launcher.data.AppCategories
import com.supernova.launcher.data.ContainerType
import com.supernova.launcher.data.DrawerGroup
import com.supernova.launcher.data.DrawerGroupType
import com.supernova.launcher.data.FolderCopy
import com.supernova.launcher.data.ItemType
import com.supernova.launcher.data.LaunchableApp
import com.supernova.launcher.data.Pref
import com.supernova.launcher.data.SmartCategory
import com.supernova.launcher.ui.DrawerTabContent
import com.supernova.launcher.ui.theme.AccentColor
import com.supernova.launcher.ui.theme.ThemeMode
import kotlinx.coroutines.flow.first
import org.json.JSONObject

// The agent's hands on the launcher itself: categories, folders, placement,
// visibility and settings — everything the user could do by hand, driven
// from the app graph (the same repository and preferences the UI writes).
object LauncherAgent {

    suspend fun execute(context: Context, action: String, arg: String, plan: JSONObject): String {
        val app = context.applicationContext
        val graph = (app as SupernovaApp).graph
        val prefs = graph.preferences
        val repository = graph.repository
        val catalog = graph.catalog
        fun resolveApp(name: String): LaunchableApp? {
            val q = name.trim().lowercase()
            if (q.isEmpty()) return null
            val apps = catalog.listLaunchableApps()
            return apps.firstOrNull { it.label.lowercase() == q }
                ?: apps.firstOrNull { it.label.lowercase().contains(q) }
                ?: apps.firstOrNull { it.packageName.equals(q, true) }
        }
        fun keyOf(a: LaunchableApp) = "${a.userSerial}/${a.packageName}/${a.className}"
        val snapshot = prefs.snapshot()

        return when (action) {
            "launcher_create_category" -> {
                val name = arg.trim().trimEnd('|', '/').ifBlank { plan.optString("name").trim() }
                if (name.isBlank()) "Name the category first."
                else {
                    val group = DrawerGroup(
                        name = name, members = emptySet(), type = DrawerGroupType.TAB,
                        keepInMain = true, id = DrawerGroup.newId()
                    )
                    prefs.saveDrawerGroup(group)
                    "Created category $name in the drawer."
                }
            }
            "launcher_add_to_category", "launcher_remove_from_category" -> {
                val parts = arg.split("|")
                val catName = parts.getOrNull(0)?.trim().orEmpty()
                val names = (parts.getOrNull(1) ?: plan.optString("apps"))
                    .split(',').map { it.trim() }.filter { it.isNotEmpty() }
                val groups = prefs.snapshot().drawerGroups.mapNotNull { DrawerGroup.decode(it) }
                val group = groups.firstOrNull { it.name.equals(catName, true) || it.id == catName }
                if (group == null) "No category named $catName. Create it first."
                else {
                    val keys = names.mapNotNull { resolveApp(it)?.let(::keyOf) }
                    if (keys.isEmpty()) "None of those apps were found."
                    else {
                        val newMembers = if (action == "launcher_add_to_category") {
                            group.members + keys
                        } else {
                            group.members - keys.toSet()
                        }
                        prefs.updateDrawerGroups { stored ->
                            stored.map { storedGroup ->
                                if (storedGroup.id == group.id) {
                                    storedGroup.copy(members = newMembers, smart = false)
                                } else storedGroup
                            }
                        }
                        if (action == "launcher_add_to_category") {
                            "Added ${keys.size} app(s) to $catName."
                        } else {
                            "Removed ${keys.size} app(s) from $catName."
                        }
                    }
                }
            }
            "launcher_delete_category" -> {
                val groups = prefs.snapshot().drawerGroups.mapNotNull { DrawerGroup.decode(it) }
                val group = groups.firstOrNull {
                    it.name.equals(arg.trim(), true) || it.id == arg.trim()
                }
                if (group == null) "No category named ${arg.trim()}."
                else {
                    prefs.updateDrawerGroups { stored ->
                        stored.filterNot { it.id == group.id }
                    }
                    // A deleted smart category stays deleted: record the
                    // dismissal regeneration reads, or it comes back.
                    if (group.smart) {
                        prefs.dismissSmartGroup(
                            com.supernova.launcher.data.LauncherPreferences.smartKey(group)
                        )
                    }
                    "Deleted category ${group.name}."
                }
            }
            "launcher_auto_categorize" -> {
                val pm = app.packageManager
                val apps = catalog.listLaunchableApps().filterNot { it.privateSpace }
                val byCategory = apps.groupBy { a ->
                    runCatching {
                        AppCategories.categoryOf(
                            a.packageName,
                            pm.getApplicationInfo(a.packageName, 0).category
                        )
                    }.getOrNull()
                }.filterKeys { it != null }
                if (byCategory.isEmpty()) "No apps could be sorted into categories."
                else {
                    prefs.updateDrawerGroups { stored ->
                        val existing = stored
                        val kept = existing.filter { g ->
                            SmartCategory.entries.none { it.key.equals(g.name, true) || it.key == g.id }
                        }
                        val created = byCategory.entries.map { (category, members) ->
                            DrawerGroup(
                                name = category!!.key,
                                members = members.map(::keyOf).toSet(),
                                type = DrawerGroupType.TAB,
                                keepInMain = true,
                                id = category.key
                            )
                        }
                        kept + created
                    }
                    "Sorted ${apps.size} apps into ${byCategory.size} categories."
                }
            }
            "launcher_create_folder" -> {
                val parts = arg.split("|")
                val name = parts.getOrNull(0)?.trim().orEmpty()
                val names = (parts.getOrNull(1) ?: plan.optString("apps"))
                    .split(',').map { it.trim() }.filter { it.isNotEmpty() }
                val resolved = names.mapNotNull(::resolveApp)
                if (name.isBlank() || resolved.isEmpty()) {
                    "Name the folder and list at least one app that exists."
                } else {
                    val group = DrawerGroup(
                        name = name,
                        members = resolved.map(::keyOf).toSet(),
                        type = DrawerGroupType.FOLDER,
                        id = DrawerGroup.newId()
                    )
                    val (x, y) = firstFreeCell(repository.modelFlow.first(), snapshot.gridCols, snapshot.gridRows)
                    repository.addFolderToWorkspace(
                        group,
                        resolved.map { FolderCopy.App(it) },
                        0, x, y, snapshot.gridCols, snapshot.gridRows
                    )
                    "Created folder $name on the home screen with ${resolved.size} apps."
                }
            }
            "launcher_add_home" -> {
                val found = resolveApp(arg)
                if (found == null) "No app named ${arg.trim()} was found."
                else {
                    val (x, y) = firstFreeCell(repository.modelFlow.first(), snapshot.gridCols, snapshot.gridRows)
                    repository.addAppToWorkspace(found, 0, x, y, snapshot.gridCols, snapshot.gridRows)
                    "Put ${found.label} on the home screen."
                }
            }
            "launcher_add_dock" -> {
                val parts = arg.split("|")
                val found = resolveApp(parts.getOrNull(0)?.trim().orEmpty())
                val slot = parts.getOrNull(1)?.trim()?.toIntOrNull() ?: 0
                if (found == null) "No app named ${arg.substringBefore('|').trim()} was found."
                else {
                    repository.addAppToDock(found, slot, snapshot.gridCols, snapshot.gridRows, 0)
                    "Put ${found.label} in the dock."
                }
            }
            "launcher_remove_home" -> {
                val pkg = resolveApp(arg)?.packageName ?: arg.trim()
                val model = repository.modelFlow.first()
                val placed = model.items.filter {
                    it.itemType == ItemType.APP && it.packageName == pkg &&
                        it.container != ContainerType.FOLDER
                }
                if (placed.isEmpty()) "No placed copy of ${arg.trim()} on the home screen."
                else {
                    placed.forEach { repository.removeItem(it.id) }
                    "Removed ${placed.size} copy(ies) of ${arg.trim()} from the home screen."
                }
            }
            "launcher_hide_app" -> {
                val found = resolveApp(arg)
                if (found == null) "No app named ${arg.trim()} was found."
                else {
                    prefs.setAppHidden(keyOf(found), true)
                    "Hid ${found.label} from the drawer."
                }
            }
            "launcher_show_app" -> {
                val found = resolveApp(arg)
                if (found == null) "No app named ${arg.trim()} was found."
                else {
                    prefs.setAppHidden(keyOf(found), false)
                    "Showed ${found.label} again."
                }
            }
            "launcher_set_setting" -> setSetting(prefs, arg, plan)
            "launcher_set_avatar" -> setAvatar(app, arg, plan)
            else -> "Unknown launcher action $action."
        }
    }

    private suspend fun setSetting(
        prefs: com.supernova.launcher.data.LauncherPreferences,
        arg: String,
        plan: JSONObject
    ): String {
        val raw = arg.ifBlank { plan.optString("setting") + "=" + plan.optString("value") }
        val parts = raw.split("=", limit = 2)
        val key = parts.getOrNull(0)?.trim()?.lowercase().orEmpty()
        val value = parts.getOrNull(1)?.trim().orEmpty()
        if (key.isEmpty() || value.isEmpty()) return "Say it like setting theme=dark, or grid_cols=4."
        return when (key) {
            "theme", "theme_mode" -> {
                val mode = runCatching {
                    ThemeMode.valueOf(
                        when (value.lowercase()) {
                            "dark" -> "DARK"; "light" -> "LIGHT"; "auto", "system" -> "SYSTEM"
                            else -> value.uppercase()
                        }
                    )
                }.getOrNull() ?: return "Theme can be dark, light or system."
                prefs.set(Pref.themeMode, mode)
                "Theme set to ${mode.name.lowercase()}."
            }
            "grid_cols" -> {
                val v = value.toIntOrNull() ?: return "grid_cols needs a number."
                prefs.set(Pref.gridCols, v); "Grid columns set to $v."
            }
            "grid_rows" -> {
                val v = value.toIntOrNull() ?: return "grid_rows needs a number."
                prefs.set(Pref.gridRows, v); "Grid rows set to $v."
            }
            "icon_scale" -> {
                val v = value.toFloatOrNull() ?: return "icon_scale needs a number like 1.4."
                prefs.set(Pref.iconScale, v); "Icon size set to $v."
            }
            "dock_count" -> {
                val v = value.toIntOrNull() ?: return "dock_count needs a number."
                prefs.set(Pref.dockCount, v); "Dock slots set to $v."
            }
            "drawer_columns" -> {
                val v = value.toIntOrNull() ?: return "drawer_columns needs a number."
                prefs.set(Pref.drawerColumns, v); "Drawer columns set to $v."
            }
            "show_labels" -> {
                prefs.set(Pref.showLabels, value.lowercase() in listOf("true", "on", "yes", "1"))
                "Labels ${if (value.lowercase() in listOf("true", "on", "yes", "1")) "shown" else "hidden"}."
            }
            "accent_color" -> {
                val accent = runCatching { AccentColor.valueOf(value.uppercase()) }.getOrNull()
                    ?: return "Unknown accent color. Try indigo, blue, teal, green, orange, red or purple."
                prefs.set(Pref.accentColor, accent); "Accent set to ${accent.name.lowercase()}."
            }
            "drawer_tab_content" -> {
                val content = runCatching {
                    DrawerTabContent.valueOf(value.uppercase())
                }.getOrNull() ?: return "Tab content can be label, icon or label_and_icon."
                prefs.set(Pref.drawerTabContent, content)
                "Drawer tabs now show ${content.name.lowercase().replace('_', ' ')}."
            }
            "icon_shape" -> {
                val shape = runCatching {
                    com.supernova.launcher.data.IconShape.valueOf(value.uppercase())
                }.getOrNull() ?: return "Unknown icon shape."
                prefs.set(Pref.iconShape, shape); "Icon shape set."
            }
            "dark" -> {
                prefs.set(Pref.themeMode, if (value.lowercase() in listOf("true", "on", "yes", "1")) ThemeMode.DARK else ThemeMode.LIGHT)
                "Theme updated."
            }
            else -> "I cannot change setting $key. Try theme, grid_cols, grid_rows, icon_scale, dock_count, drawer_columns, show_labels, accent_color, drawer_tab_content or icon_shape."
        }
    }


    private fun setAvatar(context: Context, arg: String, plan: JSONObject): String {
        val wanted = (arg + " " + plan.optString("style") + " " + plan.optString("name"))
            .lowercase()
        // A described custom avatar (species/colours/glasses) is built as
        // one, in the background, same as asking in chat.
        FeatureStore.buildAvatarFromText(context, wanted)?.let { built ->
            val newName = plan.optString("name").trim()
            if (newName.isNotBlank()) FeatureStore.setAiName(context, newName)
            return built + if (newName.isNotBlank()) " And my name is now $newName." else ""
        }
        val style = when {
            "robot" in wanted || "bot" in wanted -> "ROBOT"
            "ghost" in wanted -> "GHOST"
            "spark" in wanted || "star" in wanted -> "SPARK"
            "curly" in wanted -> "FACE3"
            "bun" in wanted -> "FACE4"
            "glasses" in wanted -> "FACE8"
            "spiky" in wanted -> "FACE6"
            "cat" in wanted -> "CAT"
            "owl" in wanted -> "OWL"
            "blonde" in wanted || "blond" in wanted -> "FACE9"
            "silver" in wanted || "grey hair" in wanted || "gray hair" in wanted -> "FACE10"
            "redhead" in wanted || "red hair" in wanted || "ginger hair" in wanted -> "FACE11"
            "long hair" in wanted || "wavy" in wanted -> "FACE7"
            "handsome" in wanted || "young" in wanted -> "FACE5"
            "short" in wanted && ("face" in wanted || "hair" in wanted || "human" in wanted) -> "FACE2"
            "face" in wanted || "human" in wanted || "person" in wanted -> "FACE"
            "orb" in wanted || "circle" in wanted || "ball" in wanted -> "ORB"
            else -> FeatureStore.avatarStyle(context)
        }
        FeatureStore.setAvatarStyle(context, style)
        val colors = mapOf(
            "pink" to "#EF476F", "rose" to "#EF476F", "blue" to "#3D5AFE",
            "indigo" to "#7C8CFF", "teal" to "#2EC4B6", "green" to "#8AC926",
            "orange" to "#FF8C42", "purple" to "#9B5DE5", "red" to "#EF476F",
            "amber" to "#FFD166", "yellow" to "#FFD166"
        )
        colors.entries.firstOrNull { it.key in wanted }?.let { (_, hex) ->
            FeatureStore.setAiAvatarColor(context, hex)
        }
        val newName = plan.optString("name").trim()
        if (newName.isNotBlank()) FeatureStore.setAiName(context, newName)
        return "Avatar set to ${style.lowercase()}" +
            if (newName.isNotBlank()) " and my name is now $newName." else "."
    }

    private fun firstFreeCell(
        model: com.supernova.launcher.data.LauncherModel, cols: Int, rows: Int
    ): Pair<Int, Int> {
        val taken = model.items
            .filter { it.container == ContainerType.WORKSPACE && it.page == 0 }
            .flatMap { item ->
                (item.cellX until item.cellX + item.spanX).flatMap { x ->
                    (item.cellY until item.cellY + item.spanY).map { y -> x to y }
                }
            }
            .toSet()
        for (y in 0 until rows) for (x in 0 until cols) {
            if ((x to y) !in taken) return x to y
        }
        return 0 to 0
    }

    // Whether an action string targets the launcher itself.
    fun isLauncherAction(action: String): Boolean = action.startsWith("launcher_")
}
