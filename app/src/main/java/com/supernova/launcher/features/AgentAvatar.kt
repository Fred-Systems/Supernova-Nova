package com.supernova.launcher.features

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.provider.Settings
import android.util.AttributeSet
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// What the agent is doing right now, mirrored by the avatar. Driven by the
// real lifecycle (busy flow, agent steps, confirmations, completions),
// never by timers pretending work is happening.
enum class AvatarState { IDLE, THINKING, TOOL, WORKING, RESPONDING, COMPLETED, ERROR }

// The assistant's one avatar view, used everywhere the agent's face shows
// (chat header, per-message rows, pickers): the DiceBear artwork when one
// is chosen (the default for new users), the built-in drawn styles behind
// it otherwise, and a light animation layer on top that reflects the
// agent state. Artwork animations are view transforms only, so any
// DiceBear style animates the same way; reduced-motion users (system
// animator duration scale 0) get a still avatar.
class AgentAvatarView(context: Context, attrs: AttributeSet? = null) : FrameLayout(context, attrs) {

    private val builtin = NovaAvatarView(context)
    private val image = ImageView(context).apply {
        scaleType = ImageView.ScaleType.FIT_CENTER
        visibility = View.GONE
    }

    init {
        clipChildren = false
        addView(builtin, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(image, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    // Pass-throughs to the built-in renderer (name shown in its drawing,
    // its accent, and the CUSTOM builder's parts).
    var name: String
        get() = builtin.name
        set(value) { builtin.name = value }

    var accentColor: Int
        get() = builtin.accentColor
        set(value) { builtin.accentColor = value }

    var customParams: NovaAvatarView.AvatarParams?
        get() = builtin.customParams
        set(value) { builtin.customParams = value }

    // Small per-message avatars turn animation off (dozens of animating
    // views would make the chat heavy); the header avatar animates.
    var animate: Boolean = true
        set(value) {
            field = value
            builtin.animate = value
            if (value) applyState(state) else animator.stop()
        }

    var working: Boolean
        get() = state == AvatarState.THINKING || state == AvatarState.TOOL ||
            state == AvatarState.WORKING
        set(value) {
            when {
                value && state == AvatarState.IDLE -> state = AvatarState.THINKING
                !value && state == AvatarState.THINKING -> state = AvatarState.IDLE
            }
        }

    var state: AvatarState = AvatarState.IDLE
        set(value) {
            field = value
            applyState(value)
        }

    // A little hop, as the built-in avatar has always had on tap.
    fun jump() {
        builtin.jump()
        if (animate) animator.hop()
    }

    private var loadGeneration = 0
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // Shows a built-in style (the Avatar Options choices).
    fun showBuiltin(style: String) {
        loadGeneration++
        image.visibility = View.GONE
        builtin.visibility = View.VISIBLE
        builtin.style = style
    }

    // Shows a DiceBear config, fetching its render when needed. A failed
    // fetch (offline) falls back to the built-in style so the agent never
    // loses its face.
    fun showDiceBear(config: DiceBearConfig) {
        val generation = ++loadGeneration
        builtin.visibility = View.GONE
        image.visibility = View.VISIBLE
        image.setImageBitmap(null)
        scope.launch {
            val bitmap = withContext(Dispatchers.IO) {
                DiceBear.fetchBitmap(context, config)
            }
            post {
                if (generation != loadGeneration) return@post
                if (bitmap != null) {
                    image.setImageBitmap(bitmap)
                } else {
                    showBuiltin(FeatureStore.avatarStyle(context))
                }
            }
        }
    }

    // The avatar as stored: a saved DiceBear config wins (except a CUSTOM
    // builder avatar, which saves over it), then an explicit built-in
    // choice, then — new users — a generated DiceBear default.
    fun applyCurrent(context: Context) {
        val style = FeatureStore.avatarStyle(context)
        val dice = FeatureStore.diceBearConfig(context)
        when {
            style.equals("CUSTOM", true) -> showBuiltin(style)
            dice != null -> showDiceBear(dice)
            FeatureStore.hasExplicitAvatarChoice(context) -> showBuiltin(style)
            else -> showDiceBear(FeatureStore.diceBearDefault(context))
        }
    }

    // -- State animation -----------------------------------------------------

    private val animator = AvatarAnimator(
        target = this,
        onSettled = {
            if (state == AvatarState.COMPLETED || state == AvatarState.ERROR) {
                state = AvatarState.IDLE
            }
        }
    )

    private fun applyState(value: AvatarState) {
        // The built-in renderer's own pulse follows busy-ness either way.
        builtin.working = value == AvatarState.THINKING || value == AvatarState.TOOL ||
            value == AvatarState.WORKING || value == AvatarState.RESPONDING
        if (value == AvatarState.COMPLETED || value == AvatarState.ERROR) {
            animator.oneShot(value)
        } else {
            animator.loop(value)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (animate) applyState(state)
    }

    override fun onDetachedFromWindow() {
        animator.stop()
        super.onDetachedFromWindow()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val defaultPx = (DEFAULT_SIZE_DP * resources.displayMetrics.density).toInt()
        setMeasuredDimension(resolveSize(defaultPx, widthMeasureSpec), resolveSize(defaultPx, heightMeasureSpec))
    }

    companion object {
        private const val DEFAULT_SIZE_DP = 56
    }
}

// The transforms behind AgentAvatarView's states: one endless gentle loop
// per working state (float, breathe, tilt), one-shot hop/shake for the
// settling states. Reduced-motion (system animator scale 0) stays still.
private class AvatarAnimator(
    private val target: AgentAvatarView,
    private val onSettled: () -> Unit
) {

    private var loop: ValueAnimator? = null
    private var oneShot: Animator? = null

    private fun reducedMotion(): Boolean =
        Settings.Global.getInt(
            target.context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1
        ) == 0

    private fun density(): Float = target.resources.displayMetrics.density

    fun stop() {
        loop?.cancel()
        loop = null
        oneShot?.cancel()
        oneShot = null
        target.translationX = 0f
        target.translationY = 0f
        target.scaleX = 1f
        target.scaleY = 1f
        target.rotation = 0f
    }

    fun loop(state: AvatarState) {
        stop()
        if (reducedMotion()) return
        val params = when (state) {
            AvatarState.THINKING -> Loop(THINKING_PERIOD_MS, THINKING_AMPLITUDE_DP, THINKING_SCALE, THINKING_TILT_DEG)
            AvatarState.TOOL -> Loop(TOOL_PERIOD_MS, TOOL_AMPLITUDE_DP, TOOL_SCALE, 0f)
            AvatarState.WORKING -> Loop(WORKING_PERIOD_MS, WORKING_AMPLITUDE_DP, WORKING_SCALE, WORKING_TILT_DEG)
            AvatarState.RESPONDING -> Loop(RESPONDING_PERIOD_MS, RESPONDING_AMPLITUDE_DP, RESPONDING_SCALE, 0f)
            else -> Loop(IDLE_PERIOD_MS, IDLE_AMPLITUDE_DP, IDLE_SCALE, 0f)
        }
        val ampPx = params.amplitudeDp * density()
        loop = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = params.periodMs
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener { animation ->
                val v = animation.animatedValue as Float
                target.translationY = ampPx * v
                val scale = 1f + params.scaleAmp * v
                target.scaleX = scale
                target.scaleY = scale
                target.rotation = params.tiltDeg * (2f * v - 1f)
            }
            start()
        }
    }

    fun oneShot(state: AvatarState) {
        stop()
        if (reducedMotion()) {
            onSettled()
            return
        }
        oneShot = if (state == AvatarState.ERROR) {
            shake()
        } else {
            hop()
        }
    }

    // Completion: one happy hop, then settle (onSettled returns to idle).
    fun hop(): Animator {
        val hopPx = HOP_DP * density()
        return ObjectAnimator.ofFloat(target, "translationY", 0f, -hopPx, 0f).apply {
            duration = HOP_MS
            interpolator = AccelerateDecelerateInterpolator()
            addListener(settledListener())
            start()
        }
    }

    // Something went wrong: one small shake, then settle. Deliberately tiny.
    private fun shake(): Animator {
        val shakePx = SHAKE_DP * density()
        return ObjectAnimator.ofFloat(
            target, "translationX", 0f, shakePx, -shakePx, shakePx * SHAKE_MID_SCALE, 0f
        ).apply {
            duration = SHAKE_MS
            interpolator = AccelerateDecelerateInterpolator()
            addListener(settledListener())
            start()
        }
    }

    private fun settledListener() = object : AnimatorListenerAdapter() {
        override fun onAnimationEnd(animation: Animator) {
            onSettled()
        }
    }

    private data class Loop(val periodMs: Long, val amplitudeDp: Float, val scaleAmp: Float, val tiltDeg: Float)

    companion object {
        private const val IDLE_PERIOD_MS = 2600L
        private const val IDLE_AMPLITUDE_DP = 2f
        private const val IDLE_SCALE = 0.012f
        private const val THINKING_PERIOD_MS = 1100L
        private const val THINKING_AMPLITUDE_DP = 1.5f
        private const val THINKING_SCALE = 0.02f
        private const val THINKING_TILT_DEG = 2f
        private const val TOOL_PERIOD_MS = 650L
        private const val TOOL_AMPLITUDE_DP = 1f
        private const val TOOL_SCALE = 0.03f
        private const val WORKING_PERIOD_MS = 550L
        private const val WORKING_AMPLITUDE_DP = 3f
        private const val WORKING_SCALE = 0.045f
        private const val WORKING_TILT_DEG = 1.5f
        private const val RESPONDING_PERIOD_MS = 380L
        private const val RESPONDING_AMPLITUDE_DP = 2.5f
        private const val RESPONDING_SCALE = 0.02f
        private const val HOP_DP = 10f
        private const val HOP_MS = 360L
        private const val SHAKE_DP = 3f
        private const val SHAKE_MS = 380L
        private const val SHAKE_MID_SCALE = 0.5f
    }
}
