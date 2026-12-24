package com.supernova.launcher.widget

import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentSender
import android.graphics.Outline
import android.os.Bundle
import android.text.TextUtils
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import com.supernova.launcher.ui.PendingStarts
import android.widget.TextView
import java.util.Collections
import java.util.WeakHashMap
import kotlin.math.abs

// Host returning our own host-view subclass so every created widget gets the
// corner clip and the long-press interception.
class SupernovaWidgetHost(context: Context, hostId: Int) : AppWidgetHost(context, hostId) {

    companion object {
        // The launcher's one host id. Shared with SettingsActivity's reset flow
        // and PinRequestActivity, which free or allocate widget ids through a
        // host addressed by this same id.
        const val HOST_ID = 0xBEE
    }
    override fun onCreateView(
        context: Context,
        appWidgetId: Int,
        appWidget: AppWidgetProviderInfo?
    ): AppWidgetHostView = SupernovaWidgetHostView(WidgetClickContext(context))
}

// The context every hosted widget's content sees. A widget click - a plain
// button, or a list row's fill-in on its template - is started by the
// framework through the clicked view's context, which wraps this one, with
// options that no longer pass the launcher's right to start activities on
// Android 17: the tap then did nothing, though scrolling still worked (#519).
// The public API has no click handler for a host to set, so the options are
// completed here instead.
private class WidgetClickContext(base: Context) : ContextWrapper(base) {
    override fun startIntentSender(
        intent: IntentSender,
        fillInIntent: Intent?,
        flagsMask: Int,
        flagsValues: Int,
        extraFlags: Int
    ) = startIntentSender(intent, fillInIntent, flagsMask, flagsValues, extraFlags, null)

    override fun startIntentSender(
        intent: IntentSender,
        fillInIntent: Intent?,
        flagsMask: Int,
        flagsValues: Int,
        extraFlags: Int,
        options: Bundle?
    ) = super.startIntentSender(
        intent, fillInIntent, flagsMask, flagsValues, extraFlags, PendingStarts.widgetOptions(options)
    )
}

// Jobs the stock AppWidgetHostView can't do:
//
// 1. Corner clip that survives updates. On API 31+ the framework re-runs its
//    own rounded-corner enforcement on every RemoteViews apply, replacing any
//    outline set once at creation - so the radius is re-asserted after every
//    update instead.
// 2. Long-press through interactive widgets. List/button children consume the
//    touch stream, so a listener on the host never fires; a timeout watcher on
//    the intercept pass performs the long-click and then steals the stream
//    (the children receive a cancel), mirroring Launcher3's helper.
// 3. Reporting when the hosted content is driving the gesture, so the home
//    swipe gestures can stay off a widget the user is scrolling.
class SupernovaWidgetHostView(context: Context) : AppWidgetHostView(context) {

