package com.supernova.launcher.features

import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.hardware.display.DisplayManager
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import org.json.JSONObject
import com.supernova.launcher.R
import com.supernova.launcher.SupernovaAccessibilityService
import com.supernova.launcher.SupernovaApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

// The assistant's home: chat (main, side and temporary), the phone-control
// agent with a live screen, memory and soul editors, provider settings and
// scheduled tasks. Replies keep coming after the screen closes and arrive
// as notifications.
class AiActivity : AppCompatActivity() {

    private var chatId: String = FeatureStore.MAIN_ID
    private var tempChat: FeatureStore.Chat? = null
    private var tempPersonalized: Boolean = false
    // Auto decides per message: a task goes to the agent, anything else to
    // the chat. Chat and Agent force one.
    private enum class InputMode { AUTO, CHAT, AGENT }
    private var inputMode: InputMode = InputMode.AUTO
    private val agentMode: Boolean get() = inputMode == InputMode.AGENT
    private val modeChips = mutableListOf<Pair<InputMode, TextView>>()
    private lateinit var dotsView: TextView
    private lateinit var thinkingView: TextView
    private lateinit var statusLabel: TextView
    private var voiceButton: android.widget.ImageView? = null
    private var dotsAnimator: android.animation.ObjectAnimator? = null
    private var agentJob: Job? = null
    private var agentRunning: Boolean = false
    private lateinit var stopTaskButton: android.widget.TextView
    private var resumed: Boolean = false

    private var pendingAttachment: AiAttachment? = null
    private lateinit var attachRow: LinearLayout

    private lateinit var avatar: AgentAvatarView
    private lateinit var nameLabel: TextView
    private lateinit var modelLabel: TextView
    private lateinit var messagesColumn: LinearLayout
    private lateinit var input: EditText
    private lateinit var modeLabel: TextView
    private lateinit var tempRow: LinearLayout
    private lateinit var livePanel: LinearLayout
    private lateinit var confirmRow: LinearLayout
    private lateinit var confirmLabelView: TextView
    private lateinit var liveStatus: TextView
    private lateinit var liveImage: ImageView

