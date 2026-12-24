package com.supernova.launcher.ui

import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.graphics.PointF
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import android.widget.Toast
import com.supernova.launcher.R
import com.supernova.launcher.data.ContainerType
import com.supernova.launcher.data.ItemType
import com.supernova.launcher.data.LaunchableApp
import com.supernova.launcher.data.LauncherItem
import com.supernova.launcher.data.LauncherModel
import com.supernova.launcher.data.NestedFolders
import com.supernova.launcher.data.WorkspaceGeometry
import com.supernova.launcher.data.isLargeIcon
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

// A drawer shortcut as the item it becomes on the home screen: the app it
// belongs to, and its own icon to keep with the item.
class ShortcutItem(val owner: LaunchableApp, val iconBase64: String?)

// What a drag does to a page of the home screen: the preview while it
// hovers (the icons in the way sliding aside, a folder target left still),
// and the drop itself - a move, a new icon or widget, or a merge into a
// folder. The drag engine (LiveDragController) finds the page and the cell
// and asks here what happens there.
class WorkspaceDrops(
    private val context: Context,
    private val viewModel: LauncherViewModel,
    private val host: Host
) : LiveDragController.DropTarget {

    interface Host {
        fun forEachWorkspaceIcon(action: (Int, View) -> Unit)

        // Pinned to this launcher on the way.
        fun shortcutItem(shortcut: DragPayload.DrawerShortcut): ShortcutItem

        fun bindWidget(info: AppWidgetProviderInfo, target: WidgetController.Target)

        // Runs a shortcut row's flow, its result bound for this cell.
        fun placeShortcut(target: ShortcutTarget, cell: ShortcutPlacer.DropCell)
    }

    // Reorder preview ("make space"): while a drag hovers over an
    // occupied spot, the blocking items animate aside after a short pause to
    // show the layout a drop would produce, and animate back if the drag
    // moves on. The solved arrangement itself is recomputed at drop time.
    private val reorderHandler = Handler(Looper.getMainLooper())
    private var pendingReorder: Runnable? = null
    private var reorderHoverKey: ReorderHoverKey? = null
    private var reorderCanvas: ViewGroup? = null
    private var reorderCellW = 1
    private var reorderCellH = 1

    // Material fast-out-slow-in: preview slides accelerate away and settle
    // gently instead of moving linearly.
    private val reorderInterpolator = PathInterpolator(EASE_OUT_X, 0f, EASE_IN_X, 1f)

    private data class ReorderHoverKey(
        val canvas: ViewGroup,
        val page: Int,
        val targetLeft: Float,
        val targetTop: Float,
        val folder: Boolean
    )

    // Commits a drop; false means nothing was written (the picture flies
    // back instead of settling).
    override fun onDropToWorkspace(
        payload: DragPayload,
        page: Int,
        cellX: Int,
        cellY: Int,
        workspaceX: Float,
        workspaceY: Float,
        rawCellX: Float,
        rawCellY: Float
    ): Boolean {
        // The page the drop is on, read before the preview is cleared.
        val canvas = reorderCanvas
        cancelReorderPreview(animate = false)
        showAreaHover(null)
        if (viewModel.state.value.prefs.desktopLocked) return false
        // Over an apps-area widget: an app goes into that grid instead of
        // beside it (a widget stays a widget - it falls through).
        appsAreaHostAt(canvas, rawCellX, rawCellY)?.let { (host, item) ->
            if (handleAppsAreaDrop(host, item, payload, rawCellX, rawCellY)) return true
        }
        val model = viewModel.state.value.model
        val prefs = viewModel.state.value.prefs
        when (payload) {
            is DragPayload.ExistingItem -> {
                val movingItem = model.items.firstOrNull { it.id == payload.itemId } ?: return false
                val widget = movingItem.itemType == ItemType.WIDGET
                if (folderHover(payload, page, rawCellX, rawCellY)) {
                    // Centre-of-icon drop: the classic merge path, with the
                    // icon the hover showed, not whatever is stored at the
                    // drop cell.
                    val mergeTarget = folderTargetId(page, rawCellX, rawCellY, movingItem.id)
                    // A folder's app dropped back on its folder stays where
                    // it was, and flies back in.
                    if (mergeTarget != null && mergeTarget == movingItem.folderId) return false
                    viewModel.moveItemToWorkspace(
                        payload.itemId, page, cellX, cellY, workspaceX, workspaceY, mergeTargetId = mergeTarget
                    )
                    pulseFolderTarget(page, rawCellX, rawCellY, movingItem.id)
                    return true
                }
                val large = movingItem.isLargeIcon
                val target = when {
                    widget -> widgetDropRect(movingItem, cellX, cellY, rawCellX, rawCellY)
                    large -> largeIconRect(movingItem, rawCellX, rawCellY)
                    else -> iconRectAt(workspaceX, workspaceY, prefs.gridCols, prefs.gridRows)
                }
                val (spanX, spanY) = if (widget || large) WorkspaceGeometry.wholeSpans(target) else 1 to 1
                val moves = WorkspaceGeometry.solveReorder(
                    model, page, target, prefs.gridCols, prefs.gridRows, setOf(movingItem.id)
                )
                if (moves == null && !pageHasRoom(model, page, target, spanX, spanY, setOf(movingItem.id))) {
                    Toast.makeText(context, R.string.no_room_on_page, Toast.LENGTH_SHORT).show()
                    return false
                }
                if (widget) {
                    viewModel.moveWidget(payload.itemId, page, target, moves.orEmpty())
                } else if (large) {
                    // On the 2x2 the hover outlined, centred on it.
                    viewModel.moveItemToWorkspace(
                        payload.itemId, page, target.left.roundToInt(), target.top.roundToInt(),
                        (target.left + target.right) / 2f / prefs.gridCols,
                        (target.top + target.bottom) / 2f / prefs.gridRows,
                        moves.orEmpty(), mergeFolders = false
                    )
                } else {
                    viewModel.moveItemToWorkspace(
                        payload.itemId, page, cellX, cellY, workspaceX, workspaceY,
                        moves.orEmpty(), mergeFolders = false
                    )
                }
                return true
            }
            is DragPayload.DrawerApp, is DragPayload.DrawerShortcut, is DragPayload.DrawerFolder -> {
                if (payload is DragPayload.DrawerFolder && !viewModel.drawerFolderHasContent(payload.group)) {
                    return false
                }
                // Only an app or a shortcut merges; folderHover is false for
                // a folder.
                if (folderHover(payload, page, rawCellX, rawCellY)) {
                    val mergeTargetId = folderTargetId(page, rawCellX, rawCellY, excludeId = null)
                    when (payload) {
                        is DragPayload.DrawerApp -> viewModel.addAppToWorkspace(
                            payload.app, page, cellX, cellY, workspaceX, workspaceY, mergeTargetId = mergeTargetId
                        )
                        is DragPayload.DrawerShortcut -> {
                            val item = host.shortcutItem(payload)
                            viewModel.addShortcutToWorkspace(
                                item.owner, payload.shortcutId, payload.label, page, cellX, cellY,
                                workspaceX, workspaceY, item.iconBase64, mergeTargetId = mergeTargetId
                            )
                        }
                        else -> return false
                    }
                    pulseFolderTarget(page, rawCellX, rawCellY, excludeId = null)
                    return true
                }
                val target = iconRectAt(workspaceX, workspaceY, prefs.gridCols, prefs.gridRows)
                val moves = WorkspaceGeometry.solveReorder(
                    model, page, target, prefs.gridCols, prefs.gridRows, emptySet()
                )
                if (moves == null && !pageHasRoom(model, page, target, 1, 1, emptySet())) {
                    Toast.makeText(context, R.string.no_room_on_page, Toast.LENGTH_SHORT).show()
                    return false
                }
                val displace = moves.orEmpty()
                when (payload) {
                    is DragPayload.DrawerApp -> viewModel.addAppToWorkspace(
                        payload.app, page, cellX, cellY, workspaceX, workspaceY, displace, mergeFolders = false
                    )
                    is DragPayload.DrawerShortcut -> {
                        val item = host.shortcutItem(payload)
                        viewModel.addShortcutToWorkspace(
                            item.owner, payload.shortcutId, payload.label, page, cellX, cellY,
                            workspaceX, workspaceY, item.iconBase64, displace, mergeFolders = false
                        )
                    }
                    is DragPayload.DrawerFolder -> viewModel.addFolderToWorkspace(
                        payload.group, payload.apps, page, cellX, cellY, workspaceX, workspaceY, displace
                    )
                    else -> Unit
                }
                return true
            }
            is DragPayload.NewWidget -> {
                val anchorX = clampAnchor(cellX, payload.spanX, prefs.gridCols)
                val anchorY = clampAnchor(cellY, payload.spanY, prefs.gridRows)
                val target = WorkspaceGeometry.cellRect(anchorX, anchorY, payload.spanX, payload.spanY)
                // No arrangement makes room: the drop is refused before any
                // widget id is allocated, so cancelling costs nothing.
                val moves = WorkspaceGeometry.solveReorder(
                    model, page, target, prefs.gridCols, prefs.gridRows, emptySet()
                ) ?: run {
                    Toast.makeText(context, R.string.no_room_on_page, Toast.LENGTH_SHORT).show()
                    return false
                }
                host.bindWidget(payload.info, WidgetController.Target.Workspace(page, anchorX, anchorY, moves))
                return true
            }
            is DragPayload.NewShortcut -> {
                // As a widget from the sheet: the neighbours in the way move
                // aside once the row's result lands, nothing is added if its
                // flow is cancelled, and with no room the flow never starts.
                val target = iconRectAt(workspaceX, workspaceY, prefs.gridCols, prefs.gridRows)
                val moves = WorkspaceGeometry.solveReorder(
                    model, page, target, prefs.gridCols, prefs.gridRows, emptySet()
                ) ?: run {
                    Toast.makeText(context, R.string.no_room_on_page, Toast.LENGTH_SHORT).show()
                    return false
                }
                host.placeShortcut(
                    payload.target, ShortcutPlacer.DropCell(page, cellX, cellY, workspaceX, workspaceY, moves)
                )
                return true
            }
            is DragPayload.AppsAreaApp -> {
                // Out of the widget onto the page: an icon there, and out of
                // the grid it came from.
                val target = iconRectAt(workspaceX, workspaceY, prefs.gridCols, prefs.gridRows)
                val moves = WorkspaceGeometry.solveReorder(
                    model, page, target, prefs.gridCols, prefs.gridRows, emptySet()
                )
                if (moves == null && !pageHasRoom(model, page, target, 1, 1, emptySet())) {
                    Toast.makeText(context, R.string.no_room_on_page, Toast.LENGTH_SHORT).show()
                    return false
                }
                viewModel.addAppToWorkspace(
                    payload.app, page, cellX, cellY, workspaceX, workspaceY,
                    moves.orEmpty(), mergeFolders = false
                )
                com.supernova.launcher.features.AppsAreaWidgetProvider
                    .removeApp(context, payload.widgetId, areaApp(payload.app))
                return true
            }
        }
    }

    // ---- Apps-area widget drops -------------------------------------------

    // The apps-area widget host under a point on the page being dragged
    // over (the canvas is known from the hover): the host view and its item.
    private fun appsAreaHostAt(
        canvas: ViewGroup?,
        rawCellX: Float,
        rawCellY: Float
    ): Pair<com.supernova.launcher.widget.SupernovaWidgetHostView, LauncherItem>? {
        val page = canvas ?: return null
        val prefs = viewModel.state.value.prefs
        val px = rawCellX * page.width / max(1, prefs.gridCols)
        val py = rawCellY * page.height / max(1, prefs.gridRows)
        return (0 until page.childCount).firstNotNullOfOrNull { i ->
            val child = page.getChildAt(i)
            val host = child as? com.supernova.launcher.widget.SupernovaWidgetHostView
                ?: return@firstNotNullOfOrNull null
            if (!child.hasPointOnCanvas(px, py)) return@firstNotNullOfOrNull null
            val id = child.getTag(R.id.tag_item_id) as? String
            val item = id?.let { itemId ->
                viewModel.state.value.model.items.firstOrNull { it.id == itemId }
            }
            if (item != null && isAppsAreaItem(item)) host to item else null
        }
    }

    // A point in canvas pixels inside this view's box.
    private fun View.hasPointOnCanvas(x: Float, y: Float): Boolean =
        x >= left && x < right && y >= top && y < bottom

    private fun isAppsAreaItem(item: LauncherItem): Boolean =
        item.itemType == ItemType.WIDGET && item.appWidgetId != null &&
            item.widgetProvider?.startsWith(context.packageName) == true &&
            item.widgetProvider?.endsWith("AppsAreaWidgetProvider") == true

    // What a drop could put into an apps area: an app (from the drawer,
    // the home screen or another area). Widgets, folders and shortcut rows
    // don't go in.
    private fun canEnterArea(payload: DragPayload): Boolean = when (payload) {
        is DragPayload.AppsAreaApp, is DragPayload.DrawerApp -> true
        is DragPayload.ExistingItem -> viewModel.state.value.model.items
            .firstOrNull { it.id == payload.itemId }
            ?.let { it.itemType == ItemType.APP || it.itemType == ItemType.SHORTCUT } == true
        else -> false
    }

    private fun areaApp(app: LaunchableApp) =
        com.supernova.launcher.features.CarouselApp(app.packageName, app.className, app.label)

    // The cell index in the area's grid a point lands on: the same columns
    // and rows the provider lays the apps out on, with short last rows
    // (centred there) clamped onto a real app.
    private fun appsAreaIndexAt(host: View, widgetId: Int, rawCellX: Float, rawCellY: Float): Int {
        val apps = com.supernova.launcher.features.AppsAreaWidgetProvider.displayedApps(context, widgetId)
        if (apps.isEmpty()) return -1
        val canvas = reorderCanvas
        val prefs = viewModel.state.value.prefs
        val width = max(MIN_SIZE_PX, host.width)
        val height = max(MIN_SIZE_PX, host.height)
        val px = rawCellX * (canvas?.width ?: width) / max(1, prefs.gridCols)
        val py = rawCellY * (canvas?.height ?: height) / max(1, prefs.gridRows)
        val fx = ((px - host.left) / width).coerceIn(0f, BELOW_ONE)
        val fy = ((py - host.top) / height).coerceIn(0f, BELOW_ONE)
        val (cols, rows) = com.supernova.launcher.features.AppsAreaWidgetProvider
            .gridFor(apps.size, width.toFloat() / height)
        val col = (fx * cols).toInt().coerceIn(0, cols - 1)
        val row = (fy * rows).toInt().coerceIn(0, rows - 1)
        return (row * cols + col).coerceIn(0, apps.size - 1)
    }

    // A drop on an apps-area widget: true when it was taken.
    private fun handleAppsAreaDrop(
        host: View,
        item: LauncherItem,
        payload: DragPayload,
        rawCellX: Float,
        rawCellY: Float
    ): Boolean {
        val widgetId = item.appWidgetId ?: return false
        return when (payload) {
            is DragPayload.AppsAreaApp -> {
                if (payload.widgetId == widgetId) {
                    val to = appsAreaIndexAt(host, widgetId, rawCellX, rawCellY)
                    if (to >= 0 && to != payload.fromIndex) {
                        com.supernova.launcher.features.AppsAreaWidgetProvider
                            .moveDisplayedApp(context, widgetId, payload.fromIndex, to)
                    }
                } else {
                    // Another area's app: out of that one, into this one.
                    com.supernova.launcher.features.AppsAreaWidgetProvider
                        .addApp(context, widgetId, areaApp(payload.app))
                    com.supernova.launcher.features.AppsAreaWidgetProvider
                        .removeApp(context, payload.widgetId, areaApp(payload.app))
                }
                true
            }
            is DragPayload.DrawerApp -> {
                com.supernova.launcher.features.AppsAreaWidgetProvider
                    .addApp(context, widgetId, areaApp(payload.app))
                true
            }
            is DragPayload.ExistingItem -> {
                val moving = viewModel.state.value.model.items.firstOrNull { it.id == payload.itemId }
                val app = moving
                    ?.takeIf { it.itemType == ItemType.APP || it.itemType == ItemType.SHORTCUT }
                    ?.toLaunchableApp()
                if (app != null) {
                    com.supernova.launcher.features.AppsAreaWidgetProvider
                        .addApp(context, widgetId, areaApp(app))
                    viewModel.removeItem(payload.itemId)
                }
                app != null
            }
            else -> false
        }
    }

    // A soft swell on the apps area the drag would drop into, and back.
    private var areaHoverView: View? = null
    private fun showAreaHover(view: View?) {
        if (areaHoverView === view) return
        areaHoverView?.let { it.animate().scaleX(1f).scaleY(1f).setDuration(AREA_HOVER_MS).start() }
        areaHoverView = view
        view?.let { it.animate().scaleX(AREA_HOVER_SCALE).scaleY(AREA_HOVER_SCALE).setDuration(AREA_HOVER_MS).start() }
    }

    // Where a placed widget dropped here lands, in cells, keeping its size:
    // its top-left on the hovered cell, or with subgrid positioning on the
    // nearest half cell. rawCellX is the drop point, half a cell in from the
    // picture's top-left.
    private fun widgetDropRect(
        item: LauncherItem,
        cellX: Int,
        cellY: Int,
        rawCellX: Float,
        rawCellY: Float
    ): WorkspaceGeometry.CellRect {
        val prefs = viewModel.state.value.prefs
        val rect = WorkspaceGeometry.itemRect(item, prefs.gridCols, prefs.gridRows)
        val width = rect.right - rect.left
        val height = rect.bottom - rect.top
        fun anchor(cell: Int, raw: Float, size: Float, count: Int): Float {
            val most = (count - size).coerceAtLeast(0f)
            val start = if (prefs.subgrid) ((raw - HALF_CELL) * 2).roundToInt() / 2f else cell.toFloat()
            return start.coerceIn(0f, most)
        }
        val left = anchor(cellX, rawCellX, width, prefs.gridCols)
        val top = anchor(cellY, rawCellY, height, prefs.gridRows)
        return WorkspaceGeometry.CellRect(left, top, left + width, top + height)
    }

    // Whether a drop that can't push its neighbours aside still has a free
    // spot on the page: the repository then places it at the nearest one,
    // and refuses it only when there is none. Refused, the picture used to
    // settle into the occupied cell and vanish - a drawer app never added,
    // a moved icon popping back to where it was.
    private fun pageHasRoom(
        model: LauncherModel,
        page: Int,
        target: WorkspaceGeometry.CellRect,
        spanX: Int,
        spanY: Int,
        excludeIds: Set<String>
    ): Boolean {
        if (WorkspaceGeometry.allowPlacementOverlap) return true
        val prefs = viewModel.state.value.prefs
        return WorkspaceGeometry.nearestFreeCell(
            model, page, (target.left + target.right) / 2f, (target.top + target.bottom) / 2f,
            spanX, spanY, prefs.gridCols, prefs.gridRows, excludeIds
        ) != null
    }

    // Folder merge feedback: the icon the drop landed on swells for a beat.
    private fun pulseFolderTarget(page: Int, rawCellX: Float, rawCellY: Float, excludeId: String?) {
        val prefs = viewModel.state.value.prefs
        if (!Animations.enabled(prefs)) return
        val targetId = folderTargetId(page, rawCellX, rawCellY, excludeId) ?: return
        host.forEachWorkspaceIcon { _, view ->
            if (view.getTag(R.id.tag_item_id) != targetId) return@forEachWorkspaceIcon
            val duration = Animations.duration(prefs, FOLDER_PULSE_MS)
            view.animate().scaleX(FOLDER_PULSE_SCALE).scaleY(FOLDER_PULSE_SCALE).setDuration(duration)
                .withEndAction {
                    view.animate().scaleX(1f).scaleY(1f).setDuration(duration).start()
                }
                .start()
        }
    }

    // The whole cells a large icon dropped here takes: the square of its
    // span nearest the picture's centre (`rawCellX`, `rawCellY`), inside the
    // grid. Whole cells, subgrid or not, as a large icon is made on them.
    private fun largeIconRect(item: LauncherItem, rawCellX: Float, rawCellY: Float): WorkspaceGeometry.CellRect {
        val prefs = viewModel.state.value.prefs
        val left = (rawCellX - item.spanX / 2f).roundToInt().coerceIn(0, (prefs.gridCols - item.spanX).coerceAtLeast(0))
        val top = (rawCellY - item.spanY / 2f).roundToInt().coerceIn(0, (prefs.gridRows - item.spanY).coerceAtLeast(0))
        return WorkspaceGeometry.cellRect(left, top, item.spanX, item.spanY)
    }

    // The one-cell square an icon occupies when dropped at a normalized
    // position - the same rect WorkspaceGeometry.itemRect derives for it.
    private fun iconRectAt(workspaceX: Float, workspaceY: Float, cols: Int, rows: Int): WorkspaceGeometry.CellRect {
        val cx = workspaceX * cols
        val cy = workspaceY * rows
        return WorkspaceGeometry.CellRect(cx - HALF_CELL, cy - HALF_CELL, cx + HALF_CELL, cy + HALF_CELL)
    }

    // The centre-zone rule: hovering the middle of a folder-eligible item
    // still means "merge into a folder"; anywhere else means "make space".
    private fun folderHover(payload: DragPayload, page: Int, rawCellX: Float, rawCellY: Float): Boolean {
        val excludeId: String?
        when (payload) {
            is DragPayload.DrawerApp, is DragPayload.DrawerShortcut -> excludeId = null
            // A drawer folder makes a new home folder where it lands.
            is DragPayload.DrawerFolder -> return false
            is DragPayload.ExistingItem -> {
                val item = viewModel.state.value.model.items.firstOrNull { it.id == payload.itemId } ?: return false
                // A folder goes into another folder (#369), and makes none
                // with an icon.
                if (item.itemType != ItemType.APP && item.itemType != ItemType.SHORTCUT &&
                    item.itemType != ItemType.FOLDER
                ) {
                    return false
                }
                // A large icon makes room where it lands rather than a folder.
                if (item.isLargeIcon) return false
                excludeId = item.id
            }
            // Nor does a sheet's widget or shortcut row, still to be made,
            // nor an app out of an apps area.
            is DragPayload.NewWidget, is DragPayload.NewShortcut, is DragPayload.AppsAreaApp -> return false
        }
        return folderTargetId(page, rawCellX, rawCellY, excludeId) != null
    }

    // The item whose centre zone the hover is in, if the dragged one (by
    // excludeId) can go into a folder with it: any icon for an app or a
    // shortcut, a folder that isn't inside it for a folder.
    private fun folderTargetId(page: Int, rawCellX: Float, rawCellY: Float, excludeId: String?): String? {
        val prefs = viewModel.state.value.prefs
        val items = viewModel.state.value.model.items
        val moving = excludeId?.let { id -> items.firstOrNull { it.id == id } }
        fun joinable(other: LauncherItem) = moving?.itemType != ItemType.FOLDER ||
            other.itemType == ItemType.FOLDER && NestedFolders.canHold(items, other.id, moving)
        return items.firstOrNull { other ->
            other.container == ContainerType.WORKSPACE && other.page == page && other.id != excludeId &&
                other.itemType in FOLDER_TARGETS && joinable(other) &&
                run {
                    val r = WorkspaceGeometry.itemRect(other, prefs.gridCols, prefs.gridRows)
                    abs((r.left + r.right) / 2f - rawCellX) <= FOLDER_CENTER_ZONE &&
                        abs((r.top + r.bottom) / 2f - rawCellY) <= FOLDER_CENTER_ZONE
                }
        }?.id
    }

    // The rect a drop at this hover position would occupy, plus the dragged
    // item to exclude from collision - null when the payload can't reorder.
    override fun hoverTargetRect(
        payload: DragPayload,
        cellX: Int,
        cellY: Int,
        rawCellX: Float,
        rawCellY: Float
    ): Pair<WorkspaceGeometry.CellRect, Set<String>>? {
        val prefs = viewModel.state.value.prefs
        val cols = prefs.gridCols
        val rows = prefs.gridRows
        fun snappedIconRect(): WorkspaceGeometry.CellRect {
            // Mirrors the adapter's placement(): subgrid snaps to half-cell
            // centres, otherwise the drop centres on the hovered cell.
            fun snapped(raw: Float, cell: Int, count: Int): Float =
                if (prefs.subgrid) snapToHalfCell((raw / count).coerceIn(0f, 1f), count) else (cell + HALF_CELL) / count
            val wx = snapped(rawCellX, cellX, cols)
            val wy = snapped(rawCellY, cellY, rows)
            return iconRectAt(wx, wy, cols, rows)
        }
        fun widgetRect(spanX: Int, spanY: Int) = WorkspaceGeometry.cellRect(
            clampAnchor(cellX, spanX, cols), clampAnchor(cellY, spanY, rows), spanX, spanY
        )
        return when (payload) {
            is DragPayload.DrawerApp, is DragPayload.DrawerShortcut, is DragPayload.DrawerFolder,
            is DragPayload.NewShortcut -> snappedIconRect() to emptySet()
            is DragPayload.ExistingItem -> {
                val item = viewModel.state.value.model.items.firstOrNull { it.id == payload.itemId } ?: return null
                if (item.itemType == ItemType.WIDGET) {
                    widgetDropRect(item, cellX, cellY, rawCellX, rawCellY) to setOf(item.id)
                } else if (item.isLargeIcon) {
                    largeIconRect(item, rawCellX, rawCellY) to setOf(item.id)
                } else {
                    snappedIconRect() to setOf(item.id)
                }
            }
            is DragPayload.NewWidget -> widgetRect(payload.spanX, payload.spanY) to emptySet()
            // An app out of an apps area hovers like the icon it becomes.
            is DragPayload.AppsAreaApp -> snappedIconRect() to emptySet()
        }
    }

    override fun onDragOverWorkspace(
        payload: DragPayload,
        page: Int,
        canvas: ViewGroup,
        cellWidth: Int,
        cellHeight: Int,
        cellX: Int,
        cellY: Int,
        rawCellX: Float,
        rawCellY: Float
    ) {
        if (viewModel.state.value.prefs.desktopLocked) return
        // Over an apps area with something that goes in: the area swells and
        // no neighbour is shifted (the drop lands in the grid, not between
        // cells).
        val area = appsAreaHostAt(canvas, rawCellX, rawCellY)
        if (area != null && canEnterArea(payload)) {
            pendingReorder?.let(reorderHandler::removeCallbacks)
            pendingReorder = null
            reorderHoverKey = null
            if (reorderCanvas !== canvas) previewReorder(emptyMap())
            reorderCanvas = canvas
            showAreaHover(area.first)
            return
        }
        showAreaHover(null)
        val (target, exclude) = hoverTargetRect(payload, cellX, cellY, rawCellX, rawCellY) ?: return
        val folder = folderHover(payload, page, rawCellX, rawCellY)
        val key = ReorderHoverKey(canvas, page, target.left, target.top, folder)
        if (key == reorderHoverKey) return
        pendingReorder?.let(reorderHandler::removeCallbacks)
        pendingReorder = null
        if (reorderCanvas !== canvas) previewReorder(emptyMap())
        reorderHoverKey = key
        reorderCanvas = canvas
        reorderCellW = cellWidth
        reorderCellH = cellHeight
        if (folder) {
            previewReorder(emptyMap())
            return
        }
        val run = Runnable {
            val prefs = viewModel.state.value.prefs
            val moves = WorkspaceGeometry.solveReorder(
                viewModel.state.value.model, page, target, prefs.gridCols, prefs.gridRows, exclude
            )
            previewReorder(moves.orEmpty().associate { it.itemId to (it.dCellX to it.dCellY) })
        }
        pendingReorder = run
        reorderHandler.postDelayed(run, REORDER_HOVER_DELAY_MS)
    }

    override fun cancelReorderPreview(animate: Boolean) {
        pendingReorder?.let(reorderHandler::removeCallbacks)
        pendingReorder = null
        reorderHoverKey = null
        previewReorder(emptyMap(), animate)
        reorderCanvas = null
    }

    // Shifts the hovered page's children by cell deltas (empty map reverts).
    // Only the translation moves; the model stays untouched until the drop.
    // Deltas are applied RELATIVE to each child's resting translation, the
    // base captured the first time the preview moves it. The canvas lays
    // icons out on their point and widgets on their cells, so that rest is
    // zero after a bind - but the base, not zero, is what a revert returns to.
    private fun previewReorder(offsets: Map<String, Pair<Int, Int>>, animate: Boolean = true) {
        val canvas = reorderCanvas ?: return
        val useAnim = animate && Animations.enabled(viewModel.state.value.prefs)
        for (i in 0 until canvas.childCount) {
            val child = canvas.getChildAt(i)
            val id = child.getTag(R.id.tag_item_id) as? String ?: continue
            val delta = offsets[id]
            val storedBase = child.getTag(R.id.tag_preview_base) as? PointF
            // Never touched by the preview and not shifting now: leave it
            // alone rather than trusting translation zero to be its home.
            if (delta == null && storedBase == null) continue
            val base = storedBase
                ?: PointF(child.translationX, child.translationY).also { child.setTag(R.id.tag_preview_base, it) }
            val tx = base.x + (delta?.first ?: 0) * reorderCellW.toFloat()
            val ty = base.y + (delta?.second ?: 0) * reorderCellH.toFloat()
            if (child.translationX == tx && child.translationY == ty) continue
            if (useAnim) {
                child.animate().translationX(tx).translationY(ty)
                    .setDuration(Animations.duration(viewModel.state.value.prefs, REORDER_ANIM_MS))
                    .setInterpolator(reorderInterpolator)
                    .start()
            } else {
                child.animate().cancel()
                child.translationX = tx
                child.translationY = ty
            }
        }
    }

    private companion object {
        // Reorder: how long a drag must hover one spot before items move
        // aside, how fast they slide, and how large the folder-merge centre
        // zone of an icon is (in cells, each side of the centre).
        const val REORDER_HOVER_DELAY_MS = 250L
        const val REORDER_ANIM_MS = 180L
        const val FOLDER_CENTER_ZONE = 0.35f
        const val FOLDER_PULSE_SCALE = 1.18f
        const val FOLDER_PULSE_MS = 90L

        // An icon's point is its centre, half a cell in from its cell's edge.
        const val HALF_CELL = 0.5f

        // Material fast-out-slow-in, as control points.
        const val EASE_OUT_X = 0.4f
        const val EASE_IN_X = 0.2f

        // What an icon dropped on its middle joins, or makes a folder with.
        val FOLDER_TARGETS = setOf(ItemType.APP, ItemType.SHORTCUT, ItemType.FOLDER)

        // How far and how fast an apps area swells under a drag that could
        // drop into it.
        const val AREA_HOVER_SCALE = 1.04f
        const val AREA_HOVER_MS = 120L

        // Sizes that can't be zero (a view before its first layout, and the
        // fraction ceiling that keeps a point off the next cell).
        const val MIN_SIZE_PX = 1
        const val BELOW_ONE = 0.9999f
    }
}