    init {
        // The framework insets widget content with a default padding, which
        // parks the drawn card well inside the host - the corner clip at the
        // host bounds then never reaches visible pixels. The launcher supplies
        // its own spacing (the widgetPadding pref), so the host stays
        // edge-to-edge.
        setPadding(0, 0, 0, 0)
        // 4. Scrolling text. A widget's marquee runs only while its TextView
        //    holds focus (RemoteViews can't select it), and the launcher's
        //    window has one focus: a page change, the drawer search or a
        //    re-attach took it away and the text stopped at "..." (#325).
        //    Selected also runs a marquee, and every widget's can at once,
        //    so each marquee TextView that took focus (see requestChildFocus)
        //    is selected whenever content lands (applies may finish later,
        //    on the inflation executor), and selected again after a
        //    re-attach, which stops a running one. Marquee text that never
        //    asked for focus stays at "...", as in any other host (#370).
        setOnHierarchyChangeListener(object : OnHierarchyChangeListener {
            override fun onChildViewAdded(parent: View?, child: View?) {
                post {
                    WidgetMarquees.select(this@SupernovaWidgetHostView, marqueeHolders, restart = false)
                }
            }

            override fun onChildViewRemoved(parent: View?, child: View?) = Unit
        })
        addOnAttachStateChangeListener(object : OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                post { WidgetMarquees.select(v, marqueeHolders, restart = true) }
            }

            override fun onViewDetachedFromWindow(v: View) = Unit
        })
    }

    // Marquee TextViews that took focus in this widget: the ones a widget
    // marks with <requestFocus/>, which hold focus (and scroll) in a stock
    // host. A request made during inflation reaches here when the focused
    // view is added, before onChildViewAdded; list rows bubble up the same
    // way. Weak, so replaced content drops out.
    private val marqueeHolders: MutableSet<TextView> = Collections.newSetFromMap(WeakHashMap())

    override fun requestChildFocus(child: View?, focused: View?) {
        if (focused is TextView && focused.ellipsize == TextUtils.TruncateAt.MARQUEE) {
            marqueeHolders.add(focused)
        }
        super.requestChildFocus(child, focused)
    }

    var cornerRadiusPx: Float = 0f
        set(value) {
            if (field == value) return
            field = value
            applyCornerClip()
        }

    // A "Fullscreen" card's widget is the whole screen, which has no
    // corners to round: the launcher pins a square outline and keeps the
    // framework's own rounding out, the way a chosen radius does.
    var squareCorners: Boolean = false
        set(value) {
            field = value
            applyCornerClip()
        }

    // How far inside its own bounds a fullscreen widget is drawn, and how
    // round, while the page it fills is pulled down: it takes the gaps a
    // card has as it comes down and gives them back as it snaps to the
    // screen again. A clip, not a layout, so every frame of the pull is
    // cheap.
    data class CardInset(val x: Float = 0f, val y: Float = 0f, val radius: Float = 0f) {
        val inUse: Boolean get() = x > 0f || y > 0f || radius > 0f
    }

    var cardInset: CardInset = CardInset()
        set(value) {
            if (field == value) return
            val was = field
            field = value
            // The inset carries its own radius while it lasts; the card's
            // own (WidgetController's, from the user's setting) is left
            // alone, so a card that stops being fullscreen keeps it.
            if (was.inUse != value.inUse) applyCornerClip() else invalidateOutline()
        }

    private val outline = object : ViewOutlineProvider() {
        override fun getOutline(view: View, outline: Outline) {
            val inset = cardInset
            val radius = when {
                inset.inUse -> inset.radius
                squareCorners -> 0f
                else -> cornerRadiusPx
            }
            outline.setRoundRect(
                inset.x.toInt(), inset.y.toInt(),
                (view.width - inset.x).toInt(), (view.height - inset.y).toInt(),
                radius
            )
        }
    }

    // The S+ host applies RemoteViews asynchronously and finishes each apply
    // by installing or resetting its own corner enforcement through these two
    // public setters - long after any synchronous re-assertion. While the
    // launcher owns a radius, competing writes are ignored.
    override fun setOutlineProvider(provider: ViewOutlineProvider?) {
        if (pinned && provider !== outline) return
        super.setOutlineProvider(provider)
    }

    override fun setClipToOutline(clip: Boolean) {
        if (pinned && !clip) return
        super.setClipToOutline(clip)
    }

    override fun setAppWidget(appWidgetId: Int, info: AppWidgetProviderInfo?) {
        super.setAppWidget(appWidgetId, info)
        // setAppWidget is where the framework applies its default padding.
        setPadding(0, 0, 0, 0)
        applyCornerClip()
    }

    // The launcher owns the shape: a radius it was given, or the square
    // of a full-page widget. Always - a widget with no radius set is
    // square, not the framework's own default rounding, so the corner
    // setting means the same thing on every phone and every widget (and a
    // widget's own rounded plate is never cut by a smaller clip: the
    // Strata widgets draw square plates and take their shape from here).
    private val pinned: Boolean get() = true

    private fun applyCornerClip() {
        if (pinned) {
            super.setOutlineProvider(outline)
            super.setClipToOutline(true)
            invalidateOutline()
        } else {
            super.setOutlineProvider(ViewOutlineProvider.BACKGROUND)
            super.setClipToOutline(false)
        }
    }

    private var longPressFired = false
    private var downX = 0f
    private var downY = 0f
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val longPressCheck = Runnable {
        if (parent != null && hasWindowFocus() && !longPressFired) {
            longPressFired = performLongClick()
        }
    }

    // Carousel swipe: a horizontal fling on the carousel widget steps its
    // pages by the fling's speed (a fast swipe flies through several).
    // The host sees the stream before the widget's children, so stealing
    // it here keeps taps (open the centre app) working untouched.
    private var carDownX = 0f
    private var carDownY = 0f
    private var carStealing = false
    private var carVelocity: android.view.VelocityTracker? = null

    private fun isCarouselWidget(): Boolean = runCatching {
        val info = android.appwidget.AppWidgetManager.getInstance(context)
            .getAppWidgetInfo(appWidgetId)
        info?.provider?.packageName == context.packageName &&
            info.provider.className.endsWith("CarouselWidgetProvider")
    }.getOrDefault(false)

    private fun carMaxDrag(): Float =
        120f * context.resources.displayMetrics.density

    // Fling momentum: a quick swipe sets the carousel running, stepping
    // on and on with growing pauses until it runs out of steam. Any new
    // touch stops it at once.
    private var momentumDir = 0
    private var momentumLeft = 0
    private val momentumTick = object : Runnable {
        override fun run() {
            if (momentumLeft <= 0 || momentumDir == 0) return
            com.supernova.launcher.features.CarouselWidgetProvider.stepBy(context, momentumDir, 1)
            momentumLeft--
            if (momentumLeft > 0) {
                postDelayed(this, 100L + (16 - momentumLeft) * 14L)
            } else {
                momentumDir = 0
            }
        }
    }

    private fun stopMomentum() {
        momentumLeft = 0
        momentumDir = 0
        removeCallbacks(momentumTick)
    }

    private fun finishCarouselSwipe(step: Boolean) {
        carVelocity?.computeCurrentVelocity(1000)
        val vx = carVelocity?.xVelocity ?: 0f
        val dx = translationX
        carVelocity?.recycle()
        carVelocity = null
        carStealing = false
        animate().translationX(0f).setDuration(180).start()
        if (!step) return
        val density = context.resources.displayMetrics.density
        val distSteps = if (abs(dx) > 56f * density) 1 else 0
        // How much run the fling buys: a quick flick circles on for up to
        // sixteen apps, easing out; a slow drag just steps once.
        val speedSteps = (abs(vx) / 450f).toInt().coerceIn(0, 16)
        val steps = maxOf(distSteps, speedSteps)
        if (steps == 0) return
        // Finger leftwards (or flung left) goes to the next app.
        val dir = if (vx < -60f || (abs(vx) <= 60f && dx < 0f)) 1 else -1
        stopMomentum()
        com.supernova.launcher.features.CarouselWidgetProvider.stepBy(context, dir, 1)
        if (steps > 1) {
            momentumDir = dir
            momentumLeft = steps - 1
            postDelayed(momentumTick, 100)
        }
    }

    // Apps-area rearrange: hold an app inside the widget, then move it
    // around; letting go puts it in that app's place (the saved order
    // changes, the others keep theirs).
    private var appsDownRawX = 0f
    private var appsDownRawY = 0f
    private var appsCurRawX = 0f
    private var appsCurRawY = 0f
    private var appsStealing = false
    private var appsDragCell: View? = null
    private var appsDragFrom = -1
    private var appsUnclipped: List<Pair<ViewGroup, Boolean>> = emptyList()

    private fun isAppsAreaWidget(): Boolean = runCatching {
        val info = android.appwidget.AppWidgetManager.getInstance(context)
            .getAppWidgetInfo(appWidgetId)
        info?.provider?.packageName == context.packageName &&
            info.provider.className.endsWith("AppsAreaWidgetProvider")
    }.getOrDefault(false)

    private fun appsAreaCells(): List<View> {
        val rows = findViewById<ViewGroup>(com.supernova.launcher.R.id.widget_apps_area_rows)
            ?: return emptyList()
        val cells = mutableListOf<View>()
        for (r in 0 until rows.childCount) {
            val row = rows.getChildAt(r) as? ViewGroup ?: continue
            for (c in 0 until row.childCount) {
                val cell = row.getChildAt(c)
                // Only real app cells: the spacers padding a short last row
                // are not drop targets.
                if (cell.id == com.supernova.launcher.R.id.widget_apps_area_cell) cells.add(cell)
            }
        }
        return cells
    }

    // Whether a point on the screen is inside this view.
    private fun View.hasPointOnScreen(x: Float, y: Float): Boolean {
        val loc = IntArray(2)
        getLocationOnScreen(loc)
        return x >= loc[0] && x < loc[0] + width && y >= loc[1] && y < loc[1] + height
    }

    private fun cellIndexAt(rawX: Float, rawY: Float, cells: List<View>): Int =
        cells.indexOfFirst { it.hasPointOnScreen(rawX, rawY) }

    // The launcher's side of an apps-area app: a hold on one opens its menu
    // and arms a drag (out to the home screen, or back into the grid), and
    // the widget itself no longer moves the app around by touch. Null in
    // hosts with no launcher behind them (then the widget's own drag runs).
    var appsAreaHold: ((widgetId: Int, app: com.supernova.launcher.features.CarouselApp,
        index: Int, cell: View) -> Unit)? = null

    // A hold the launcher took: the rest of that stream stays the host's, so
    // the cell's own tap never fires under the menu.
    private var appsHoldTaken = false

    private val appsPickup = Runnable {
        if (appsStealing) return@Runnable
        val slop = touchSlop * 2
        if (abs(appsCurRawX - appsDownRawX) > slop || abs(appsCurRawY - appsDownRawY) > slop) {
            return@Runnable
        }
        val cells = appsAreaCells()
        val index = cellIndexAt(appsDownRawX, appsDownRawY, cells)
        val cell = cells.getOrNull(index) ?: return@Runnable
        // The launcher takes it: its menu shows at once, and moving the
        // finger turns that into a real drag (its dispatch sees the events
        // before the widget's children do). The stream is spent either way:
        // the cell's own tap must not fire under the menu on the lift.
        appsAreaHold?.let { hold ->
            val app = com.supernova.launcher.features.AppsAreaWidgetProvider
                .displayedApps(context, appWidgetId).getOrNull(index) ?: return@Runnable
            removeCallbacks(longPressCheck)
            appsHoldTaken = true
            hold(appWidgetId, app, index, cell)
            return@Runnable
        }
        appsDragCell = cell
        appsDragFrom = index
        appsStealing = true
        // Ours now: the widget's own long-press menu stays out of it.
        removeCallbacks(longPressCheck)
        // The dragged cell must draw outside its row while it travels.
        val unclipped = mutableListOf<Pair<ViewGroup, Boolean>>()
        var parent = cell.parent as? ViewGroup
        while (parent != null && parent !== this) {
            unclipped.add(parent to parent.clipChildren)
            parent.clipChildren = false
            parent = parent.parent as? ViewGroup
        }
        appsUnclipped = unclipped
        // On top of its row, and the row on top of the rows after it, so
        // the dragged app is never drawn under a neighbour.
        (cell.parent as? ViewGroup)?.let { row ->
            row.bringChildToFront(cell)
            (row.parent as? ViewGroup)?.bringChildToFront(row)
        }
        cell.scaleX = APPS_DRAG_SCALE
        cell.scaleY = APPS_DRAG_SCALE
    }

    private fun finishAppsDrag(step: Boolean) {
        val cell = appsDragCell
        appsStealing = false
        appsDragCell = null
        val from = appsDragFrom
        appsDragFrom = -1
        var to = -1
        if (step && cell != null && from >= 0) {
            val loc = IntArray(2)
            cell.getLocationOnScreen(loc)
            val cx = loc[0] + cell.width / 2f
            val cy = loc[1] + cell.height / 2f
            to = appsAreaCells().indexOfFirst { other ->
                other !== cell && other.hasPointOnScreen(cx, cy)
            }
        }
        if (cell != null) {
            cell.translationX = 0f
            cell.translationY = 0f
            cell.scaleX = 1f
            cell.scaleY = 1f
        }
        appsUnclipped.forEach { (group, clipped) -> group.clipChildren = clipped }
        appsUnclipped = emptyList()
        if (to >= 0 && to != from) {
            com.supernova.launcher.features.AppsAreaWidgetProvider
                .moveDisplayedApp(context, appWidgetId, from, to)
        }
        com.supernova.launcher.features.AppsAreaWidgetProvider.refresh(context, appWidgetId)
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // A fresh touch stops a momentum run dead (and is spent
                // doing it, so it does not also open the app).
                if (momentumLeft > 0 && isCarouselWidget()) {
                    stopMomentum()
                    return true
                }
                longPressFired = false
                appsHoldTaken = false
                contentOwnsTouch = hasScrollableContent()
                downX = ev.x
                downY = ev.y
                if (isCarouselWidget()) {
                    carDownX = ev.x
                    carDownY = ev.y
                    carVelocity?.recycle()
                    carVelocity = android.view.VelocityTracker.obtain().also { it.addMovement(ev) }
                }
                appsAreaDown(ev)
                postDelayed(longPressCheck, ViewConfiguration.getLongPressTimeout().toLong())
            }
            MotionEvent.ACTION_MOVE -> {
                if (appsAreaMove(ev)) return true
                if (abs(ev.x - downX) > touchSlop || abs(ev.y - downY) > touchSlop) {
                    removeCallbacks(longPressCheck)
                }
                if (carVelocity != null) {
                    carVelocity?.addMovement(ev)
                    val dx = ev.x - carDownX
                    val dy = ev.y - carDownY
                    if (!carStealing && abs(dx) > touchSlop * 2 && abs(dx) > abs(dy) * 1.4f) {
                        carStealing = true
                    }
                    if (carStealing) {
                        translationX = (dx * 0.35f).coerceIn(-carMaxDrag(), carMaxDrag())
                        return true
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPressCheck)
                removeCallbacks(appsPickup)
                carVelocity?.recycle()
                carVelocity = null
            }
        }
        return longPressFired || carStealing || appsStealing || appsHoldTaken
    }

    // The apps-area pieces of the touch stream: a hold starts the lift,
    // later moves drag it, a lift finishes it (see appsPickup above).
    private fun appsAreaDown(ev: MotionEvent) {
        if (!isAppsAreaWidget()) return
        appsDownRawX = ev.rawX
        appsDownRawY = ev.rawY
        appsCurRawX = ev.rawX
        appsCurRawY = ev.rawY
        removeCallbacks(appsPickup)
        postDelayed(appsPickup, APPS_PICKUP_MS)
    }

    private fun appsAreaMove(ev: MotionEvent): Boolean {
        appsCurRawX = ev.rawX
        appsCurRawY = ev.rawY
        if (!appsStealing) return false
        appsDragCell?.let { cell ->
            cell.translationX = ev.rawX - appsDownRawX
            cell.translationY = ev.rawY - appsDownRawY
        }
        return true
    }

    // The carousel's side of the touch stream once a swipe is being stolen.
    private fun carouselDragTouch(ev: MotionEvent) {
        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                carVelocity?.addMovement(ev)
                val dx = ev.x - carDownX
                translationX = (dx * 0.35f).coerceIn(-carMaxDrag(), carMaxDrag())
            }
            MotionEvent.ACTION_UP -> finishCarouselSwipe(step = true)
            MotionEvent.ACTION_CANCEL -> finishCarouselSwipe(step = false)
        }
    }

    // The apps area's side of it: the lifted app follows the finger, and a
    // lift settles it.
    private fun appsAreaDragTouch(ev: MotionEvent) {
        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> appsDragCell?.let { cell ->
                cell.translationX = ev.rawX - appsDownRawX
                cell.translationY = ev.rawY - appsDownRawY
            }
            MotionEvent.ACTION_UP -> finishAppsDrag(step = true)
            MotionEvent.ACTION_CANCEL -> finishAppsDrag(step = false)
        }
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        when {
            appsStealing -> appsAreaDragTouch(ev)
            carStealing -> carouselDragTouch(ev)
            else -> onWidgetTouch(ev)
        }
        // Consume the stolen stream so an intercepted gesture doesn't fall
        // through to the workspace beneath the widget.
        return true
    }

    private fun onWidgetTouch(ev: MotionEvent) {
        when (ev.actionMasked) {
            // A press no child took comes here directly, past the intercept
            // above, so the slop check has to be made here too: without it a
            // slow swipe starting on a bare part of a widget opened the
            // widget's menu part way and picked the widget up.
            MotionEvent.ACTION_MOVE ->
                if (abs(ev.x - downX) > touchSlop || abs(ev.y - downY) > touchSlop) {
                    removeCallbacks(longPressCheck)
                }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPressCheck)
                longPressFired = false
            }
        }
    }

    // True while the hosted content is driving the current gesture: either it
    // could already scroll where the finger landed, or a child asked its
    // parents to stop intercepting - what AbsListView, ScrollView and the
    // stack/flipper widgets all do the moment they start moving. The launcher
    // reads this so a scroll inside a widget isn't also read as a home swipe
    // (see LauncherActivity.trackWidgetScroll).
    var contentOwnsTouch = false
        private set

    override fun requestDisallowInterceptTouchEvent(disallowIntercept: Boolean) {
        // Requests bubble up from any depth, so this covers grandchildren too.
        if (disallowIntercept) contentOwnsTouch = true
        super.requestDisallowInterceptTouchEvent(disallowIntercept)
    }

    // Scrollable content announces itself up front, before the finger has
    // moved far enough for anything to claim the stream.
    fun hasScrollableContent(): Boolean = scrollsVertically(this)

    override fun onDetachedFromWindow() {
        // Leaving the screen stops a carousel momentum run with it.
        stopMomentum()
        super.onDetachedFromWindow()
    }

    // The workspace pager calls this on children when it takes over the
    // gesture for a page swipe.
    override fun cancelLongPress() {
        super.cancelLongPress()
        removeCallbacks(longPressCheck)
        longPressFired = false
    }

    private companion object {
        // How long an app in the apps area is held before it lifts.
        const val APPS_PICKUP_MS = 380L
        // How much a lifted app grows while it is dragged.
        const val APPS_DRAG_SCALE = 1.15f
    }
}

private fun scrollsVertically(view: View): Boolean =
    view.canScrollVertically(1) || view.canScrollVertically(-1) ||
        view is ViewGroup && (0 until view.childCount).any { i ->
            val child = view.getChildAt(i)
            child.visibility == View.VISIBLE && scrollsVertically(child)
        }

// Keeps the marquees of a widget's focus-taking TextViews running by
// selecting them.
private object WidgetMarquees {
    fun select(view: View, holders: Set<TextView>, restart: Boolean) {
        if (view is TextView) {
            if (view in holders && view.ellipsize == TextUtils.TruncateAt.MARQUEE) {
                if (restart && view.isSelected) view.isSelected = false
                view.isSelected = true
            }
            return
        }
        if (view !is ViewGroup) return
        for (i in 0 until view.childCount) select(view.getChildAt(i), holders, restart)
    }
}