    private val recorder = ScreenRecorder()
    // Registered in onCreate (not a field initializer) so the registry is
    // always ready before any callback can fire.
    private lateinit var projectionLauncher: androidx.activity.result.ActivityResultLauncher<Intent>

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        projectionLauncher = registerForActivityResult(
            ActivityResultContracts.StartActivityForResult()
        ) { result ->
            if (result.resultCode == Activity.RESULT_OK && result.data != null) {
                // A projection can only be used once, and the manager throws
                // if the answer was already spent: a message, not a crash.
                val ok = runCatching {
                    val manager = getSystemService(MediaProjectionManager::class.java)
                    val projection = manager.getMediaProjection(result.resultCode, result.data!!)
                    projection != null && recorder.start(this, projection)
                }.getOrDefault(false)
                toast(if (ok) "Recording screen. Tap Record again to stop and save." else "Recording could not start.")
            } else {
                toast("Screen recording cancelled.")
            }
        }
        chatId = intent.getStringExtra(EXTRA_CHAT_ID) ?: FeatureStore.MAIN_ID
        // Background replies arrive as notifications; ask once.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 41)
        }
        // A failure here is reported and leaves a readable screen, never a
        // crash: the AI area is how the phone is controlled.
        runCatching {
            buildUi()
            FeatureStore.ensureChannel(this)
            lifecycleScope.launch {
                repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
                    AiEngine.busy.collect { busy ->
                        if (::avatar.isInitialized) avatar.working = busy
                        if (::statusLabel.isInitialized) {
                            statusLabel.text = if (busy) "Thinking…" else "Ready"
                        }
                        if (::thinkingView.isInitialized) {
                            thinkingView.visibility = if (busy) View.VISIBLE else View.GONE
                        }
                    }
                }
            }
            // A post's Discuss button: a fresh side chat named for the post.
            intent.getStringExtra(EXTRA_NEW_SIDE_CHAT)?.takeIf { it.isNotBlank() }?.let { title ->
                val chat = FeatureStore.newSideChat(this@AiActivity, title)
                chatId = chat.id
                tempChat = null
            }
            val ask = intent.getStringExtra(EXTRA_ASK)?.trim().orEmpty()
            if (FeatureStore.aiName(this).isBlank()) {
                // Never let the first-run naming dialog take the screen down:
                // fall back to the default name and carry on.
                runCatching { showNameSetup() }.onFailure {
                    FeatureStore.setAiName(this, "Strata")
                    refreshHeader()
                }
                if (ask.isNotBlank()) input.setText(ask)
            } else if (ask.isNotBlank()) {
                input.setText(ask)
                sendText(ask)
            }
        }.onFailure { error ->
            com.supernova.launcher.Diagnostics.caught("open the AI area", error)
            runCatching {
                toast("The AI area had a problem: ${error.message ?: "unknown error"}")
            }
            if (!::messagesColumn.isInitialized) {
                setContentView(TextView(this).apply {
                    text = "The AI area could not open.\n\n${error.message ?: ""}"
                    textSize = 15f
                    setTextColor(android.graphics.Color.WHITE)
                    setPadding(48, 96, 48, 48)
                })
            }
        }
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        AiEngine.chatVisible = true
        AiEngine.activeChatId = chatId
        refreshHeader()
        refreshMessages()
        // Back in the chat while the agent still works (expanded from the
        // panel, or returned from another app): the floating stop button
        // is over everything again, unless the panel itself is up.
        if (agentRunning && !AgentOverlay.isShowing() &&
            FeatureStore.agentFloatingStopEnabled(this)
        ) {
            AgentStopButton.show(applicationContext) { AgentControl.stopRequested = true }
        }
    }

    override fun onPause() {
        resumed = false
        AiEngine.chatVisible = false
        super.onPause()
    }

    override fun onDestroy() {
        AgentOverlay.hide()
        AgentStopButton.hide()
        if (recorder.isRecording) recorder.stopAndSave(this)
        super.onDestroy()
    }

    // -- UI ------------------------------------------------------------------

    private fun buildUi() {
        val root = NovaUi.root(this)
        // Header: a gradient card with the avatar, name and model.
        val header = NovaUi.row(this).apply {
            NovaUi.gradientHeader(this@AiActivity, this)
            setPadding(NovaUi.dp(this@AiActivity, 14), NovaUi.dp(this@AiActivity, 12),
                NovaUi.dp(this@AiActivity, 14), NovaUi.dp(this@AiActivity, 12))
        }
        avatar = AgentAvatarView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                NovaUi.dp(this@AiActivity, 48), NovaUi.dp(this@AiActivity, 48)
            )
            applyCurrent(this@AiActivity)
            name = FeatureStore.aiName(this@AiActivity).ifBlank { "Strata" }
            val hex = FeatureStore.aiAvatarColor(this@AiActivity)
            if (hex.isNotBlank()) runCatching { accentColor = Color.parseColor(hex) }
            visibility = if (FeatureStore.avatarVisible(this@AiActivity)) View.VISIBLE else View.GONE
            setOnClickListener {
                jump()
                toast("${name}: at your service.")
            }
            setOnLongClickListener {
                showAvatarPicker()
                true
            }
        }
        header.addView(avatar)
        val titles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        nameLabel = TextView(this).apply {
            textSize = 19f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(android.graphics.Color.WHITE)
            // A long name ends with … instead of pushing the header apart.
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        modelLabel = TextView(this).apply {
            textSize = 12f
            setTextColor(0xCCFFFFFF.toInt())
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        statusLabel = TextView(this).apply {
            text = "Ready"
            textSize = 11f
            setTextColor(0x99FFFFFF.toInt())
        }
        titles.addView(nameLabel); titles.addView(modelLabel); titles.addView(statusLabel)
        titles.setPadding(NovaUi.dp(this, 10), 0, 0, 0)
        header.addView(titles, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(header)

        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val scrollActions = android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(actions)
        }
        // Only the everyday three; everything else lives in one menu, so the
        // screen stays calm but no feature goes away.
        actions.addView(NovaUi.chip(this, "Chats", R.drawable.ic_menu_drawer_groups) { safeAction("Chats") { showChats() } })
        actions.addView(NovaUi.chip(this, "Providers", R.drawable.ic_menu_settings) { safeAction("Providers") { showProviders() } })
        actions.addView(NovaUi.chip(this, "More", R.drawable.ic_menu_settings) { showMoreMenu() })
        root.addView(scrollActions)

        inputMode = runCatching {
            InputMode.valueOf(FeatureStore.rawString(this, "ai_input_mode", "AUTO"))
        }.getOrDefault(InputMode.AUTO)
        // Segmented mode control: Auto / Chat / Agent, the active one lit.
        val modeRow = NovaUi.row(this).apply {
            setPadding(0, NovaUi.dp(this@AiActivity, 6), 0, NovaUi.dp(this@AiActivity, 2))
        }
        modeChips.clear()
        listOf(
            InputMode.AUTO to "Auto",
            InputMode.CHAT to "Chat",
            InputMode.AGENT to "Agent"
        ).forEach { (mode, label) ->
            val chip = NovaUi.chip(this, label) {
                inputMode = mode
                FeatureStore.setRawString(this@AiActivity, "ai_input_mode", mode.name)
                refreshMode()
                refreshHeader()
            }.apply { layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f) }
            modeChips += mode to chip
            modeRow.addView(chip)
        }
        root.addView(modeRow)
        refreshMode()

        // Live agent panel
        livePanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            NovaUi.cardBackground(this@AiActivity, this)
        }
        liveStatus = TextView(this).apply { textSize = 13f; setTextColor(NovaUi.primaryText(this@AiActivity)) }
        liveImage = ImageView(this).apply {
            adjustViewBounds = true
            setBackgroundColor(Color.BLACK)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, NovaUi.dp(this@AiActivity, 280)
            )
        }
        val liveRow = NovaUi.row(this)
        liveRow.addView(NovaUi.smallButton(this, "Hide") {
            liveImage.visibility = if (liveImage.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        })
        liveRow.addView(NovaUi.smallButton(this, "Stop") { stopAgentTask() })
        liveRow.addView(NovaUi.smallButton(this, "Minimize") {
            val shown = AgentOverlay.show(this, onStop = { AgentControl.stopRequested = true }) {}
            if (!shown) toast("Minimized panel needs Display over other apps; the live view stays here.")
            // The panel has its own Stop; the floating one steps aside.
            if (shown) AgentStopButton.hide()
        })
        val instructionInput = EditText(this).apply {
            hint = "New instruction while it works..."
            setSingleLine(true)
            setTextColor(NovaUi.primaryText(this@AiActivity))
        }
        liveRow.addView(instructionInput, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        liveRow.addView(NovaUi.iconButton(this, R.drawable.ic_nova_send, "Send instruction", primary = true) {
            val text = instructionInput.text.toString().trim()
            if (text.isNotBlank()) {
                instructionInput.text = null
                // Only a running agent has a queue: otherwise it starts now.
                if (agentJob?.isActive == true) {
                    AgentControl.nextInstruction = text
                    toast("Instruction queued for the agent.")
                } else {
                    runAgent(text)
                }
            }
        })
        confirmRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            visibility = View.GONE
            setBackgroundResource(R.drawable.bg_nova_dialog)
            setPadding(NovaUi.dp(this@AiActivity, 10), NovaUi.dp(this@AiActivity, 6),
                NovaUi.dp(this@AiActivity, 10), NovaUi.dp(this@AiActivity, 6))
        }
        confirmLabelView = TextView(this).apply {
            textSize = 13f
            setTextColor(android.graphics.Color.WHITE)
        }
        confirmRow.addView(confirmLabelView, LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        confirmRow.addView(NovaUi.smallButton(this, "Allow") {
            AgentControl.pendingConfirm?.complete(true)
        })
        confirmRow.addView(NovaUi.smallButton(this, "Don't allow") {
            AgentControl.pendingConfirm?.complete(false)
        })
        dotsView = TextView(this).apply {
            text = "● ● ●"
            textSize = 12f
            setTextColor(NovaUi.primaryText(this@AiActivity))
            visibility = View.GONE
            setPadding(0, 0, 0, NovaUi.dp(this@AiActivity, 4))
        }
        livePanel.addView(liveStatus); livePanel.addView(dotsView)
        livePanel.addView(confirmRow); livePanel.addView(liveImage); livePanel.addView(liveRow)
        // Added below, inside the messages scroll (not to the root first:
        // adding a child that already has a parent throws).

        // Temporary chat strip
        tempRow = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            NovaUi.cardBackground(this@AiActivity, this)
        }
        root.addView(tempRow)

        // Messages
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }
        messagesColumn = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        // The agent's live screen scrolls with the chat (past it, back to the
        // messages) instead of pinning the top of the screen.
        val messagesStack = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        messagesStack.addView(livePanel)
        messagesStack.addView(messagesColumn)
        thinkingView = TextView(this).apply {
            text = "Thinking…"
            textSize = 13f
            setTextColor(NovaUi.secondaryText(this@AiActivity))
            visibility = View.GONE
            setPadding(NovaUi.dp(this@AiActivity, 52), NovaUi.dp(this@AiActivity, 6), 0, NovaUi.dp(this@AiActivity, 10))
        }
        messagesStack.addView(thinkingView)
        scroll.addView(messagesStack)
        messagesScroll = scroll
        // Scroll-to-bottom button: appears whenever the chat is scrolled
        // up away from the newest message.
        val messagesFrame = android.widget.FrameLayout(this)
        scroll.layoutParams = android.widget.FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        )
        messagesFrame.addView(scroll)
        val toBottom = NovaUi.iconButton(this, R.drawable.ic_nova_down, "Go to the newest message",
            primary = true
        ) {
            scroll.fullScroll(View.FOCUS_DOWN)
        }.apply {
            visibility = View.GONE
            layoutParams = android.widget.FrameLayout.LayoutParams(
                NovaUi.dp(this@AiActivity, 44), NovaUi.dp(this@AiActivity, 44),
                Gravity.BOTTOM or Gravity.END
            ).apply {
                rightMargin = NovaUi.dp(this@AiActivity, 14)
                bottomMargin = NovaUi.dp(this@AiActivity, 10)
            }
        }
        messagesFrame.addView(toBottom)
        scroll.setOnScrollChangeListener { _, _, _, _, _ ->
            toBottom.visibility = if (scroll.canScrollVertically(1)) View.VISIBLE else View.GONE
        }
        root.addView(messagesFrame, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ))

        modeLabel = TextView(this).apply {
            text = "Ask anything. Try \"remember ...\" or \"what do you remember\"."
            textSize = 12f
            setTextColor(NovaUi.secondaryText(this@AiActivity))
        }
        root.addView(modeLabel)

        // The composer: one rounded field with symbol buttons inside it —
        // attach (paperclip), voice (microphone, hideable in AI settings)
        // and send (arrow). No words, so the message gets the room.
        val inputRow = NovaUi.row(this).apply {
            gravity = android.view.Gravity.CENTER_VERTICAL
            background = getDrawable(R.drawable.bg_search_card)
            setPadding(NovaUi.dp(this@AiActivity, 4), NovaUi.dp(this@AiActivity, 4),
                NovaUi.dp(this@AiActivity, 4), NovaUi.dp(this@AiActivity, 4))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = NovaUi.dp(this@AiActivity, 6) }
        }
        val hintName = FeatureStore.aiName(this).ifBlank { "Strata" }
        input = EditText(this).apply {
            hint = if (agentMode) "Tell the agent what to do..." else "Message $hintName..."
            setSingleLine(true)
            setTextColor(NovaUi.primaryText(this@AiActivity))
            setHintTextColor(NovaUi.secondaryText(this@AiActivity))
            setBackgroundColor(Color.TRANSPARENT)
            setPadding(NovaUi.dp(this@AiActivity, 8), NovaUi.dp(this@AiActivity, 8), NovaUi.dp(this@AiActivity, 4), NovaUi.dp(this@AiActivity, 8))
        }
        attachRow = NovaUi.row(this).apply { visibility = View.GONE }
        root.addView(attachRow)
        inputRow.addView(NovaUi.iconButton(this, R.drawable.ic_nova_attach, "Attach a file") {
            safeAction("Attach") { pickAttachment() }
        })
        voiceButton = NovaUi.iconButton(this, R.drawable.ic_mic, "Voice typing",
            primary = false
        ) {
            safeAction("Voice") { startVoiceTyping() }
        }
        inputRow.addView(voiceButton)
        inputRow.addView(input, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        inputRow.addView(NovaUi.iconButton(this, R.drawable.ic_nova_send, "Send", primary = true) {
            safeAction("Send") { sendText(input.text.toString()) }
        })
        applyVoiceButtonVisibility()
        // Pinned stop for a running agent task, visible only while it runs.
        stopTaskButton = NovaUi.button(this, "■  Stop task") { stopAgentTask() }.apply {
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = NovaUi.dp(this@AiActivity, 6) }
        }
        root.addView(stopTaskButton)
        root.addView(inputRow)
        setContentView(root)
        refreshHeader()
    }

    private var messagesScroll: ScrollView? = null

    private fun refreshHeader() {
        val name = FeatureStore.aiName(this).ifBlank { "Strata" }
        avatar.applyCurrent(this)
        avatar.visibility = if (FeatureStore.avatarVisible(this)) View.VISIBLE else View.GONE
        avatar.name = name
        val hex = FeatureStore.aiAvatarColor(this)
        if (hex.isNotBlank()) runCatching { avatar.accentColor = Color.parseColor(hex) }
        nameLabel.text = name
        nameLabel.setTextColor(android.graphics.Color.WHITE)
        modelLabel.text = AiEngine.modelLabel(this)
        modelLabel.setTextColor(0xCCFFFFFF.toInt())
        if (::input.isInitialized) {
            input.hint = if (agentMode) "Tell the agent what to do..." else "Message $name..."
        }
        refreshTempRow()
    }

    private fun applyVoiceButtonVisibility() {
        voiceButton?.visibility =
            if (FeatureStore.hideAiVoiceButton(this)) View.GONE else View.VISIBLE
    }

    private fun currentMessages(): List<FeatureStore.ChatMsg> =
        tempChat?.messages ?: FeatureStore.chats(this).firstOrNull { it.id == chatId }?.messages.orEmpty()

    // A render failure must never take the chat down: it leaves the last
    // good list up and says so in a toast instead of crashing.
    private fun refreshMessages() {
        if (!::messagesColumn.isInitialized) return
        runCatching { refreshMessagesNow() }.onFailure { error ->
            com.supernova.launcher.Diagnostics.caught("render the chat", error)
            runCatching {
                toast("The chat list had a problem: ${error.message ?: "unknown error"}")
            }
        }
    }

    private fun timeLabel(ts: Long): String =
        java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault())
            .format(java.util.Date(ts))

    private fun smallAvatar(): View {
        // Avatar visibility off: an empty spacer keeps the row layout (the
        // name above the bubble still shows who is speaking).
        if (!FeatureStore.avatarVisible(this)) {
            return View(this).apply {
                layoutParams = LinearLayout.LayoutParams(0, 1)
            }
        }
        return AgentAvatarView(this).apply {
            animate = false
            layoutParams = LinearLayout.LayoutParams(
                NovaUi.dp(this@AiActivity, 36), NovaUi.dp(this@AiActivity, 36)
            ).apply { topMargin = NovaUi.dp(this@AiActivity, 4); rightMargin = NovaUi.dp(this@AiActivity, 8) }
            applyCurrent(this@AiActivity)
            name = FeatureStore.aiName(this@AiActivity).ifBlank { "Strata" }
            val hex = FeatureStore.aiAvatarColor(this@AiActivity)
            if (hex.isNotBlank()) runCatching { accentColor = Color.parseColor(hex) }
        }
    }

    private fun refreshMessagesNow() {
        messagesColumn.removeAllViews()
        val msgs = currentMessages()
        if (msgs.isEmpty()) {
            val empty = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = android.view.Gravity.CENTER_HORIZONTAL
                setPadding(NovaUi.dp(this@AiActivity, 12), NovaUi.dp(this@AiActivity, 36),
                    NovaUi.dp(this@AiActivity, 12), NovaUi.dp(this@AiActivity, 12))
            }
            if (FeatureStore.avatarVisible(this@AiActivity)) {
                val face = AgentAvatarView(this).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        NovaUi.dp(this@AiActivity, 80), NovaUi.dp(this@AiActivity, 80)
                    )
                    applyCurrent(this@AiActivity)
                    name = FeatureStore.aiName(this@AiActivity).ifBlank { "Strata" }
                    val hex = FeatureStore.aiAvatarColor(this@AiActivity)
                    if (hex.isNotBlank()) runCatching { accentColor = Color.parseColor(hex) }
                }
                empty.addView(face)
            }
            empty.addView(NovaUi.title(this,
                "How can I help?", 22f).apply {
                gravity = android.view.Gravity.CENTER
                setPadding(0, NovaUi.dp(this@AiActivity, 12), 0, 0)
            })
            empty.addView(NovaUi.body(this,
                "I am ${FeatureStore.aiName(this).ifBlank { "Strata" }}. Ask me anything, or switch to Agent mode " +
                    "and I will use the phone for you — live on screen, with a stop button.", 14f).apply {
                gravity = android.view.Gravity.CENTER
            })
            listOf(
                "Organize my apps into categories",
                "What is the weather today?",
                "Create a folder for my social apps",
                "Show me photos of mountains at sunset",
                "Remind me to stretch in an hour"
            ).forEach { suggestion ->
                val card = TextView(this).apply {
                    text = suggestion
                    textSize = 14f
                    setTextColor(NovaUi.primaryText(this@AiActivity))
                    background = getDrawable(R.drawable.bg_nova_chip)
                    setPadding(NovaUi.dp(this@AiActivity, 16), NovaUi.dp(this@AiActivity, 12),
                        NovaUi.dp(this@AiActivity, 16), NovaUi.dp(this@AiActivity, 12))
                    isClickable = true
                    setOnClickListener {
                        input.setText(suggestion)
                        sendText(suggestion)
                    }
                }
                empty.addView(card, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = NovaUi.dp(this@AiActivity, 8)
                    leftMargin = NovaUi.dp(this@AiActivity, 24)
                    rightMargin = NovaUi.dp(this@AiActivity, 24)
                })
            }
            messagesColumn.addView(empty)
        }
        msgs.forEachIndexed { index, msg ->
            val mine = msg.role == "user"
            // Hold any message (mine or Strata's) for Copy / Select text /
            // Edit / Delete — there is no button under the message.
            val hold: () -> Unit = { showMessageMenu(index, msg) }
            if (mine) {
                val column = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = android.view.Gravity.END
                    setPadding(NovaUi.dp(this@AiActivity, 6), NovaUi.dp(this@AiActivity, 3),
                        NovaUi.dp(this@AiActivity, 6), NovaUi.dp(this@AiActivity, 3))
                    setOnLongClickListener { hold(); true }
                }
                val bubble = TextView(this).apply {
                    text = msg.text
                    textSize = 15f
                    setTextColor(android.graphics.Color.WHITE)
                    setLineSpacing(0f, 1.2f)
                    setBackgroundResource(R.drawable.bg_nova_bubble_user)
                }
                val widthPixels = resources.displayMetrics.widthPixels
                val params = LinearLayout.LayoutParams(
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { width = (widthPixels * 0.82f).toInt() }
                bubble.setOnLongClickListener { hold(); true }
                column.addView(bubble, params)
                column.addView(NovaUi.body(this, timeLabel(msg.ts), 10f).apply {
                    setPadding(0, NovaUi.dp(this@AiActivity, 2), NovaUi.dp(this@AiActivity, 4), 0)
                })
                messagesColumn.addView(column)
            } else {
                // Assistant turn: small avatar at the left, name above the
                // formatted bubble, time below. Replies are formatted:
                // code blocks, bold, embedded pictures, file links, and
                // tappable choices from a numbered list.
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = android.view.Gravity.TOP
                    setPadding(NovaUi.dp(this@AiActivity, 6), NovaUi.dp(this@AiActivity, 4),
                        NovaUi.dp(this@AiActivity, 6), NovaUi.dp(this@AiActivity, 4))
                    setOnLongClickListener { hold(); true }
                }
                row.addView(smallAvatar())
                val content = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setOnLongClickListener { hold(); true }
                }
                content.addView(NovaUi.body(this,
                    FeatureStore.aiName(this).ifBlank { "Strata" }, 12f, NovaUi.primaryText(this)))
                row.addView(content, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                // A DiceBear design in this reply (AVATAR_JSON line): the
                // line itself is not read aloud; its preview card is.
                val avatarConfig = avatarConfigFromText(msg.text)
                addFormattedMessage(content, stripAvatarMarker(msg.text), widthFraction = 0.78f, onLongPress = hold)
                addAvatarCard(content, avatarConfig)
                content.addView(NovaUi.body(this, timeLabel(msg.ts), 10f).apply {
                    setPadding(NovaUi.dp(this@AiActivity, 4), NovaUi.dp(this@AiActivity, 2), 0, 0)
                })
                messagesColumn.addView(row)
            }
        }
        messagesScroll?.post {
            // While the agent works its panel (at the top of the stack)
            // stays in view; otherwise the newest message does.
            if (agentRunning) messagesScroll?.scrollTo(0, 0)
            else messagesScroll?.fullScroll(View.FOCUS_DOWN)
        }
    }

    // Store the message list (temporary chat or the saved chat) as-is.
    private fun saveMessages(messages: List<FeatureStore.ChatMsg>) {
        val temp = tempChat
        if (temp != null) {
            tempChat = temp.copy(messages = messages)
            return
        }
        val chat = FeatureStore.chats(this).firstOrNull { it.id == chatId } ?: FeatureStore.mainChat(this)
        FeatureStore.putChat(this, chat.copy(messages = messages))
    }

    // Hold a message: Copy, Select text (choose the words), Edit, Delete.
    // Editing my own message re-asks (Strata answers the edit); editing
    // Strata's answer just changes that answer, with no reply.
    private fun showMessageMenu(index: Int, msg: FeatureStore.ChatMsg) {
        val mine = msg.role == "user"
        NovaUi.menu(
            this,
            if (mine) "Your message" else "Strata's message",
            listOf("Copy", "Select text", "Edit", "Delete")
        ) { which ->
            when (which) {
                0 -> copyText(msg.text)
                1 -> showSelectableText(msg.text)
                2 -> editMessage(index, msg)
                else -> {
                    val msgs = currentMessages().toMutableList()
                    if (index in msgs.indices) {
                        msgs.removeAt(index)
                        saveMessages(msgs)
                        refreshMessages()
                        toast("Message deleted.")
                    }
                }
            }
        }
    }

    private fun showSelectableText(text: String) {
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(NovaUi.body(this, "Select the text you want, then copy it.", 13f))
        val view = android.widget.TextView(this).apply {
            this.text = text
            textSize = 15f
            setTextColor(NovaUi.primaryText(this@AiActivity))
            setTextIsSelectable(true)
            setPadding(NovaUi.dp(this@AiActivity, 4), NovaUi.dp(this@AiActivity, 8),
                NovaUi.dp(this@AiActivity, 4), NovaUi.dp(this@AiActivity, 8))
        }
        column.addView(view)
        dialog("Select text", column)
    }

    private fun editMessage(index: Int, msg: FeatureStore.ChatMsg) {
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val field = NovaUi.input(this, if (msg.role == "user") "Your message" else "Strata's answer").apply {
            setText(msg.text)
            setSelection(msg.text.length)
        }
        column.addView(field)
        var dlg: android.app.Dialog? = null
        column.addView(NovaUi.button(this, "Save") {
            val edited = field.text?.toString().orEmpty().trim()
            if (edited.isBlank()) {
                toast("The message is empty.")
                return@button
            }
            dlg?.dismiss()
            val msgs = currentMessages()
            if (index !in msgs.indices) return@button
            if (msg.role == "user") {
                // My message edited: everything after it goes, and Strata
                // answers the edit as the next message.
                val before = msgs.take(index)
                saveMessages(before)
                refreshMessages()
                val temp = tempChat
                if (temp != null) {
                    tempChat = temp.copy(
                        messages = before + FeatureStore.ChatMsg("user", edited)
                    )
                    refreshMessages()
                    lifecycleScope.launch(Dispatchers.IO) {
                        val result = AiEngine.reply(
                            this@AiActivity, before, edited,
                            useMemory = tempPersonalized, saveMemory = false
                        )
                        val answer = result.getOrElse { "I could not answer that. ${it.message ?: ""}" }
                        withContext(Dispatchers.Main) {
                            val cur = tempChat ?: return@withContext
                            tempChat = cur.copy(
                                messages = cur.messages + FeatureStore.ChatMsg("assistant", answer)
                            )
                            refreshMessages()
                        }
                    }
                } else {
                    AiEngine.sendChatMessage(this, chatId, edited, useMemory = true, saveMemory = true) {
                        runOnUiThread { refreshMessages(); maybeNameChat(chatId) }
                    }
                    refreshMessages()
                }
            } else {
                // Strata's answer edited: change it in place, no reply.
                val updated = msgs.toMutableList().apply {
                    this[index] = FeatureStore.ChatMsg("assistant", edited)
                }
                saveMessages(updated)
                refreshMessages()
                toast("Answer updated.")
            }
        })
        dlg = NovaUi.dialog(this, "Edit message", column)
    }

    // -- Sending --------------------------------------------------------------

    private fun refreshAttachRow() {
        if (!::attachRow.isInitialized) return
        attachRow.removeAllViews()
        val att = pendingAttachment
        if (att == null) {
            attachRow.visibility = View.GONE
            return
        }
        attachRow.visibility = View.VISIBLE
        attachRow.addView(NovaUi.body(this, "Attached: ${att.name}", 13f, NovaUi.primaryText(this)),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        attachRow.addView(NovaUi.smallButton(this, "Remove") {
            pendingAttachment = null
            refreshAttachRow()
        })
    }

    private val pickDocument = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        lifecycleScope.launch(Dispatchers.IO) {
            val att = runCatching { readAttachment(uri) }.getOrNull()
            withContext(Dispatchers.Main) {
                if (att == null) {
                    toast("That file is too big (over 8 MB) or could not be read.")
                } else {
                    pendingAttachment = att
                    refreshAttachRow()
                    toast("Attached ${att.name}.")
                }
            }
        }
    }

    private fun pickAttachment() {
        pickDocument.launch(arrayOf("*/*"))
    }

    // Voice-to-text for the message field: speech in, text in the box.
    private val voicePermission = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) launchSpeech() else toast("Microphone permission denied — voice typing needs it.")
    }

    private val voiceInput = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode != android.app.Activity.RESULT_OK) return@registerForActivityResult
        val spoken = result.data
            ?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)
            ?.firstOrNull().orEmpty()
        if (spoken.isNotBlank()) {
            val existing = input.text?.toString().orEmpty()
            val merged = if (existing.isBlank()) spoken
            else existing.trimEnd() + " " + spoken
            input.setText(merged)
            input.setSelection(merged.length)
        }
    }

    private fun startVoiceTyping() {
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            launchSpeech()
        } else {
            voicePermission.launch(android.Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun launchSpeech() {
        val intent = android.content.Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(
                android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
            )
            putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, "Speak your message")
        }
        runCatching { voiceInput.launch(intent) }
            .onFailure { toast("Voice typing is not available on this phone.") }
    }

    // Reads the picked file: images are shrunk to a sane size and encoded,
    // text-like files ride along as text, anything else is named only.
    private fun readAttachment(uri: android.net.Uri): AiAttachment? {
        val cr = contentResolver
        val name = runCatching {
            cr.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        }.getOrNull() ?: "file"
        val size = runCatching {
            cr.query(uri, arrayOf(android.provider.OpenableColumns.SIZE), null, null, null)
                ?.use { c -> if (c.moveToFirst()) c.getLong(0) else 0L }
        }.getOrNull() ?: 0L
        if (size > 8_000_000L) return null
        val mime = cr.getType(uri).orEmpty()
        val bytes = cr.openInputStream(uri)?.use { it.readBytes() } ?: return null
        val ext = name.substringAfterLast('.', "").lowercase()
        val isText = mime.startsWith("text/") || ext in setOf(
            "txt", "md", "json", "xml", "csv", "log", "kt", "java", "html", "ini", "yml", "yaml", "srt", "vtt"
        )
        // Documents the model can actually read: PDFs become page pictures,
        // DOCX/ODT become their text.
        val isPdf = mime == "application/pdf" || ext == "pdf"
        if (isPdf) {
            val pages = runCatching { pdfPageImages(uri, bytes) }.getOrDefault(emptyList())
            if (pages.isNotEmpty()) {
                return AiAttachment(
                    name, "image/jpeg",
                    imageBase64 = pages.first(),
                    textContent = "[Attached PDF: $name — ${pages.size} page(s) shown as pictures.]",
                    sizeBytes = size,
                    extraImages = pages.drop(1).map { "image/jpeg" to it }
                )
            }
        }
        val docText = when (ext) {
            "docx" -> decompressXmlText(bytes, "word/document.xml")
            "odt" -> decompressXmlText(bytes, "content.xml")
            else -> null
        }
        if (!docText.isNullOrBlank()) {
            return AiAttachment(name, "text/plain", textContent = docText.take(20_000), sizeBytes = size)
        }
        return when {
            mime.startsWith("image/") -> {
                val bitmap = NovaMedia.decodeSampledBytes(bytes, 1568) ?: return null
                val scaled = scaleToFit(bitmap, 1568)
                val out = java.io.ByteArrayOutputStream()
                scaled.compress(Bitmap.CompressFormat.JPEG, 85, out)
                if (scaled !== bitmap) scaled.recycle()
                bitmap.recycle()
                AiAttachment(name, "image/jpeg",
                    android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP),
                    sizeBytes = size)
            }
            isText -> AiAttachment(name, mime.ifBlank { "text/plain" },
                textContent = bytes.decodeToString().take(20_000), sizeBytes = size)
            else -> AiAttachment(name, mime.ifBlank { "application/octet-stream" }, sizeBytes = size)
        }
    }

    // A PDF's first pages as JPEG pictures (the model sees documents).
    private fun pdfPageImages(uri: android.net.Uri, bytes: ByteArray): List<String> {
        val fd = contentResolver.openFileDescriptor(uri, "r") ?: return emptyList()
        val renderer = android.graphics.pdf.PdfRenderer(fd)
        val pages = mutableListOf<String>()
        try {
            val count = minOf(renderer.pageCount, 3)
            for (i in 0 until count) {
                val page = renderer.openPage(i)
                try {
                    val scale = 1000f / page.width.coerceAtLeast(1)
                    val bmp = Bitmap.createBitmap(
                        (page.width * scale).toInt().coerceAtLeast(1),
                        (page.height * scale).toInt().coerceAtLeast(1),
                        Bitmap.Config.ARGB_8888
                    )
                    bmp.eraseColor(android.graphics.Color.WHITE)
                    page.render(bmp, null, null, android.graphics.pdf.PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    val out = java.io.ByteArrayOutputStream()
                    bmp.compress(Bitmap.CompressFormat.JPEG, 80, out)
                    bmp.recycle()
                    pages += android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP)
                } finally {
                    page.close()
                }
            }
        } finally {
            renderer.close()
            fd.close()
        }
        return pages
    }

    // DOCX/ODT text: unzip the XML part and strip its tags.
    private fun decompressXmlText(bytes: ByteArray, entry: String): String? = runCatching {
        val zip = java.util.zip.ZipInputStream(bytes.inputStream())
        var found: String? = null
        var item = zip.nextEntry
        while (item != null && found == null) {
            if (item.name == entry) {
                val xml = zip.readBytes().decodeToString()
                found = xml
                    .replace(Regex("</w:p>|</text:p>|</text:h>"), "\n")
                    .replace(Regex("<[^>]+>"), " ")
                    .replace("&amp;", "&")
                    .replace("&lt;", "<")
                    .replace("&gt;", ">")
                    .replace("&quot;", "\"")
                    .replace("&apos;", "'")
                    .replace(Regex("[ \\t]+"), " ")
                    .trim()
            }
            item = zip.nextEntry
        }
        zip.close()
        found?.takeIf { it.isNotBlank() }
    }.getOrNull()

    private fun scaleToFit(source: Bitmap, maxEdge: Int): Bitmap {
        val longest = maxOf(source.width, source.height)
        if (longest <= maxEdge) return source
        val scale = maxEdge.toFloat() / longest
        return Bitmap.createScaledBitmap(
            source,
            (source.width * scale).toInt().coerceAtLeast(1),
            (source.height * scale).toInt().coerceAtLeast(1),
            true
        )
    }

    // An assistant reply, rendered: markdown fences become code blocks,
    // **bold** and # headings get their style, pictures the AI embeds
    // (markdown images or bare image links) show inline, file links get a
    // Save chip, and a trailing numbered list becomes choice chips that send
    // the choice as the next message. Holding the bubble offers Copy,
    // Select text, Edit and Delete.
    private fun addFormattedMessage(
        column: LinearLayout,
        text: String,
        widthFraction: Float = 0.88f,
        onLongPress: (() -> Unit)? = null
    ) {
        val widthPixels = resources.displayMetrics.widthPixels
        val params = LinearLayout.LayoutParams(
            android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
            android.view.ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { width = (widthPixels * widthFraction).toInt() }
        val bubble = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_nova_bubble_ai)
            setPadding(NovaUi.dp(this@AiActivity, 12), NovaUi.dp(this@AiActivity, 10),
                NovaUi.dp(this@AiActivity, 12), NovaUi.dp(this@AiActivity, 10))
        }
        val parts = text.split("```")
        parts.forEachIndexed { index, part ->
            if (index % 2 == 1) {
                val codeLines = part.trim().lines()
                val code = if (codeLines.size > 1 &&
                    codeLines.first().all { it.isLetterOrDigit() || it in "_+-" }
                ) {
                    codeLines.drop(1).joinToString("\n")
                } else {
                    codeLines.joinToString("\n")
                }
                val codeView = TextView(this).apply {
                    this.text = code
                    textSize = 12.5f
                    typeface = android.graphics.Typeface.MONOSPACE
                    setTextColor(android.graphics.Color.WHITE)
                    setBackgroundColor(0x66000000)
                    setPadding(NovaUi.dp(this@AiActivity, 8), NovaUi.dp(this@AiActivity, 6),
                        NovaUi.dp(this@AiActivity, 8), NovaUi.dp(this@AiActivity, 6))
                    setTextIsSelectable(true)
                }
                bubble.addView(codeView)
            } else if (part.isNotBlank()) {
                addTextWithImages(bubble, part.trim())
            }
        }
        onLongPress?.let { handler ->
            bubble.setOnLongClickListener { handler(); true }
        }
        column.addView(bubble, params)

        val saves = fileUrls(text).filter { !isImageUrl(it) }.take(3)
        if (saves.isNotEmpty()) {
            val actions = NovaUi.row(this)
            saves.forEach { url ->
                actions.addView(NovaUi.smallButton(this, "Save file") { saveFileUrl(url) })
            }
            column.addView(actions)
        }

        val choices = trailingChoices(text)
        if (choices.isNotEmpty()) {
            val choiceRow = NovaUi.row(this)
            val scroll = android.widget.HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                addView(choiceRow)
            }
            choices.forEach { choice ->
                choiceRow.addView(NovaUi.chip(this, choice) { sendText(choice) })
            }
            column.addView(scroll)
        }
    }

    private fun isImageUrl(url: String): Boolean {
        val path = url.substringBefore('?').lowercase()
        return listOf(".png", ".jpg", ".jpeg", ".gif", ".webp").any { path.endsWith(it) }
    }

    // Text with the AI's embedded pictures in place: markdown images and
    // bare image links become pictures; the words around them stay text.
    private val embeddedImage = Regex(
        "!\\[[^\\]]*]\\((https?://[^)\\s]+)\\)" +
            "|<img[^>]+src=[\"'](https?://[^\"']+)[\"']" +
            "|\\[[^\\]]*]\\((https?://[^)\\s]+\\.(?:png|jpe?g|gif|webp))\\)" +
            "|(https?://\\S+)"
    )

    private fun addTextWithImages(bubble: LinearLayout, body: String) {
        var last = 0
        embeddedImage.findAll(body).forEach { match ->
            val url = (1..4).firstNotNullOfOrNull { match.groupValues.getOrNull(it)?.takeIf { g -> g.isNotBlank() } }
                .orEmpty()
                .trimEnd('.', ',', ')')
            val isMarkdown = match.value.startsWith("!") || match.value.startsWith("<img") ||
                match.groupValues.getOrNull(3).isNullOrBlank().not()
            if (!isMarkdown && !isImageUrl(url)) return@forEach
            if (match.range.first > last) {
                val before = body.substring(last, match.range.first).trim()
                if (before.isNotBlank()) bubble.addView(styledText(before))
            }
            val frame = android.widget.FrameLayout(this).apply {
                background = getDrawable(R.drawable.bg_nova_chip)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, NovaUi.dp(this@AiActivity, 210)
                ).apply { topMargin = NovaUi.dp(this@AiActivity, 6); bottomMargin = NovaUi.dp(this@AiActivity, 6) }
            }
            val image = android.widget.ImageView(this).apply {
                adjustViewBounds = true
                scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                layoutParams = android.widget.FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
                )
            }
            val label = TextView(this).apply {
                text = "Loading picture…"
                textSize = 12f
                gravity = android.view.Gravity.CENTER
                setTextColor(NovaUi.secondaryText(this@AiActivity))
                layoutParams = android.widget.FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
                )
            }
            frame.addView(image)
            frame.addView(label)
            bubble.addView(frame)
            loadChatImage(url, image, label, frame)
            last = match.range.last + 1
        }
        if (last == 0) {
            bubble.addView(styledText(body))
            return
        }
        if (last < body.length) {
            val rest = body.substring(last).trim()
            if (rest.isNotBlank()) bubble.addView(styledText(rest))
        }
    }

    // A picture the AI put in: cached on the phone, fetched with a
    // browser-like request (many hosts refuse the bare default agent and
    // redirect http to https, which the platform will not follow for us),
    // retried once with different headers, and decoded downsampled so a
    // huge source cannot OOM the chat. A picture that will not load says
    // so on its tile with a tap-to-retry, instead of a silent blank.
    private fun chatImageFile(url: String): java.io.File {
        val dir = java.io.File(filesDir, "chat_images").apply { mkdirs() }
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest(url.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return java.io.File(dir, "$digest.img")
    }

    private fun decodeSampled(bytes: ByteArray, maxSide: Int = 1080): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= maxSide) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }

    private fun fetchImageBytes(url: String): ByteArray? {
        val userAgents = listOf(
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36",
            "Mozilla/5.0 (Linux; Android 14) StrataLauncher"
        )
        // Direct first (two header styles), then once through a public
        // image proxy for hosts that refuse hotlinking altogether.
        val proxyUrl = runCatching {
            val bare = url.removePrefix("https://").removePrefix("http://")
            "https://images.weserv.nl/?url=" +
                java.net.URLEncoder.encode(bare, "UTF-8") + "&output=jpg"
        }.getOrNull()
        val attempts = listOf(
            url to 0,
            url to 1,
            proxyUrl to 0
        )
        for ((attemptUrl, attempt) in attempts) {
            if (attemptUrl == null) continue
            val ua = userAgents[attempt]
            var current = attemptUrl
            var hops = 0
            while (hops < 6) {
                hops++
                val conn = runCatching {
                    (URL(current).openConnection() as java.net.HttpURLConnection).apply {
                        connectTimeout = 15_000; readTimeout = 25_000
                        instanceFollowRedirects = false
                        setRequestProperty("User-Agent", ua)
                        setRequestProperty("Accept", "image/avif,image/webp,image/png,image/jpeg,image/gif,*/*;q=0.8")
                        setRequestProperty("Accept-Language", "en-US,en;q=0.9")
                        runCatching {
                            val origin = URL(current)
                            setRequestProperty(
                                "Referer",
                                if (attempt == 0) "${origin.protocol}://${origin.host}/"
                                else "https://www.google.com/"
                            )
                        }
                    }
                }.getOrNull() ?: break
                try {
                    val code = conn.responseCode
                    if (code in 301..319) {
                        val location = conn.getHeaderField("Location") ?: break
                        current = URL(URL(current), location).toString()
                        continue
                    }
                    if (code !in 200..299) break
                    val out = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(64 * 1024)
                    var total = 0
                    var failed = false
                    conn.inputStream.use { input ->
                        while (true) {
                            val read = input.read(buf)
                            if (read < 0) break
                            total += read
                            if (total > 20_000_000) { failed = true; break }
                            out.write(buf, 0, read)
                        }
                    }
                    if (failed) break
                    val bytes = out.toByteArray()
                    if (decodeSampled(bytes) != null) return bytes
                    break
                } catch (e: Exception) {
                    break
                } finally {
                    conn.disconnect()
                }
            }
        }
        return null
    }

    private fun loadChatImage(
        url: String,
        target: android.widget.ImageView,
        label: TextView,
        frame: android.widget.FrameLayout
    ) {
        val file = chatImageFile(url)
        fun show(bitmap: Bitmap) {
            target.setImageBitmap(bitmap)
            label.visibility = View.GONE
            frame.setOnClickListener { showChatImageFull(url) }
        }
        fun fail() {
            label.text = "Picture could not load\nTap to try again"
            label.visibility = View.VISIBLE
            frame.setOnClickListener {
                label.text = "Loading picture…"
                label.visibility = View.VISIBLE
                loadChatImage(url, target, label, frame)
            }
        }
        if (file.exists() && file.length() > 0) {
            val cached = runCatching { decodeSampled(file.readBytes()) }.getOrNull()
            if (cached != null) {
                show(cached)
                return
            }
            runCatching { file.delete() }
        }
        lifecycleScope.launch(Dispatchers.IO) {
            val bytes = fetchImageBytes(url)
            val bitmap = bytes?.let { decodeSampled(it) }
            if (bytes != null && bitmap != null) runCatching { file.writeBytes(bytes) }
            withContext(Dispatchers.Main) {
                if (bitmap != null) show(bitmap) else fail()
            }
        }
    }

    private fun showChatImageFull(url: String) {
        val file = chatImageFile(url)
        // One fixed frame the whole picture fits first; pinch to zoom
        // into it (double-tap resets), never a grown scrollable embed.
        val image = android.widget.ImageView(this).apply {
            scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            setBackgroundColor(Color.BLACK)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (resources.displayMetrics.heightPixels * 0.52f).toInt()
            )
        }
        NovaUi.addPinchZoom(image)
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(image)
        }
        var dlg: android.app.Dialog? = null
        val actions = NovaUi.row(this)
        actions.addView(NovaUi.smallButton(this, "Download") {
            lifecycleScope.launch(Dispatchers.IO) {
                val bytes = runCatching {
                    if (file.exists() && file.length() > 0) file.readBytes()
                    else fetchImageBytes(url)?.also { file.writeBytes(it) }
                }.getOrNull()
                val saved = bytes?.let {
                    NovaMedia.saveBytesToGallery(
                        this@AiActivity, it,
                        "nova_picture_${System.currentTimeMillis()}.jpg"
                    )
                }
                withContext(Dispatchers.Main) {
                    toast(
                        if (saved != null) "Saved to Pictures/Strata."
                        else "That picture could not be downloaded."
                    )
                }
            }
        })
        actions.addView(NovaUi.smallButton(this, "Share") {
            lifecycleScope.launch(Dispatchers.IO) {
                val ready = runCatching {
                    if (!file.exists() || file.length() == 0L) {
                        fetchImageBytes(url)?.let { file.writeBytes(it) }
                    }
                    file.exists() && file.length() > 0
                }.getOrDefault(false)
                withContext(Dispatchers.Main) {
                    if (!ready) {
                        toast("That picture could not be loaded to share.")
                        return@withContext
                    }
                    runCatching {
                        val uri = androidx.core.content.FileProvider.getUriForFile(
                            this@AiActivity, "$packageName.fileprovider", file
                        )
                        val share = Intent(Intent.ACTION_SEND)
                            .putExtra(Intent.EXTRA_STREAM, uri)
                            .setType("image/*")
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        startActivity(Intent.createChooser(share, "Share picture"))
                    }.onFailure { toast("Sharing is not available for this picture.") }
                }
            }
        })
        actions.addView(NovaUi.smallButton(this, "Close") { dlg?.dismiss() })
        column.addView(actions)
        dlg = NovaUi.dialog(this, "Picture", column)
        lifecycleScope.launch(Dispatchers.IO) {
            val bitmap = runCatching {
                if (file.exists()) decodeSampled(file.readBytes(), 1800)
                else fetchImageBytes(url)?.let { decodeSampled(it, 1800) }
            }.getOrNull()
            withContext(Dispatchers.Main) {
                if (bitmap != null) image.setImageBitmap(bitmap)
                else toast("That picture could not be loaded.")
            }
        }
    }

    private fun styledText(body: String): TextView = TextView(this).apply {
        textSize = 15f
        setTextColor(android.graphics.Color.WHITE)
        setLineSpacing(0f, 1.2f)
        // **bold** spans and # headings, kept simple and readable.
        val spans = android.text.SpannableStringBuilder()
        body.lineSequence().forEachIndexed { lineIndex, rawLine ->
            val line = rawLine.removePrefix("### ").removePrefix("## ").removePrefix("# ")
            val heading = line != rawLine
            val start = spans.length
            var rest = line
            while (true) {
                val open = rest.indexOf("**")
                if (open < 0) { spans.append(rest); break }
                val close = rest.indexOf("**", open + 2)
                if (close < 0) { spans.append(rest); break }
                spans.append(rest.substring(0, open))
                val boldStart = spans.length
                spans.append(rest.substring(open + 2, close))
                spans.setSpan(
                    android.text.style.StyleSpan(android.graphics.Typeface.BOLD),
                    boldStart, spans.length, android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
                )
                rest = rest.substring(close + 2)
            }
            if (heading) {
                spans.setSpan(
                    android.text.style.StyleSpan(android.graphics.Typeface.BOLD),
                    start, spans.length, android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
                )
                spans.setSpan(
                    android.text.style.RelativeSizeSpan(1.15f),
                    start, spans.length, android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }
            if (lineIndex < body.lineSequence().count() - 1) spans.append("\n")
        }
        text = spans
        setTextIsSelectable(true)
    }

    private fun copyText(value: String) {
        val clipboard = getSystemService(android.content.ClipboardManager::class.java)
        clipboard?.setPrimaryClip(android.content.ClipData.newPlainText("Strata", value))
        toast("Copied.")
    }

    // Links in a reply that point at files (images, videos, docs, APKs).
    private fun fileUrls(text: String): List<String> =
        Regex("https?://\\S+").findAll(text).map { it.value.trimEnd('.', ',', ')') }
            .filter { url ->
                val path = url.substringBefore('?').lowercase()
                listOf(".png", ".jpg", ".jpeg", ".gif", ".webp", ".mp4", ".mov", ".pdf", ".apk",
                    ".txt", ".md", ".zip", ".mp3", ".wav", ".doc", ".docx", ".csv", ".json")
                    .any { path.endsWith(it) }
            }.toList()

    private fun saveFileUrl(url: String) {
        toast("Saving the file...")
        lifecycleScope.launch(Dispatchers.IO) {
            val name = NovaMedia.saveUrlToDownloads(this@AiActivity, url)
            withContext(Dispatchers.Main) {
                toast(if (name != null) "Saved to Download/Strata: $name" else "Could not save that file.")
            }
        }
    }

    // A numbered list at the very end of a reply, as tappable choices.
    private fun trailingChoices(text: String): List<String> {
        val lines = text.lineSequence().map { it.trim() }.toList()
        val choices = mutableListOf<String>()
        for (line in lines.asReversed()) {
            if (line.isBlank()) break
            val option = Regex("^(\\d+)[.)]\\s+(.+)$").matchEntire(line)?.groupValues?.get(2)?.trim()
            if (option.isNullOrBlank() || option.length > 80) break
            choices += option
            if (choices.size >= 6) break
        }
        return choices.reversed()
    }

    private fun refreshMode() {
        modeChips.forEach { (mode, chip) ->
            val active = mode == inputMode
            chip.setTextColor(if (active) Color.WHITE else NovaUi.primaryText(this))
            chip.background = getDrawable(if (active) R.drawable.bg_nova_primary else R.drawable.bg_nova_chip)
            chip.typeface = if (active) android.graphics.Typeface.DEFAULT_BOLD else android.graphics.Typeface.DEFAULT
        }
        if (::modeLabel.isInitialized) {
            modeLabel.text = when (inputMode) {
                InputMode.AUTO ->
                    "Auto: I answer questions, and do tasks on the phone by myself. Try \"open the clock\"."
                InputMode.AGENT ->
                    "The agent will work on the phone live. Watch the screen panel, stop anytime, minimize to keep watching."
                InputMode.CHAT -> "Ask anything. Try \"remember ...\" or \"what do you remember\"."
            }
        }
        if (::input.isInitialized) {
            input.hint = when (inputMode) {
                InputMode.AGENT -> "Tell the agent what to do..."
                else -> "Message ${FeatureStore.aiName(this).ifBlank { "Strata" }}..."
            }
        }
    }

    // A message that asks for something to be done on the phone (Auto mode
    // sends these to the agent). Verb anywhere in the opening words, so
    // "can you open the clock" counts as "open the clock" does.
    private fun looksLikeTask(text: String): Boolean {
        val t = text.trim().lowercase()
        val starters = setOf(
            "open", "launch", "start", "set", "turn", "enable", "disable", "call", "text", "send",
            "message", "search", "find", "play", "install", "uninstall", "lock", "unlock", "hide",
            "show", "add", "remove", "delete", "create", "schedule", "remind", "take", "screenshot",
            "record", "go", "navigate", "order", "book", "check", "change", "move", "rename",
            "toggle", "switch", "put", "make", "do", "close", "stop", "restart", "reboot", "dial",
            "compose", "write to", "whatsapp", "email"
        )
        val words = t.split(Regex("\\W+")).filter { it.isNotBlank() }
        if (words.take(4).any { it in starters }) return true
        // "go to settings", "turn on wifi": the verb after a polite lead-in.
        return Regex("\\b(open|launch|turn|set|enable|disable|toggle|call|dial|text|send|install|uninstall|lock|hide|show|schedule|remind|record|navigate)\\b")
            .containsMatchIn(words.take(6).joinToString(" "))
    }

    private fun sendText(raw: String) {
        val text = raw.trim()
        if (text.isEmpty()) return
        input.text = null
        val mode = if (inputMode == InputMode.AUTO) {
            if (looksLikeTask(text)) InputMode.AGENT else InputMode.CHAT
        } else inputMode
        if (mode == InputMode.AGENT) { runAgent(text); return }
        val temp = tempChat
        if (temp != null) {
            val updated = temp.copy(messages = temp.messages + FeatureStore.ChatMsg("user", text))
            tempChat = updated
            refreshMessages()
            lifecycleScope.launch(Dispatchers.IO) {
                val att = pendingAttachment.also { pendingAttachment = null; refreshAttachRow() }
                val result = AiEngine.reply(this@AiActivity, updated.messages.dropLast(1), text,
                    useMemory = tempPersonalized, saveMemory = false, attachment = att)
                val answer = result.getOrElse { "I could not answer that. ${it.message ?: ""}" }
                withContext(Dispatchers.Main) {
                    val cur = tempChat ?: return@withContext
                    tempChat = cur.copy(messages = cur.messages + FeatureStore.ChatMsg("assistant", answer))
                    refreshMessages()
                    avatarResponded(answer)
                    if (!resumed) {
                        val who = FeatureStore.aiName(this@AiActivity).ifBlank { "Strata" }
                        FeatureStore.notifyAi(this@AiActivity, who, answer)
                    }
                }
            }
            return
        }
        val att = pendingAttachment.also { pendingAttachment = null; refreshAttachRow() }
        AiEngine.sendChatMessage(this, chatId, text, useMemory = true, saveMemory = true, attachment = att) { answer ->
            runOnUiThread {
                if (resumed) refreshMessages()
                avatarResponded(answer)
                maybeNameChat(chatId)
            }
        }
        // Show the user's bubble at once, then the stored reply lands via onDone.
        val local = (FeatureStore.chats(this).firstOrNull { it.id == chatId }?.messages.orEmpty())
        if (local.lastOrNull()?.text != text) refreshMessages() else refreshMessages()
    }

    // A chat answer just landed: the avatar presents it (responding) for a
    // moment, or shakes its head on a failure, then settles back to idle.
    // The busy flow already drove it to thinking while waiting.
    private fun avatarResponded(answer: String) {
        if (!::avatar.isInitialized) return
        if (answer.startsWith("I could not answer")) {
            avatar.state = AvatarState.ERROR
            return
        }
        avatar.state = AvatarState.RESPONDING
        avatar.postDelayed({
            if (::avatar.isInitialized && avatar.state == AvatarState.RESPONDING) {
                avatar.state = AvatarState.IDLE
            }
        }, RESPONDING_HOLD_MS)
    }

    private fun setThinking(on: Boolean) {
        if (!::dotsView.isInitialized) return
        dotsAnimator?.cancel()
        if (!on) {
            dotsView.visibility = View.GONE
            return
        }
        dotsView.visibility = View.VISIBLE
        dotsAnimator = android.animation.ObjectAnimator.ofFloat(dotsView, "alpha", 1f, 0.2f).apply {
            duration = 450
            repeatMode = android.animation.ValueAnimator.REVERSE
            repeatCount = android.animation.ValueAnimator.INFINITE
            start()
        }
    }

    // The agent's work reads as a conversation: the instruction goes into the
    // chat, every step shows on the live screen, and the final summary is one
    // assistant message when the task ends.
    // The pinned stop: ends the task wherever the panel has scrolled to.
    private fun stopAgentTask() {
        AgentControl.stopRequested = true
        agentJob?.cancel()
        agentRunning = false
        AgentOverlay.hide()
        AgentStopButton.hide()
        if (::avatar.isInitialized) avatar.state = AvatarState.IDLE
        setThinking(false)
        if (::stopTaskButton.isInitialized) stopTaskButton.visibility = View.GONE
        if (::liveStatus.isInitialized) liveStatus.text = "Agent stopped."
        appendAssistant("Agent stopped.")
        toast("Agent stopped.")
    }

    // One agent step, on the UI thread: the live panel, the confirmation
    // row, the screenshot, the floating panel, and the avatar's state
    // (focused while a committal step waits, working through the rest).
    private fun onAgentStepUi(update: AgentEngine.StepUpdate) {
        runOnUiThread {
            liveStatus.text = update.status
            if (::avatar.isInitialized) {
                avatar.state = if (update.confirmAction != null) {
                    AvatarState.TOOL
                } else {
                    AvatarState.WORKING
                }
            }
            if (update.confirmAction != null) {
                confirmRow.visibility = View.VISIBLE
                confirmLabelView.text = "The agent wants to: ${update.confirmAction}. Allow it?"
            } else {
                confirmRow.visibility = View.GONE
            }
            update.screenshot?.let {
                liveImage.visibility = View.VISIBLE
                liveImage.setImageBitmap(it)
            }
            if (AgentOverlay.isShowing()) {
                AgentOverlay.update(update.status, update.screenshot, update.confirmAction)
            }
        }
    }

    // The floating stop button (on by default): over everything while the
    // agent works, unless the minimized panel is up instead. Needs Display
    // over other apps; without it, nothing shows (the panel's own
    // permission ask is unchanged).
    private fun showFloatingStopIfEnabled() {
        if (FeatureStore.agentFloatingStopEnabled(this)) {
            AgentStopButton.show(applicationContext) { AgentControl.stopRequested = true }
        }
    }

    // The avatar's closing state for a finished run: a hop on success, a
    // small shake on failure, straight back to idle when stopped.
    private fun agentFinishState(result: Result<String>): AvatarState = when {
        AgentControl.stopRequested -> AvatarState.IDLE
        result.isSuccess -> AvatarState.COMPLETED
        else -> AvatarState.ERROR
    }

    private fun runAgent(instruction: String) {
        AgentControl.stopRequested = false
        agentRunning = true
        val panelOn = FeatureStore.agentPanelEnabled(this)
        livePanel.visibility = if (panelOn) View.VISIBLE else View.GONE
        showFloatingStopIfEnabled()
        if (::stopTaskButton.isInitialized) stopTaskButton.visibility = View.VISIBLE
        liveStatus.text = "Starting agent..."
        setThinking(true)
        appendUser(instruction)
        refreshMessages()
        messagesScroll?.scrollTo(0, 0)
        agentJob?.cancel()
        agentJob = lifecycleScope.launch(Dispatchers.IO) {
            var lastSay = ""
            val result = AgentEngine.runTask(this@AiActivity, instruction) { update ->
                if (update.status.isNotBlank()) lastSay = update.status
                if (update.summary.isNotBlank()) lastSay = update.summary
                onAgentStepUi(update)
            }
            withContext(Dispatchers.Main) {
                agentRunning = false
                AgentStopButton.hide()
                if (::avatar.isInitialized) {
                    avatar.state = agentFinishState(result)
                }
                if (::stopTaskButton.isInitialized) stopTaskButton.visibility = View.GONE
                setThinking(false)
                // Always a closing line, whichever way it ended.
                val closing = result.getOrElse {
                    if (lastSay.isNotBlank()) lastSay
                    else "The agent could not finish: ${it.message ?: "unknown error"}"
                }
                if (closing.isNotBlank()) appendAssistant(closing)
                // The agent may have changed my avatar (or name) on the way.
                refreshHeader()
                if (!resumed) FeatureStore.notifyAi(this@AiActivity, "Agent finished", closing)
            }
        }
    }

    private fun appendUser(text: String) {
        if (text.isBlank()) return
        val temp = tempChat
        if (temp != null) {
            tempChat = temp.copy(messages = temp.messages + FeatureStore.ChatMsg("user", text))
            return
        }
        val chat = FeatureStore.chats(this).firstOrNull { it.id == chatId } ?: FeatureStore.mainChat(this)
        FeatureStore.putChat(this, chat.copy(messages = chat.messages + FeatureStore.ChatMsg("user", text)))
    }

    private fun appendAssistant(text: String) {
        if (text.isBlank()) return
        val temp = tempChat
        if (temp != null) {
            tempChat = temp.copy(messages = temp.messages + FeatureStore.ChatMsg("assistant", text))
        } else {
            val chat = FeatureStore.chats(this).firstOrNull { it.id == chatId } ?: FeatureStore.mainChat(this)
            if (chat.messages.lastOrNull()?.text != text) {
                FeatureStore.putChat(this, chat.copy(messages = chat.messages + FeatureStore.ChatMsg("assistant", text)))
            }
        }
        refreshMessages()
    }

    // -- Temporary chat --------------------------------------------------------

    private fun refreshTempRow() {
        if (!::tempRow.isInitialized) return
        tempRow.removeAllViews()
        if (tempChat == null) { tempRow.visibility = View.GONE; return }
        tempRow.visibility = View.VISIBLE
        tempRow.addView(NovaUi.body(this,
            "Temporary chat. Nothing here is saved or remembered, and it disappears when you leave it.", 13f))
        val row = NovaUi.row(this)
        val personalize = CheckBox(this).apply {
            text = "Personalize (use my memory, still save nothing)"
            isChecked = tempPersonalized
            setTextColor(NovaUi.primaryText(this@AiActivity))
            setOnCheckedChangeListener { _, checked -> tempPersonalized = checked }
        }
        row.addView(personalize, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(NovaUi.smallButton(this, "Add as side chat") { promoteTemp() })
        row.addView(NovaUi.smallButton(this, "Discard") {
            tempChat = null; refreshHeader(); refreshMessages(); toast("Temporary chat deleted.")
        })
        tempRow.addView(row)
    }

    private fun promoteTemp() {
        val temp = tempChat ?: return
        val side = FeatureStore.newSideChat(this, "Side chat")
        FeatureStore.putChat(this, side.copy(title = "From temporary", messages = temp.messages))
        tempChat = null
        chatId = side.id
        refreshHeader(); refreshMessages()
        toast("Saved as a side chat. Everything in it is now part of my memory of our conversations.")
    }

    // -- Dialogs ----------------------------------------------------------------

    // Button actions never take the screen down: a failure becomes a
    // readable toast instead of a crash.
    private fun safeAction(label: String, block: () -> Unit) {
        runCatching { block() }.onFailure {
            toast("$label failed: ${it.message ?: "unknown error"}")
        }
    }

    private fun dialog(title: String, view: View): android.app.Dialog {
        NovaUi.darkCard(this, view)
        return NovaUi.dialog(this, title, view)
    }

    private fun showNameSetup(editing: Boolean = false) {
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(NovaUi.body(this, "What should I be called? Pick one or write your own. You can rename me later."))
        val nameInput = NovaUi.input(this, "Name")
        nameInput.setText(FeatureStore.aiName(this))
        val suggestions = NovaUi.row(this)
        FeatureStore.NAME_SUGGESTIONS.forEach { suggestion ->
            suggestions.addView(NovaUi.smallButton(this, suggestion) { nameInput.setText(suggestion) })
        }
        val scroll = android.widget.HorizontalScrollView(this).apply { addView(suggestions) }
        column.addView(scroll)
        column.addView(nameInput)
        // (name field)
        column.addView(NovaUi.body(this, "Avatar colour"))
        val colors = listOf(
            "#7C8CFF" to "Indigo", "#2EC4B6" to "Teal", "#FF8C42" to "Orange",
            "#EF476F" to "Rose", "#8AC926" to "Green", "#FFD166" to "Amber"
        )
        val colorRow = NovaUi.row(this)
        var chosen = FeatureStore.aiAvatarColor(this)
        colors.forEach { (hex, label) ->
            colorRow.addView(NovaUi.smallButton(this, label) {
                chosen = hex; FeatureStore.setAiAvatarColor(this, hex); refreshHeader()
            })
        }
        column.addView(colorRow)
        column.addView(NovaUi.body(this, "Avatar style (long-press my avatar in chat to change later)"))
        AVATAR_STYLES.chunked(4).forEach { chunk ->
            val styleRow = NovaUi.row(this)
            chunk.forEach { (value, label) ->
                styleRow.addView(NovaUi.smallButton(this, label) {
                    FeatureStore.setAvatarStyle(this, value)
                    FeatureStore.clearDiceBearAvatar(this)
                    refreshHeader()
                    refreshMessages()
                })
            }
            column.addView(styleRow)
        }
        var dlg: android.app.Dialog? = null
        column.addView(NovaUi.button(this, "Save name") {
            val value = nameInput.text.toString().trim()
            if (value.isNotBlank()) {
                FeatureStore.setAiName(this, value)
                if (chosen.isNotBlank()) FeatureStore.setAiAvatarColor(this, chosen)
                dlg?.dismiss()
                refreshHeader(); refreshMessages()
                toast("I am $value now.")
            } else toast("Write a name first.")
        })
        dlg = NovaUi.dialog(
            this, if (editing) "Rename the assistant" else "Meet your assistant", column
        )
        dlg?.setCancelable(editing)
    }

    private fun showAvatarPicker() {
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(NovaUi.body(this,
            "Pick my face. DiceBear suggestions first — tap one, hit Save, done. " +
                "Or describe one and I will design it. I also change it when you ask in chat or tell the agent to."))
        // The choice being previewed: a DiceBear config, a built-in style,
        // or (untouched) whatever is already saved.
        var draftDice: DiceBearConfig? = null
        var draftStyle: String? = null
        val preview = AgentAvatarView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                NovaUi.dp(this@AiActivity, 96), NovaUi.dp(this@AiActivity, 96)
            )
            applyCurrent(this@AiActivity)
            name = FeatureStore.aiName(this@AiActivity).ifBlank { "Strata" }
            val hex = FeatureStore.aiAvatarColor(this@AiActivity)
            if (hex.isNotBlank()) runCatching { accentColor = Color.parseColor(hex) }
        }
        val previewRow = NovaUi.row(this).apply { gravity = Gravity.CENTER_HORIZONTAL }
        previewRow.addView(preview)
        column.addView(previewRow)
        fun selectDice(config: DiceBearConfig) {
            draftDice = config
            draftStyle = null
            preview.showDiceBear(config)
        }
        fun selectBuiltin(style: String) {
            draftStyle = style
            draftDice = null
            preview.showBuiltin(style)
        }
        // DiceBear suggestions, an AI-designed face, then the drawn styles.
        avatarDiceSection(column) { config -> selectDice(config) }
        avatarAiSection(column) { config -> selectDice(config) }
        avatarOptionsSection(column) { style -> selectBuiltin(style) }
        var dlg: android.app.Dialog? = null
        column.addView(NovaUi.button(this, "Build my own avatar…") {
            dlg?.dismiss()
            showAvatarBuilder()
        })
        column.addView(NovaUi.smallButton(this, "Rename me") { showNameSetup(editing = true) })
        column.addView(NovaUi.button(this, "Save avatar") {
            draftDice?.let { config ->
                FeatureStore.setDiceBearAvatar(this@AiActivity, config)
                FeatureStore.setDiceBearDraft(this@AiActivity, config)
            }
            draftStyle?.let { style ->
                FeatureStore.setAvatarStyle(this@AiActivity, style)
                FeatureStore.clearDiceBearAvatar(this@AiActivity)
            }
            refreshHeader()
            refreshMessages()
            if (draftDice != null || draftStyle != null) toast("Avatar saved — that's me now.")
            dlg?.dismiss()
        })
        dlg = dialog("Avatar", column)
    }

    // The DiceBear section of the avatar picker: a random suggestion grid
    // (fresh batch on "More suggestions"); tapping a face previews it.
    private fun avatarDiceSection(column: LinearLayout, onSelect: (DiceBearConfig) -> Unit) {
        column.addView(NovaUi.title(this, "DiceBear", 17f))
        val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(grid)
        val status = NovaUi.body(this, "Loading suggestions…", 13f)
        column.addView(status)
        loadDiceBatch(grid, status, onSelect)
        column.addView(NovaUi.smallButton(this, "More suggestions") {
            loadDiceBatch(grid, status, onSelect)
        })
    }

    private fun loadDiceBatch(
        grid: LinearLayout,
        status: TextView,
        onSelect: (DiceBearConfig) -> Unit
    ) {
        status.text = "Loading suggestions…"
        grid.removeAllViews()
        val batch = DiceBear.randomBatch(
            DICE_BATCH_COUNT,
            seed = FeatureStore.aiName(this).ifBlank { null }
        )
        batch.chunked(DICE_GRID_COLS).forEach { chunk ->
            val row = NovaUi.row(this)
            chunk.forEach { config -> row.addView(diceThumb(config, onSelect)) }
            grid.addView(row)
        }
        status.text = "Tap one to preview it above."
    }

    private fun diceThumb(config: DiceBearConfig, onSelect: (DiceBearConfig) -> Unit): View {
        val thumb = android.widget.ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                NovaUi.dp(this@AiActivity, DICE_THUMB_DP), NovaUi.dp(this@AiActivity, DICE_THUMB_DP)
            ).apply {
                marginEnd = NovaUi.dp(this@AiActivity, DICE_THUMB_GAP_DP)
                bottomMargin = NovaUi.dp(this@AiActivity, DICE_THUMB_GAP_DP)
            }
            scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            contentDescription = config.style
            setOnClickListener { onSelect(config) }
        }
        lifecycleScope.launch(Dispatchers.IO) {
            val bitmap = DiceBear.fetchBitmap(this@AiActivity, config, DICE_THUMB_PX)
            withContext(Dispatchers.Main) {
                if (bitmap != null) thumb.setImageBitmap(bitmap)
            }
        }
        return thumb
    }

    // The Create-with-AI section of the avatar picker: describe a face,
    // the assistant designs it, the preview shows it.
    private fun avatarAiSection(column: LinearLayout, onSelect: (DiceBearConfig) -> Unit) {
        column.addView(NovaUi.title(this, "Create with AI", 17f))
        val describe = EditText(this).apply {
            hint = "A pixel-art robot with blue eyes…"
            setSingleLine(true)
            setTextColor(NovaUi.primaryText(this@AiActivity))
        }
        column.addView(describe)
        val status = NovaUi.body(this, "", 13f)
        column.addView(NovaUi.button(this, "Create avatar") {
            val text = describe.text?.toString().orEmpty().trim()
            if (text.isBlank()) {
                toast("Describe the avatar first.")
                return@button
            }
            status.text = "Thinking of a face…"
            lifecycleScope.launch {
                val config = diceBearFromAi(text)
                withContext(Dispatchers.Main) {
                    onSelect(config)
                    status.text = "A ${config.style} — Save it, or describe changes and create again."
                }
            }
        })
        column.addView(status)
    }

    // Avatar Options: the original drawn styles, as alternatives.
    private fun avatarOptionsSection(column: LinearLayout, onSelect: (String) -> Unit) {
        column.addView(NovaUi.title(this, "Avatar Options", 17f))
        column.addView(NovaUi.body(this,
            "The built-in drawn faces. Picking one replaces the DiceBear avatar.", 13f))
        AVATAR_STYLES.chunked(4).forEach { chunk ->
            val row = NovaUi.row(this)
            chunk.forEach { (value, label) ->
                row.addView(NovaUi.smallButton(this, label) { onSelect(value) })
            }
            column.addView(row)
        }
    }

    // A DiceBear config designed by the assistant from a description: the
    // model answers with one JSON object (the same AVATAR_JSON shape chat
    // uses), validated against the known styles/options; anything unusable
    // falls back to the keyword design, so Create always yields a face.
    private suspend fun diceBearFromAi(description: String): DiceBearConfig {
        val prompt = "Design a DiceBear avatar for this description: \"$description\". " +
            "Reply with ONLY one JSON object like " +
            "{\"style\":\"pixel-art\",\"seed\":\"Strata\"," +
            "\"options\":{\"backgroundColor\":\"60a5fa\",\"radius\":50}}. " +
            "Style must be one of: adventurer, big-smile, bottts, dylan, fun-emoji, lorelei, micah, " +
            "miniavs, notionists, open-peeps, personas, pixel-art, avataaars, thumbs. " +
            "Options only from: backgroundColor (hex without #, or omit), eyes, hair, hairColor, " +
            "skinColor, glasses, radius. Seed: one short memorable word."
        val raw = AiEngine.askOnce(this, prompt).getOrNull()
        val config = raw?.let { text ->
            val start = text.indexOf('{')
            val end = text.lastIndexOf('}')
            if (start >= 0 && end > start) {
                runCatching {
                    DiceBearConfig.fromJson(JSONObject(text.substring(start, end + 1)))
                }.getOrNull()
            } else {
                null
            }
        }
        return config ?: DiceBear.fromDescription(
            description,
            base = FeatureStore.diceBearDraft(this) ?: FeatureStore.diceBearConfig(this)
        )
    }

    // The DiceBear design carried in an assistant reply (its AVATAR_JSON
    // line), or null when the reply carries none.
    private fun avatarConfigFromText(text: String): DiceBearConfig? {
        val match = AVATAR_JSON_REGEX.find(text) ?: return null
        return runCatching {
            DiceBearConfig.fromJson(JSONObject(match.groupValues[1]))
        }.getOrNull()
    }

    // The reply as it should read: the AVATAR_JSON line is machinery, not
    // prose, so it comes out (the preview card shows the design instead).
    private fun stripAvatarMarker(text: String): String =
        text.lineSequence()
            .filter { !it.contains(AVATAR_JSON_MARKER) }
            .joinToString("\n")
            .trim()

    // The designed avatar, as a card under the reply: its face, and Save /
    // Discard while it is not the worn one. Saving wears it everywhere at
    // once (header, message rows); follow-up messages adjust from it.
    private fun addAvatarCard(content: LinearLayout, config: DiceBearConfig?) {
        if (config == null) return
        FeatureStore.setDiceBearDraft(this, config)
        content.addView(avatarPreviewCard(config))
    }

    private fun avatarPreviewCard(config: DiceBearConfig): View {
        val saved = FeatureStore.diceBearConfig(this) == config
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            NovaUi.cardBackground(this@AiActivity, this)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = NovaUi.dp(this@AiActivity, 6) }
        }
        val thumb = AgentAvatarView(this).apply {
            animate = false
            layoutParams = LinearLayout.LayoutParams(
                NovaUi.dp(this@AiActivity, AVATAR_CARD_THUMB_DP),
                NovaUi.dp(this@AiActivity, AVATAR_CARD_THUMB_DP)
            ).apply { marginEnd = NovaUi.dp(this@AiActivity, 10) }
            showDiceBear(config)
        }
        card.addView(thumb)
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(NovaUi.body(this,
            if (saved) "Saved — this is me now." else "New DiceBear me (${config.style}).", 13f))
        if (!saved) {
            texts.addView(NovaUi.body(this,
                "Tap Save to wear it, or ask for changes.", 12f))
            val buttons = NovaUi.row(this)
            buttons.addView(NovaUi.smallButton(this, "Save avatar") {
                FeatureStore.setDiceBearAvatar(this@AiActivity, config)
                FeatureStore.setDiceBearDraft(this@AiActivity, config)
                refreshHeader()
                refreshMessages()
                toast("Avatar saved — that's me now.")
            })
            buttons.addView(NovaUi.smallButton(this, "Discard") {
                (card.parent as? ViewGroup)?.removeView(card)
                toast("Discarded. Ask for changes any time.")
            })
            texts.addView(buttons)
        }
        card.addView(texts)
        return card
    }

    // The avatar builder: pick a species (person, cat, owl, dog, fox),
    // then its colours and features, with a live preview. Saved as the
    // CUSTOM avatar; the assistant can also build one from a description
    // in chat ("make your avatar a blonde woman with glasses").
    private fun showAvatarBuilder() {
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        var params = FeatureStore.customAvatarParams(this)
            ?: NovaAvatarView.AvatarParams()
        val preview = NovaAvatarView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                NovaUi.dp(this@AiActivity, 96), NovaUi.dp(this@AiActivity, 96)
            )
            style = "CUSTOM"
            customParams = params
            name = FeatureStore.aiName(this@AiActivity).ifBlank { "Strata" }
            val hex = FeatureStore.aiAvatarColor(this@AiActivity)
            if (hex.isNotBlank()) runCatching { accentColor = Color.parseColor(hex) }
        }
        val previewRow = NovaUi.row(this).apply { gravity = Gravity.CENTER_HORIZONTAL }
        previewRow.addView(preview)
        column.addView(previewRow)
        val options = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(options)

        fun refresh() {
            preview.customParams = params
            preview.invalidate()
            options.removeAllViews()
            // Species.
            options.addView(NovaUi.body(this, "Species", 13f, NovaUi.primaryText(this)))
            val speciesRow = NovaUi.row(this)
            listOf(
                "HUMAN" to "Person", "CAT" to "Cat", "OWL" to "Owl",
                "DOG" to "Dog", "FOX" to "Fox"
            ).forEach { (value, label) ->
                val active = params.species == value
                speciesRow.addView(NovaUi.smallButton(this, if (active) "[$label]" else label) {
                    params = params.copy(species = value)
                    refresh()
                })
            }
            options.addView(speciesRow)
            if (params.species == "HUMAN") {
                options.addView(NovaUi.body(this, "Skin tone", 13f, NovaUi.primaryText(this)))
                val skins = listOf(
                    0xFFFFDFC4.toInt() to "Fair", 0xFFF1C27D.toInt() to "Light",
                    0xFFE0AC69.toInt() to "Tan", 0xFFC68642.toInt() to "Honey",
                    0xFF8D5524.toInt() to "Brown", 0xFF6B4226.toInt() to "Deep"
                )
                skins.chunked(3).forEach { chunk ->
                    val r = NovaUi.row(this)
                    chunk.forEach { (hex, label) ->
                        r.addView(NovaUi.smallButton(this, if (params.skin == hex) "[$label]" else label) {
                            params = params.copy(skin = hex); refresh()
                        })
                    }
                    options.addView(r)
                }
                options.addView(NovaUi.body(this, "Hair colour", 13f, NovaUi.primaryText(this)))
                val hairs = listOf(
                    0xFF4A3226.toInt() to "Brown", 0xFF171717.toInt() to "Black",
                    0xFFE8C872.toInt() to "Blonde", 0xFFA04020.toInt() to "Red",
                    0xFFC0C4CC.toInt() to "Silver", 0xFFB5522D.toInt() to "Ginger"
                )
                hairs.chunked(3).forEach { chunk ->
                    val r = NovaUi.row(this)
                    chunk.forEach { (hex, label) ->
                        r.addView(NovaUi.smallButton(this, if (params.hair == hex) "[$label]" else label) {
                            params = params.copy(hair = hex); refresh()
                        })
                    }
                    options.addView(r)
                }
                options.addView(NovaUi.body(this, "Hair style", 13f, NovaUi.primaryText(this)))
                val styles = listOf(
                    0 to "Bob", 1 to "Short", 2 to "Curly", 3 to "Bun",
                    4 to "Side-swept", 5 to "Spiky", 6 to "Long"
                )
                styles.chunked(4).forEach { chunk ->
                    val r = NovaUi.row(this)
                    chunk.forEach { (value, label) ->
                        r.addView(NovaUi.smallButton(this, if (params.hairStyle == value) "[$label]" else label) {
                            params = params.copy(hairStyle = value); refresh()
                        })
                    }
                    options.addView(r)
                }
                options.addView(CheckBox(this).apply {
                    text = "Glasses"
                    isChecked = params.glasses
                    setTextColor(NovaUi.primaryText(this@AiActivity))
                    setOnCheckedChangeListener { _, on ->
                        params = params.copy(glasses = on); refresh()
                    }
                })
            } else {
                options.addView(NovaUi.body(this, "Fur colour", 13f, NovaUi.primaryText(this)))
                val furs = listOf(
                    0xFFE8944A.toInt() to "Ginger", 0xFFE07B39.toInt() to "Orange",
                    0xFF8B5A2B.toInt() to "Brown", 0xFFA9825A.toInt() to "Tan",
                    0xFF9AA0A6.toInt() to "Grey", 0xFF333338.toInt() to "Black",
                    0xFFF2E8D5.toInt() to "Cream"
                )
                furs.chunked(4).forEach { chunk ->
                    val r = NovaUi.row(this)
                    chunk.forEach { (hex, label) ->
                        r.addView(NovaUi.smallButton(this, if (params.fur == hex) "[$label]" else label) {
                            params = params.copy(fur = hex); refresh()
                        })
                    }
                    options.addView(r)
                }
            }
        }
        refresh()
        var dlg: android.app.Dialog? = null
        val buttons = NovaUi.row(this)
        buttons.addView(NovaUi.smallButton(this, "Surprise me") {
            val species = listOf("HUMAN", "CAT", "OWL", "DOG", "FOX").random()
            val rnd = kotlin.random.Random
            params = params.copy(
                species = species,
                skin = listOf(0xFFFFDFC4, 0xFFF1C27D, 0xFFE0AC69, 0xFFC68642, 0xFF8D5524, 0xFF6B4226)
                    .random().toInt(),
                hair = listOf(0xFF4A3226, 0xFF171717, 0xFFE8C872, 0xFFA04020, 0xFFC0C4CC, 0xFFB5522D)
                    .random().toInt(),
                hairStyle = rnd.nextInt(7),
                glasses = rnd.nextBoolean(),
                fur = listOf(0xFFE8944A, 0xFFE07B39, 0xFF8B5A2B, 0xFFA9825A, 0xFF9AA0A6, 0xFF333338, 0xFFF2E8D5)
                    .random().toInt()
            )
            refresh()
        })
        buttons.addView(NovaUi.smallButton(this, "Use this avatar") {
            FeatureStore.setCustomAvatar(this@AiActivity, params)
            refreshHeader()
            refreshMessages()
            dlg?.dismiss()
            toast("Custom avatar saved — that's me now.")
        })
        column.addView(buttons)
        dlg = dialog("Build your avatar", column)
    }

    // Delete whatever chat is open (a Discuss side chat, any side chat, or
    // the temporary one). The main chat cannot be deleted, only cleared
    // from the Chats list.
    private fun deleteCurrentChat() {
        val temp = tempChat
        if (temp != null) {
            tempChat = null
            chatId = FeatureStore.MAIN_ID
            refreshHeader(); refreshMessages()
            toast("Temporary chat discarded.")
            return
        }
        if (chatId == FeatureStore.MAIN_ID) {
            toast("The main chat cannot be deleted. Clear it from Chats if you want it empty.")
            return
        }
        val title = FeatureStore.chats(this)
            .firstOrNull { it.id == chatId }?.title?.ifBlank { "Side chat" } ?: "Side chat"
        NovaUi.confirm(this, title, "Delete this chat and all its messages?", "Delete") {
            FeatureStore.deleteChat(this, chatId)
            chatId = FeatureStore.MAIN_ID
            refreshHeader(); refreshMessages()
            toast("Chat deleted.")
        }
    }

    private fun showAiSettings() {
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(NovaUi.body(this,
            "Small everyday choices for the chat screen. Everything takes effect at once."))
        val hideVoice = CheckBox(this).apply {
            text = "Hide the voice button"
            isChecked = FeatureStore.hideAiVoiceButton(this@AiActivity)
            setTextColor(NovaUi.primaryText(this@AiActivity))
            setOnCheckedChangeListener { _, checked ->
                FeatureStore.setHideAiVoiceButton(this@AiActivity, checked)
                applyVoiceButtonVisibility()
            }
        }
        column.addView(hideVoice)
        column.addView(NovaUi.body(this,
            "Voice turns speech into a message with the microphone button beside the message box. " +
                "Hide it when the attach and send symbols are all you use — turn this off to bring it back.", 13f))
        val floatingStop = CheckBox(this).apply {
            text = "Floating stop button while the agent works"
            isChecked = FeatureStore.agentFloatingStopEnabled(this@AiActivity)
            setTextColor(NovaUi.primaryText(this@AiActivity))
            setOnCheckedChangeListener { _, checked ->
                FeatureStore.setAgentFloatingStopEnabled(this@AiActivity, checked)
                if (checked && !agentRunning) {
                    // Nothing to stop yet; the button appears with the next task.
                } else if (checked && agentRunning) {
                    AgentStopButton.show(applicationContext) { AgentControl.stopRequested = true }
                } else {
                    AgentStopButton.hide()
                }
                if (checked && !AgentOverlay.canDraw(this@AiActivity)) {
                    toast("The floating button needs Display over other apps; the agent's Stop in chat always works.")
                }
            }
        }
        column.addView(floatingStop)
        column.addView(NovaUi.body(this,
            "A small Stop button floats over everything while the agent drives the phone, " +
                "so a task can be stopped from any app. " +
                "Drag it to move it; tap it to stop. Needs Display over other apps.", 13f))
        val showAvatar = CheckBox(this).apply {
            text = "Show my avatar"
            isChecked = FeatureStore.avatarVisible(this@AiActivity)
            setTextColor(NovaUi.primaryText(this@AiActivity))
            setOnCheckedChangeListener { _, checked ->
                FeatureStore.setAvatarVisible(this@AiActivity, checked)
                refreshHeader()
                refreshMessages()
            }
        }
        column.addView(showAvatar)
        column.addView(NovaUi.body(this,
            "My face in the header and beside my messages. Hide it and the chat is " +
                "text-only; the avatar itself is unchanged.", 13f))
        dialog("AI settings", column)
    }

    private fun showMoreMenu() {
        NovaUi.menu(
            this, "Strata",
            listOf(
                "Memory", "Soul", "Scheduled tasks", "Feed posts", "AI images", "Media",
                "Screenshot", "Record the screen", "AI settings", "Rename me", "Avatar",
                "Delete this chat"
            )
        ) { which ->
            when (which) {
                0 -> safeAction("Memory") { showMemory() }
                1 -> safeAction("Soul") { showSoul() }
                2 -> safeAction("Tasks") { showTasks() }
                3 -> safeAction("Feed posts") { showPosts() }
                4 -> safeAction("AI images") { startActivity(Intent(this, AiImageActivity::class.java)) }
                5 -> safeAction("Media") { startActivity(Intent(this, MediaActivity::class.java)) }
                6 -> safeAction("Screenshot") { takeScreenshotNow() }
                7 -> safeAction("Record") { toggleRecording() }
                8 -> safeAction("AI settings") { showAiSettings() }
                9 -> safeAction("Rename") { showNameSetup(editing = true) }
                10 -> safeAction("Avatar") { showAvatarPicker() }
                else -> safeAction("Delete chat") { deleteCurrentChat() }
            }
        }
    }

    private fun showChats() {
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        var dlg: android.app.Dialog? = null
        val chats = FeatureStore.chats(this)
        val ordered = listOfNotNull(chats.firstOrNull { it.id == FeatureStore.MAIN_ID }) +
            chats.filter { it.id != FeatureStore.MAIN_ID }
        ordered.forEach { chat ->
            val row = NovaUi.row(this)
            // The title takes the space the buttons leave: a long name
            // ellipsizes instead of pushing Rename/Delete off the row.
            row.addView(NovaUi.smallButton(this, chat.title.ifBlank { "Chat" }) {
                tempChat = null; chatId = chat.id; refreshHeader(); refreshMessages()
                dlg?.dismiss()
            }.apply {
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(NovaUi.smallButton(this, "Rename") { renameChat(chat.id) })
            if (chat.id == FeatureStore.MAIN_ID) {
                row.addView(NovaUi.smallButton(this, "Clear") {
                    FeatureStore.clearChat(this, chat.id); refreshMessages(); toast("Main chat cleared.")
                })
            } else {
                row.addView(NovaUi.smallButton(this, "Delete") {
                    FeatureStore.deleteChat(this, chat.id)
                    if (chatId == chat.id) chatId = FeatureStore.MAIN_ID
                    refreshHeader(); refreshMessages()
                    dlg?.dismiss(); toast("Chat deleted.")
                })
            }
            column.addView(row)
        }
        column.addView(NovaUi.button(this, "New side chat") {
            val chat = FeatureStore.newSideChat(this)
            tempChat = null; chatId = chat.id; refreshHeader(); refreshMessages()
            dlg?.dismiss()
            toast("Side chat started.")
        })
        column.addView(NovaUi.button(this, "Temporary chat (not saved)") {
            tempChat = FeatureStore.Chat("temp", "Temporary"); tempPersonalized = false
            refreshHeader(); refreshMessages()
            dlg?.dismiss()
        })
        dlg = dialog("Chats", column)
    }

    private fun renameChat(id: String) {
        val chat = FeatureStore.chats(this).firstOrNull { it.id == id } ?: return
        val field = NovaUi.input(this, "Chat name")
        field.setText(chat.title)
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(field)
        var dlg: android.app.Dialog? = null
        column.addView(NovaUi.button(this, "Save name") {
            val name = field.text?.toString()?.trim().orEmpty()
            if (name.isNotBlank()) {
                FeatureStore.putChat(this, chat.copy(title = name))
                dlg?.dismiss()
                refreshHeader()
                toast("Chat renamed.")
            }
        })
        dlg = NovaUi.dialog(this, "Rename chat", column)
    }

    // A side chat with a few messages gets a name the assistant writes,
    // instead of staying "Side chat". The user can rename it after.
    private fun maybeNameChat(id: String) {
        if (id == FeatureStore.MAIN_ID) return
        val chat = FeatureStore.chats(this).firstOrNull { it.id == id } ?: return
        if (chat.title.isNotBlank() && chat.title != "Side chat") return
        if (chat.messages.size < 3) return
        val firstUser = chat.messages.firstOrNull { it.role == "user" }?.text ?: return
        lifecycleScope.launch(Dispatchers.IO) {
            val title = AiEngine.askOnce(
                this@AiActivity,
                "Give this conversation a short title of at most five words. " +
                    "Reply with the title only, no quotes.\n\nUser: ${firstUser.take(400)}"
            ).getOrNull()?.trim()?.lineSequence()?.firstOrNull()?.take(48)
            if (title.isNullOrBlank()) return@launch
            withContext(Dispatchers.Main) {
                val current = FeatureStore.chats(this@AiActivity).firstOrNull { it.id == id } ?: return@withContext
                if (current.title.isBlank() || current.title == "Side chat") {
                    FeatureStore.putChat(this@AiActivity, current.copy(title = title))
                    refreshHeader()
                }
            }
        }
    }

    // Strata's long-term memory, organized: what the file is (the header it
    // opens with in every conversation), the facts by kind, and the tools
    // to add or forget. Facts are grouped by their opening words so
    // preferences, people and commitments read apart at a glance.
    private fun showMemory() {
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun fill() {
            column.removeAllViews()
            // About this file — the note that heads MEMORY.md.
            val about = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                NovaUi.cardBackground(this@AiActivity, this)
                setPadding(NovaUi.dp(this@AiActivity, 12), NovaUi.dp(this@AiActivity, 10),
                    NovaUi.dp(this@AiActivity, 12), NovaUi.dp(this@AiActivity, 10))
            }
            about.addView(NovaUi.body(this,
                "**About this file.** This is Strata’s long-term memory. It holds the facts and " +
                    "preferences Muse has decided are worth keeping about you and your life, " +
                    "gathered over time from your conversations and from your mail, chats, phone " +
                    "notifications, bank records and social activity. Strata reads it at the start " +
                    "of each conversation, and a background job brings it up to date after your " +
                    "conversations go quiet. It reflects Strata's understanding and can be out of " +
                    "date. You can edit anything here, or ask Strata to forget something. This " +
                    "note is not part of the file.", 13f, NovaUi.primaryText(this)))
            about.addView(NovaUi.body(this,
                "# MEMORY.md\n" +
                    "<!-- Your curated long-term memory: durable facts, preferences, and " +
                    "commitments. Keep it tight: promote what lasts here, and leave raw " +
                    "day-to-day detail in your daily notes. -->", 12f))
            column.addView(about)

            val mem = FeatureStore.memory(this)
            column.addView(NovaUi.title(this, "Remembered facts", 17f))
            if (mem.isEmpty()) {
                column.addView(NovaUi.body(this,
                    "Nothing remembered yet. Ask Strata to remember things, or add one below."))
            } else {
                column.addView(NovaUi.body(this, "${mem.size} fact(s), kept on this phone."))
                fun groupOf(fact: String): String {
                    val t = fact.lowercase()
                    return when {
                        t.startsWith("prefer") || t.contains("likes") ||
                            t.contains("favourite") || t.contains("favorite") -> "Preferences"
                        t.contains("family") || t.contains("wife") || t.contains("husband") ||
                            t.contains("mother") || t.contains("father") || t.contains("son") ||
                            t.contains("daughter") || t.contains("friend") -> "People"
                        t.contains("work") || t.contains("job") || t.contains("school") ||
                            t.contains("lives") || t.contains("live in") ||
                            t.contains("address") -> "Life and work"
                        t.startsWith("must") || t.contains("never") ||
                            t.contains("always") || t.contains("allergic") ||
                            t.contains("kosher") -> "Rules and care"
                        else -> "Facts"
                    }
                }
                mem.withIndex().groupBy { groupOf(it.value) }
                    .entries.sortedBy { it.key }.forEach { (group, items) ->
                        column.addView(NovaUi.body(this, group, 13f, NovaUi.primaryText(this)))
                        items.forEach { (index, fact) ->
                            val card = LinearLayout(this).apply {
                                orientation = LinearLayout.HORIZONTAL
                                gravity = android.view.Gravity.CENTER_VERTICAL
                                NovaUi.cardBackground(this@AiActivity, this)
                                setPadding(NovaUi.dp(this@AiActivity, 10), NovaUi.dp(this@AiActivity, 8),
                                    NovaUi.dp(this@AiActivity, 10), NovaUi.dp(this@AiActivity, 8))
                            }
                            card.addView(NovaUi.body(this, fact, 14f, NovaUi.primaryText(this)),
                                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                            card.addView(NovaUi.smallButton(this, "Forget") {
                                val updated = FeatureStore.memory(this).toMutableList()
                                    .apply { removeAt(index) }
                                FeatureStore.saveMemory(this, updated); fill()
                            })
                            card.layoutParams = LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT
                            ).apply { bottomMargin = NovaUi.dp(this@AiActivity, 6) }
                            column.addView(card)
                        }
                    }
            }
            column.addView(NovaUi.title(this, "Add or forget", 17f))
            val add = NovaUi.input(this, "Add a fact about me...")
            column.addView(add)
            column.addView(NovaUi.button(this, "Add to memory") {
                val text = add.text.toString().trim()
                if (text.isNotBlank()) { FeatureStore.remember(this, text); fill() }
            })
            column.addView(NovaUi.button(this, "Forget everything") {
                FeatureStore.saveMemory(this, emptyList()); fill(); toast("Memory cleared.")
            })
        }
        fill()
        val scroll = android.widget.ScrollView(this).apply { addView(column) }
        dialog("Memory", scroll)
    }

    private fun showSoul() {
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(NovaUi.body(this,
            "This is my soul: the persona I follow. Edit it freely. (Changing it will be flagged to you here, and I will say so in chat.)"))
        val editor = NovaUi.input(this, "SOUL.md", multiline = true)
        editor.setText(FeatureStore.soul(this))
        column.addView(editor)
        column.addView(NovaUi.button(this, "Save soul") {
            FeatureStore.setSoul(this, editor.text.toString())
            appendAssistant("I updated my soul file as you asked. I will act from the new version from now on.")
            toast("Soul saved.")
        })
        column.addView(NovaUi.button(this, "Reset soul to the default") {
            FeatureStore.resetSoul(this); editor.setText(FeatureStore.SOUL_DEFAULT); toast("Soul reset to the default.")
        })
        dialog("Soul", column)
    }

    private fun showProviders() {
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun fill() {
            column.removeAllViews()
            val current = AiProvider.of(FeatureStore.providerId(this))
            column.addView(NovaUi.body(this, "Provider: ${current.label}\nModel: ${AiClient.defaultModel(current, FeatureStore.model(this))}"))
            column.addView(NovaUi.body(this,
                "Pollinations is free and needs no sign-up. For other providers, paste a key: you can save several keys per provider and rotate between them. Keys stay on this phone."))
            AiProvider.entries.forEach { provider ->
                val marker = if (provider == current) "* " else ""
                column.addView(NovaUi.smallButton(this, "$marker${provider.label}") {
                    FeatureStore.setProviderId(this, provider.name); fill(); refreshHeader()
                })
            }
            if (current == AiProvider.CUSTOM) {
                val base = NovaUi.input(this, "Server address, e.g. https://my-host/v1")
                base.setText(FeatureStore.customBaseUrl(this))
                column.addView(base)
                column.addView(NovaUi.button(this, "Save server address") {
                    FeatureStore.setCustomBaseUrl(this, base.text.toString()); toast("Saved.")
                })
            }
            if (current.needsKey) {
                val keys = FeatureStore.apiKeys(this, current.name)
                if (keys.isEmpty()) column.addView(NovaUi.body(this, "No ${current.label} key saved yet."))
                keys.forEachIndexed { index, key ->
                    val masked = if (key.length > 7) key.take(3) + "••••••" + key.takeLast(2) else "••••••"
                    val row = NovaUi.row(this)
                    row.addView(NovaUi.body(this, "Key ${index + 1}: $masked", 13f, NovaUi.primaryText(this)),
                        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    row.addView(NovaUi.smallButton(this, if (index == 0) "Active" else "Use") {
                        val reordered = keys.toMutableList().apply { removeAt(index); add(0, key) }
                        FeatureStore.setApiKeys(this, current.name, reordered); fill()
                    })
                    row.addView(NovaUi.smallButton(this, "Delete") {
                        FeatureStore.removeApiKey(this, current.name, index); fill()
                    })
                    column.addView(row)
                }
                val keyInput = NovaUi.input(this, current.keyHint.ifBlank { "Paste an API key" })
                column.addView(keyInput)
                column.addView(NovaUi.button(this, "Add key") {
                    val value = keyInput.text.toString().trim()
                    if (value.isNotBlank()) {
                        FeatureStore.addApiKey(this, current.name, value); fill(); toast("Key saved on this phone.")
                    }
                })
            }
            // Thinking level, for the models that reason.
            val thinking = FeatureStore.thinkingLevel(this, current.name)
            val thinkRow = NovaUi.row(this)
            thinkRow.addView(NovaUi.body(this, "Thinking:", 13f, NovaUi.primaryText(this)))
            listOf("" to "Default", "LOW" to "Low", "MEDIUM" to "Medium", "HIGH" to "High")
                .forEach { (value, label) ->
                    thinkRow.addView(NovaUi.smallButton(this, if (thinking == value) "[$label]" else label) {
                        FeatureStore.setThinkingLevel(this, current.name, value)
                        fill()
                    })
                }
            column.addView(thinkRow)
            column.addView(NovaUi.smallButton(this, "How to get an API key") {
                showKeyHelp(current)
            })
            column.addView(NovaUi.button(this, "Fetch live models") {
                toast("Fetching models from ${current.label}...")
                lifecycleScope.launch(Dispatchers.IO) {
                    val key = FeatureStore.apiKey(this@AiActivity, current.name)
                    val result = AiClient.fetchModels(this@AiActivity, current, key)
                    withContext(Dispatchers.Main) {
                        val models = result.getOrElse { emptyList() }
                        if (models.isEmpty()) {
                            toast("Could not fetch models: ${result.exceptionOrNull()?.message ?: "empty list"}")
                        } else {
                            showModelPicker(current, models)
                        }
                    }
                }
            })
            val imageModelInput = NovaUi.input(this, "Image model for ${current.label} (blank = default)")
            imageModelInput.setText(FeatureStore.imageModel(this, current.name))
            column.addView(imageModelInput)
            column.addView(NovaUi.button(this, "Save image model") {
                FeatureStore.setImageModel(this, current.name, imageModelInput.text.toString())
                toast("Image model saved for ${current.label}.")
            })
            column.addView(NovaUi.body(this, "Keys stay on this phone and survive switching providers — pick a provider above and its models are still here."))

            column.addView(NovaUi.body(this, "Current model: ${AiClient.defaultModel(current, FeatureStore.model(this))}. Change it above any time."))
        }
        fill()
        dialog("Providers and keys", column)
    }

    // Where each provider's key comes from, with Gemini first: free to
    // start, and the shortest sign-up.
    private fun showKeyHelp(provider: AiProvider) {
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(NovaUi.body(this,
            "Recommended first: Gemini. It is free to start and the key takes a minute:\n" +
                "1) Open Google AI Studio. 2) Sign in with a Google account. 3) Tap Get API key.\n" +
                "4) Create API key. 5) Copy it (it starts AIza...) and paste it here under Gemini (Google).",
            13f, NovaUi.primaryText(this)))
        column.addView(NovaUi.button(this, "Open the Gemini key page") {
            runCatching {
                startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://aistudio.google.com/app/apikey")))
            }
        })
        val help = mapOf(
            AiProvider.OPENAI to "OpenAI: platform.openai.com, API keys, Create new secret key (starts sk-). Needs billing.",
            AiProvider.ANTHROPIC to "Claude: console.anthropic.com, API keys, Create key (starts sk-ant-).",
            AiProvider.OPENROUTER to "OpenRouter: openrouter.ai, Keys, Create key (starts sk-or-). Many models, one key.",
            AiProvider.GROQ to "Groq: console.groq.com, API keys (starts gsk_). Fast and free to try.",
            AiProvider.NVIDIA to "NVIDIA: build.nvidia.com, pick a model, Get API key (starts nvapi-).",
            AiProvider.POLLINATIONS to "Pollinations is free and needs no key at all: just pick it as the provider."
        )
        column.addView(NovaUi.body(this,
            help[provider] ?: "Open the provider's developer console (the API section of its site), create a key, and paste it here. The hint under the field shows what its keys look like.",
            13f))
        column.addView(NovaUi.body(this,
            "Paste the key into the field under the provider and tap Add key. Keys stay on this phone.", 12f))
        dialog("How to get a key", column)
    }

    private fun showModelPicker(provider: AiProvider, models: List<String>) {
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val current = AiClient.defaultModel(provider, FeatureStore.model(this))
        models.take(120).forEach { model ->
            val label = if (model == current) "* $model" else model
            column.addView(NovaUi.smallButton(this, label) {
                FeatureStore.setModel(this, model); refreshHeader(); toast("Model set to $model.")
            })
        }
        dialog("Live models from ${provider.label}", column)
    }

    private fun showTasks() {
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun fill() {
            column.removeAllViews()
            // How this screen works, field by field, before anything else.
            column.addView(NovaUi.body(this,
                "Scheduled tasks run by themselves in the background — you write what to do " +
                    "once, and Strata does it at the time you pick, then notifies you with the result. " +
                    "You do not need to keep this screen open.", 13f, NovaUi.primaryText(this)))
            column.addView(NovaUi.body(this,
                "Task — the instruction itself, in plain words. Examples: “Check the weather and tell me " +
                    "how to dress”, “Read me the headlines”, “Check if the machine shop replied”. Write it " +
                    "like you would say it in chat.", 13f))
            column.addView(NovaUi.body(this,
                "In how many minutes — when it runs, counted from now. 60 means one hour from now, " +
                    "1440 means tomorrow at this time. For a task at a set clock time (for example " +
                    "“every day at 8:00”), work out the minutes until then and tick Repeat every day.", 13f))
            column.addView(NovaUi.body(this,
                "Repeat every day — unticked runs once; ticked runs again every day at the same time " +
                    "until you delete it below.", 13f))
            column.addView(NovaUi.body(this,
                "Run as agent — unticked, Strata answers in chat (weather, news, questions, searches). " +
                    "Ticked, Strata controls the phone itself: opens apps, taps, types, screenshots — " +
                    "use it for jobs that need doing on the phone, not just asking. Agent tasks need " +
                    "Strata turned on in Accessibility settings.", 13f))
            column.addView(NovaUi.body(this,
                "Results arrive as a notification (and agent results also land in the main chat). " +
                    "Delete removes a task so it never runs again.", 13f))
            column.addView(NovaUi.title(this, "Your tasks", 16f))
            val tasks = FeatureStore.tasks(this)
            if (tasks.isEmpty()) {
                column.addView(NovaUi.body(this,
                    "No scheduled tasks yet. Fill in the fields below and tap Schedule task."))
            }
            tasks.forEach { task ->
                val whenText = java.text.SimpleDateFormat("EEE d MMM, HH:mm", java.util.Locale.getDefault())
                    .format(java.util.Date(task.triggerEpochMs))
                val row = NovaUi.row(this)
                row.addView(NovaUi.body(this,
                    "${if (task.agent) "Agent" else "Chat"}${if (task.daily) " daily" else ""} · $whenText\n${task.prompt}",
                    13f, NovaUi.primaryText(this)),
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                row.addView(NovaUi.smallButton(this, "Delete") {
                    FeatureStore.removeTask(this, task.id); TaskScheduler.cancel(this, task); fill()
                })
                column.addView(row)
            }
            column.addView(NovaUi.title(this, "New task", 16f))
            val prompt = NovaUi.input(this, "What should I do? e.g. Check the weather and tell me how to dress, or the news")
            column.addView(prompt)
            val minutes = NovaUi.input(this, "In how many minutes from now? (60 = one hour; 1440 = tomorrow this time)")
            minutes.setText("60"); minutes.inputType = android.text.InputType.TYPE_CLASS_NUMBER
            column.addView(minutes)
            val daily = CheckBox(this).apply {
                text = "Repeat every day at this time"
                setTextColor(NovaUi.primaryText(this@AiActivity))
            }
            val agent = CheckBox(this).apply {
                text = "Run as agent — control the phone (opens apps, taps, types)"
                setTextColor(NovaUi.primaryText(this@AiActivity))
            }
            column.addView(daily); column.addView(agent)
            column.addView(NovaUi.button(this, "Schedule task") {
                val text = prompt.text.toString().trim()
                if (text.isBlank()) { toast("Write the task first."); return@button }
                val mins = minutes.text.toString().toIntOrNull() ?: 60
                val at = System.currentTimeMillis() + mins.coerceAtLeast(1) * 60_000L
                val task = FeatureStore.ScheduledTask(
                    id = "task-" + UUID.randomUUID().toString().take(8),
                    prompt = text,
                    triggerEpochMs = at,
                    daily = daily.isChecked,
                    agent = agent.isChecked
                )
                FeatureStore.addTask(this, task); TaskScheduler.schedule(this, task)
                val whenText = java.text.SimpleDateFormat("EEE d MMM, HH:mm", java.util.Locale.getDefault())
                    .format(java.util.Date(at))
                fill()
                toast("Task scheduled for $whenText${if (daily.isChecked) ", repeating daily" else ""}.")
            })
        }
        fill()
        dialog("Scheduled tasks", column)
    }

    // The post's picture in the background: the image the AI embedded from
    // the internet when it gave a URL, else one generated from its IMAGE line.
    private fun generatePostImage(post: FeatureStore.AiPost) {
        lifecycleScope.launch(Dispatchers.IO) {
            FeatureStore.attachPostImage(this@AiActivity, post)
        }
    }

    private fun showPosts() {
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(NovaUi.body(this,
            "AI-written feed posts appear here, with images. While AI feed is on in Settings, posts are generated on your topics (or your interests and the day's news)."))
        val topic = NovaUi.input(this, "Topic (blank = your interests and the news)")
        val length = NovaUi.input(this, "Length in words (40 to 1200)")
        length.inputType = android.text.InputType.TYPE_CLASS_NUMBER
        column.addView(topic); column.addView(length)
        val latest = FeatureStore.posts(this).firstOrNull()
        val preview = TextView(this).apply {
            textSize = 14f
            setTextColor(NovaUi.primaryText(this@AiActivity))
            if (latest != null) text = "${latest.title}\n\n${latest.body}"
        }
        column.addView(preview)
        column.addView(NovaUi.button(this, "Generate a post now") {
            val graph = (application as SupernovaApp).graph
            lifecycleScope.launch(Dispatchers.IO) {
                val prefs = graph.preferences.snapshot()
                val topicText = topic.text.toString().trim().ifBlank { prefs.aiFeedTopic }
                val words = length.text.toString().toIntOrNull() ?: prefs.aiFeedLengthWords
                val interests = FeatureStore.memory(this@AiActivity).joinToString("; ")
                val prompt = buildString {
                    append("Write one feed post of about ").append(words.coerceIn(40, 1200))
                    append(" words, focused on current news from around the world today, chosen and framed for this user. Topic: ").append(topicText.ifBlank { "the user's interests (${interests.ifBlank { "technology and the world today" }}) and what is happening in the world right now" }).append("\n")
                    append("Reply in exactly this format:\nTITLE: <one line title>\nBODY: <the post>\nIMAGE_URL: <a direct URL of an image from the internet that fits the post, or blank if you do not know one>\nIMAGE: <one line describing an image that fits the post>")
                }
                val raw = AiEngine.askOnce(this@AiActivity, prompt).getOrElse {
                    withContext(Dispatchers.Main) { toast("Could not write a post: ${it.message ?: ""}") }
                    return@launch
                }
                val (title, body) = AiEngine.parsePost(raw, "Feed post")
                val imageLine = raw.lineSequence().firstOrNull { it.startsWith("IMAGE:") }
                    ?.removePrefix("IMAGE:")?.trim().orEmpty()
                val imageUrl = raw.lineSequence().firstOrNull { it.startsWith("IMAGE_URL:") }
                    ?.removePrefix("IMAGE_URL:")?.trim().orEmpty()
                    .substringBefore(' ').trim(' ', '"', '\'')
                    .ifBlank {
                        Regex("!\\[[^\\]]*]\\((https?://[^)\\s]+)\\)").find(body)
                            ?.groupValues?.getOrNull(1).orEmpty()
                    }
                val post = FeatureStore.AiPost(
                    title, body, imageLine.ifBlank { title }, imageUrl = imageUrl
                )
                FeatureStore.addPost(this@AiActivity, post)
                generatePostImage(post)
                withContext(Dispatchers.Main) {
                    preview.text = "${post.title}\n\n${post.body}"
                    toast("Post written. It also shows in the feed posts list next time.")
                }
            }
        })
        val posts = FeatureStore.posts(this)
        if (posts.isNotEmpty()) {
            column.addView(NovaUi.body(this, "Older posts"))
            posts.take(5).forEach { post ->
                column.addView(NovaUi.smallButton(this, post.title.take(60)) {
                    startActivity(Intent(this, AiImageActivity::class.java)
                        .putExtra(AiImageActivity.EXTRA_PROMPT, post.imagePrompt))
                })
            }
        }
        dialog("Feed posts", column)
    }

    // -- Screen tools -------------------------------------------------------------

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    private fun takeScreenshotNow() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || !SupernovaAccessibilityService.isConnected()) {
            NovaUi.confirm(
                this, "Accessibility needed",
                "Screenshots and phone control need Strata turned on in Accessibility " +
                    "settings. Nothing else changes.",
                "Open Accessibility settings"
            ) {
                runCatching { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
            }
            return
        }
        livePanel.visibility = View.VISIBLE
        liveStatus.text = "Taking a screenshot..."
        SupernovaAccessibilityService.takeScreenshot { bitmap ->
            if (bitmap == null) {
                liveStatus.text = "Screenshot failed."
                liveImage.visibility = View.GONE
                return@takeScreenshot
            }
            liveImage.visibility = View.VISIBLE
            liveImage.setImageBitmap(bitmap)
            liveStatus.text = "Screenshot. Use Save in AI images to keep it, or it is in your gallery."
            lifecycleScope.launch(Dispatchers.IO) {
                NovaMedia.saveBitmapToGallery(this@AiActivity, bitmap, "nova_screenshot_${System.currentTimeMillis()}.jpg")
            }
            appendAssistant("Screenshot taken and saved to your gallery.")
        }
    }

    private fun toggleRecording() {
        if (recorder.isRecording) {
            val file = recorder.stopAndSave(this)
            toast(if (file != null) "Recording saved to your gallery (Movies)." else "Recording stopped.")
            return
        }
        @Suppress("DEPRECATION")
        val manager = getSystemService(MediaProjectionManager::class.java)
        projectionLauncher.launch(manager.createScreenCaptureIntent())
    }

    companion object {
        // The marker line a designed avatar rides on in a chat reply.
        private const val AVATAR_JSON_MARKER = "AVATAR_JSON:"
        private val AVATAR_JSON_REGEX = Regex("""AVATAR_JSON:\s*(\{.*\})""")

        // How long the avatar stays in its responding state after an answer
        // lands before settling back to idle.
        private const val RESPONDING_HOLD_MS = 1200L
        // The DiceBear suggestion grid: how many faces per batch/row, and
        // the render size a thumbnail is fetched at.
        private const val DICE_BATCH_COUNT = 12
        private const val DICE_GRID_COLS = 4
        private const val DICE_THUMB_PX = 128
        private const val DICE_THUMB_DP = 64
        private const val DICE_THUMB_GAP_DP = 6
        private const val AVATAR_CARD_THUMB_DP = 56

        private val AVATAR_STYLES = listOf(
            "ORB" to "Orb", "ROBOT" to "Robot", "SPARK" to "Spark", "GHOST" to "Ghost",
            "FACE" to "Face", "FACE2" to "Face short", "FACE3" to "Face curly", "FACE4" to "Face bun",
            "FACE5" to "Young man", "FACE6" to "Young spiky", "FACE7" to "Long hair", "FACE8" to "Glasses",
            "FACE9" to "Blonde", "FACE10" to "Silver", "FACE11" to "Redhead", "FACE12" to "Raven bun",
            "CAT" to "Cat", "OWL" to "Owl"
        )
        const val EXTRA_ASK = "nova_ask"
        // Opens a new side chat with this title (a feed post's Discuss).
        const val EXTRA_NEW_SIDE_CHAT = "nova_new_side_chat_title"
        const val EXTRA_CHAT_ID = "nova_chat_id"
    }
}

// Screen recording through MediaProjection, saved to Movies.
class ScreenRecorder {
    private var recorder: MediaRecorder? = null
    private var projection: MediaProjection? = null
    private var virtualDisplay: android.hardware.display.VirtualDisplay? = null
    private var outputFile: File? = null

    val isRecording: Boolean get() = recorder != null

    @Suppress("DEPRECATION")
    fun start(context: Context, mediaProjection: MediaProjection): Boolean {
        return runCatching {
            stopInternal()
            projection = mediaProjection
            val metrics = context.resources.displayMetrics
            val file = File(context.cacheDir, "nova_recording_${System.currentTimeMillis()}.mp4")
            outputFile = file
            val rec = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaRecorder(context) else MediaRecorder()
            val hasAudio = context.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
            if (hasAudio) rec.setAudioSource(MediaRecorder.AudioSource.MIC)
            rec.setVideoSource(MediaRecorder.VideoSource.SURFACE)
            rec.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            rec.setOutputFile(file.absolutePath)
            rec.setVideoEncoder(MediaRecorder.VideoEncoder.H264)
            if (hasAudio) rec.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            rec.setVideoSize(metrics.widthPixels, metrics.heightPixels)
            rec.setVideoFrameRate(30)
            rec.setVideoEncodingBitRate(8 * 1024 * 1024)
            rec.prepare()
            val display = mediaProjection.createVirtualDisplay(
                "nova-recording", metrics.widthPixels, metrics.heightPixels,
                metrics.densityDpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                rec.surface, null, null
            )
            virtualDisplay = display
            rec.start()
            recorder = rec
            true
        }.getOrDefault(false)
    }

    private fun stopInternal() {
        runCatching { recorder?.stop() }
        runCatching { recorder?.release() }
        runCatching { virtualDisplay?.release() }
        recorder = null; virtualDisplay = null
        runCatching { projection?.stop() }
        projection = null
    }

    fun stopAndSave(context: Context): File? {
        val file = outputFile
        stopInternal()
        outputFile = null
        if (file == null || !file.exists() || file.length() == 0L) return null
        NovaMedia.saveVideoToGallery(context, file)
        file.delete()
        return file
    }
}

// Gallery and wallpaper helpers shared by the Strata screens.
object NovaMedia {

    fun saveBitmapToGallery(context: Context, bitmap: Bitmap, name: String): Uri? {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Strata")
            }
        }
        val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
        context.contentResolver.openOutputStream(uri)?.use { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, 92, out)
        }
        return uri
    }

    fun saveBytesToGallery(context: Context, bytes: ByteArray, name: String): Uri? {
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        return saveBitmapToGallery(context, bitmap, name)
    }

    // Downloads a file the assistant linked to, into Download/Strata.
    fun saveUrlToDownloads(context: Context, url: String): String? {
        val name = url.substringAfterLast('/').substringBefore('?')
            .ifBlank { "nova_file_${System.currentTimeMillis()}" }
        val mime = android.webkit.MimeTypeMap.getSingleton()
            .getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase())
            ?: "application/octet-stream"
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, mime)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Downloads.RELATIVE_PATH, "Download/Strata")
            }
        }
        val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: return null
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 20_000
        conn.readTimeout = 120_000
        try {
            context.contentResolver.openOutputStream(uri)?.use { out ->
                conn.inputStream.use { input -> input.copyTo(out) }
            } ?: return null
        } finally {
            conn.disconnect()
        }
        return name
    }

    fun saveVideoToGallery(context: Context, file: File) {
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, file.name)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/Strata")
            }
        }
        val uri = context.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: return
        context.contentResolver.openOutputStream(uri)?.use { out ->
            file.inputStream().use { input -> input.copyTo(out) }
        }
    }

    fun setWallpaper(context: Context, bitmap: Bitmap, target: Int) {
        val metrics = context.resources.displayMetrics
        val cropped = centerCrop(bitmap, metrics.widthPixels, metrics.heightPixels)
        val manager = android.app.WallpaperManager.getInstance(context)
        manager.setBitmap(cropped, null, true, target)
        if (cropped !== bitmap) cropped.recycle()
    }

    // Downsampled decode for display: a full-resolution photo (tens of
    // megapixels) drawn into a card is the "trying to draw too large a
    // bitmap" crash — sample by bounds so nothing oversized ever reaches
    // a view. Null when the data is not a decodable picture.
    fun decodeSampledBytes(bytes: ByteArray, maxSide: Int = 1280): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        val longest = maxOf(bounds.outWidth, bounds.outHeight)
        while (longest / (sample * 2) >= maxSide) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }

    fun decodeSampledFile(path: String, maxSide: Int = 1280): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        val longest = maxOf(bounds.outWidth, bounds.outHeight)
        while (longest / (sample * 2) >= maxSide) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeFile(path, opts)
    }

    fun centerCrop(source: Bitmap, targetW: Int, targetH: Int): Bitmap {
        if (targetW <= 0 || targetH <= 0) return source
        val scale = maxOf(targetW.toFloat() / source.width, targetH.toFloat() / source.height)
        val scaledW = (source.width * scale).toInt().coerceAtLeast(1)
        val scaledH = (source.height * scale).toInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(source, scaledW, scaledH, true)
        val x = ((scaledW - targetW) / 2).coerceAtLeast(0)
        val y = ((scaledH - targetH) / 2).coerceAtLeast(0)
        val w = minOf(targetW, scaledW); val h = minOf(targetH, scaledH)
        val out = Bitmap.createBitmap(scaled, x, y, w, h)
        if (scaled !== source && scaled !== out) scaled.recycle()
        return out
    }

    fun saveToWallpaperOptions(context: Context, bytes: ByteArray, prompt: String): File? {
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        val dir = FeatureStore.wallpaperOptionsDir(context)
        val safeName = prompt.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').take(40)
        val file = File(dir, "ai_${System.currentTimeMillis()}_${safeName.ifBlank { "wallpaper" }}.jpg")
        FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        bitmap.recycle()
        return file
    }
}
