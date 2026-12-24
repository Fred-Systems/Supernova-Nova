package com.supernova.launcher.ui

import android.graphics.Color
import android.graphics.Outline
import android.graphics.drawable.GradientDrawable
import android.text.format.DateUtils
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.isNotEmpty
import androidx.recyclerview.widget.RecyclerView
import com.supernova.launcher.R
import com.supernova.launcher.databinding.ItemFeedAipostsBinding
import com.supernova.launcher.databinding.ItemFeedCalendarBinding
import com.supernova.launcher.databinding.ItemFeedContactsBinding
import com.supernova.launcher.databinding.ItemFeedCustomBinding
import com.supernova.launcher.databinding.ItemFeedEmptyBinding
import com.supernova.launcher.databinding.ItemFeedMediaBinding
import com.supernova.launcher.feed.CalendarCardSource
import com.supernova.launcher.feed.ContactsCardSource
import com.supernova.launcher.feed.FeedCard
import com.supernova.launcher.feed.FeedOrder
import com.supernova.launcher.feed.MediaCardSource
import com.supernova.launcher.runLogged

// Renders the feed pane's card list. One view type per card kind; the list is
// tiny (a handful of cards), so submits rebuild wholesale and the pane's
// itemAnimator is null - no diffing, no cross-fades, no churn.
class FeedAdapter(
    private val callbacks: Callbacks,
    // Custom cards render through the shared binder (feed, drawer and search
    // draw the same card); its callbacks carry the launch and menu routes.
    private val cardBinder: CardViewBinder
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    class Callbacks(
        val onGrantCalendar: () -> Unit,
        val onGrantContacts: () -> Unit,
        val onOpenEvent: (Long) -> Unit,
        val onOpenContact: (ContactsCardSource.Starred, View) -> Unit,
        // Discuss an AI-written post with the assistant.
        val onDiscussPost: (com.supernova.launcher.features.FeatureStore.AiPost) -> Unit = {},
        // The footer's Add card (the add sheet) and Feed settings; the empty
        // page's two kinds of card, and a ready-made card turned on by its
        // order key.
        val onFeedSettings: () -> Unit,
        val onAddWidget: () -> Unit,
        val onAddShortcuts: () -> Unit,
        val onShowBuiltIn: (String) -> Unit
    )

    // key and group place a card in the user's order (FeedOrder); the
    // footer and the empty page have neither and never move.
    sealed class Row(val key: String?) {
        class Media(val state: MediaCardSource.MediaState) : Row(FeedOrder.MEDIA)
        class CalendarRow(val state: CalendarCardSource.CalendarState) : Row(FeedOrder.CALENDAR)
        class Contacts(val state: ContactsCardSource.ContactsState) : Row(FeedOrder.CONTACTS)
        class AiPosts(val posts: List<com.supernova.launcher.features.FeatureStore.AiPost>) : Row(FeedOrder.AI_POSTS)
        class Custom(val card: FeedCard) : Row(card.id)
        // No card at all: the page explains itself. readyMade holds the
        // order keys of the built-in cards that are turned off.
        class Empty(val readyMade: List<String>) : Row(null)
    }

    private val rows = ArrayList<Row>()

    // The rows as shown, in order: what a move up or down is measured
    // against.
    val rowsShown: List<Row> get() = rows

    // A card dragged past a neighbour: the two change places on screen.
    // The order is stored when the card is let go.
    fun moveRow(from: Int, to: Int) {
        if (from !in rows.indices || to !in rows.indices || from == to) return
        rows.add(to, rows.removeAt(from))
        notifyItemMoved(from, to)
    }

    // Resolved style ints, applied at bind time (binds are rare: feed-open
    // and source emissions only).
    private var cardColor: Int = 0xF0202124.toInt()
    private var textColor: Int = Color.WHITE
    private var accentColor: Int = Color.WHITE
    // Add card sits on the pane's dim, not on a card.
    private var paneTextColor: Int = Color.WHITE

    // Shown rows are bound again, so a color picked while the pane stays
    // open (Settings over it) reaches the cards already on screen.
    @Suppress("NotifyDataSetChanged")
    fun setAppearance(card: Int, text: Int, accent: Int, paneText: Int) {
        val changed = listOf(card, text, accent, paneText) != listOf(cardColor, textColor, accentColor, paneTextColor)
        cardColor = card
        textColor = text
        accentColor = accent
        paneTextColor = paneText
        cardBinder.setAppearance(card, text, accent)
        if (changed && rows.isNotEmpty()) notifyDataSetChanged()
    }

    @Suppress("NotifyDataSetChanged")
    fun submit(newRows: List<Row>) {
        rows.clear()
        rows.addAll(newRows)
        notifyDataSetChanged()
    }

    override fun getItemCount(): Int = rows.size

    override fun getItemViewType(position: Int): Int = when (rows[position]) {
        is Row.Media -> TYPE_MEDIA
        is Row.CalendarRow -> TYPE_CALENDAR
        is Row.Contacts -> TYPE_CONTACTS
        is Row.Custom -> TYPE_CUSTOM
        is Row.Empty -> TYPE_EMPTY
        is Row.AiPosts -> TYPE_AIPOSTS
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        density = parent.resources.displayMetrics.density
        val inflater = LayoutInflater.from(parent.context)
        return when (viewType) {
            TYPE_MEDIA -> MediaHolder(ItemFeedMediaBinding.inflate(inflater, parent, false))
            TYPE_CALENDAR -> CalendarHolder(ItemFeedCalendarBinding.inflate(inflater, parent, false))
            TYPE_CONTACTS -> ContactsHolder(ItemFeedContactsBinding.inflate(inflater, parent, false))
            TYPE_CUSTOM -> CustomHolder(ItemFeedCustomBinding.inflate(inflater, parent, false))
            TYPE_AIPOSTS -> AiPostsHolder(ItemFeedAipostsBinding.inflate(inflater, parent, false))
            else -> EmptyHolder(ItemFeedEmptyBinding.inflate(inflater, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val row = rows[position]) {
            is Row.Media -> (holder as MediaHolder).bind(row.state)
            is Row.CalendarRow -> (holder as CalendarHolder).bind(row.state)
            is Row.Contacts -> (holder as ContactsHolder).bind(row.state)
            is Row.Custom -> (holder as CustomHolder).bind(row.card)
            is Row.Empty -> (holder as EmptyHolder).bind(row.readyMade)
            is Row.AiPosts -> (holder as AiPostsHolder).bind(row.posts)
        }
    }

    private fun tintCard(view: View) {
        (view.background?.mutate() as? GradientDrawable)?.setColor(cardColor)
    }

    private inner class MediaHolder(private val binding: ItemFeedMediaBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(state: MediaCardSource.MediaState) {
            tintCard(binding.root)
            binding.mediaTitle.setTextColor(textColor)
            binding.mediaArtist.setTextColor(textColor)
            binding.mediaTitle.text = state.title
            binding.mediaArtist.text = state.artist
            if (state.artwork != null) {
                binding.mediaArt.setImageBitmap(state.artwork)
                binding.mediaArt.visibility = View.VISIBLE
            } else {
                binding.mediaArt.setImageDrawable(null)
                binding.mediaArt.visibility = View.GONE
            }
            binding.mediaPlayPause.setImageResource(
                if (state.isPlaying) R.drawable.ic_media_pause else R.drawable.ic_media_play
            )
            val controls = state.controller.transportControls
            binding.mediaPlayPause.setOnClickListener {
                runLogged("media play or pause") { if (state.isPlaying) controls.pause() else controls.play() }
            }
            binding.mediaNext.setOnClickListener { runLogged("media next") { controls.skipToNext() } }
            binding.mediaPrev.setOnClickListener { runLogged("media previous") { controls.skipToPrevious() } }
        }
    }

    private inner class CalendarHolder(private val binding: ItemFeedCalendarBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(state: CalendarCardSource.CalendarState) {
            tintCard(binding.root)
            binding.calendarHeader.setTextColor(accentColor)
            binding.calendarEvents.removeAllViews()
            when (state) {
                CalendarCardSource.CalendarState.NeedsPermission -> {
                    binding.calendarPermissionText.visibility = View.VISIBLE
                    binding.calendarPermissionText.setTextColor(textColor)
                    binding.calendarGrantButton.visibility = View.VISIBLE
                    binding.calendarGrantButton.setOnClickListener { callbacks.onGrantCalendar() }
                }
                is CalendarCardSource.CalendarState.Events -> {
                    binding.calendarPermissionText.visibility = View.GONE
                    binding.calendarGrantButton.visibility = View.GONE
                    val context = binding.root.context
                    state.events.forEach { event ->
                        val row = FadingTextView(context).apply {
                            text = buildString {
                                append(dayLabel(event.beginMs))
                                if (!event.allDay) {
                                    append("  ")
                                    append(com.supernova.launcher.AppFormat.time(context, event.beginMs))
                                }
                                append("  ")
                                append(event.title)
                            }
                            setTextColor(textColor)
                            textSize = 14f
                            maxLines = 1
                            setPadding(0, dp(6), 0, dp(6))
                            foreground = PressScale.ripple(textColor, dp(EVENT_CORNER_DP).toFloat())
                            setOnClickListener { callbacks.onOpenEvent(event.eventId) }
                        }
                        binding.calendarEvents.addView(row)
                    }
                }
            }
        }

        // Today / Tomorrow / weekday, like the spec's event labels.
        private fun dayLabel(timeMs: Long): String {
            val context = binding.root.context
            return when {
                DateUtils.isToday(timeMs) -> context.getString(R.string.today)
                DateUtils.isToday(timeMs - DateUtils.DAY_IN_MILLIS) ->
                    context.getString(R.string.tomorrow)
                else -> com.supernova.launcher.AppFormat.date(context, timeMs, com.supernova.launcher.AppFormat.WEEKDAY)
            }
        }
    }

    private inner class ContactsHolder(private val binding: ItemFeedContactsBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(state: ContactsCardSource.ContactsState) {
            tintCard(binding.root)
            binding.contactsHeader.setTextColor(accentColor)
            binding.contactsRow.removeAllViews()
            when (state) {
                ContactsCardSource.ContactsState.NeedsPermission -> {
                    binding.contactsPermissionText.visibility = View.VISIBLE
                    binding.contactsPermissionText.setTextColor(textColor)
                    binding.contactsGrantButton.visibility = View.VISIBLE
                    binding.contactsGrantButton.setOnClickListener { callbacks.onGrantContacts() }
                }
                is ContactsCardSource.ContactsState.Contacts -> {
                    binding.contactsPermissionText.visibility = View.GONE
                    binding.contactsGrantButton.visibility = View.GONE
                    val context = binding.root.context
                    val size = dp(48)
                    state.contacts.forEach { contact ->
                        val tile: View = if (contact.photo != null) {
                            ImageView(context).apply {
                                setImageBitmap(contact.photo)
                                scaleType = ImageView.ScaleType.CENTER_CROP
                                outlineProvider = CircleOutline
                                clipToOutline = true
                            }
                        } else {
                            TextView(context).apply {
                                text = contact.displayName.take(1).uppercase()
                                gravity = Gravity.CENTER
                                textSizeOf(R.dimen.text_title)
                                setTextColor(textColor)
                                background = GradientDrawable().apply {
                                    shape = GradientDrawable.OVAL
                                    setColor((0x33 shl 24) or (accentColor and 0xFFFFFF))
                                }
                            }
                        }
                        tile.contentDescription = contact.displayName
                        tile.foreground = PressScale.ripple(textColor, size / 2f)
                        PressScale.attach(tile)
                        tile.setOnClickListener { callbacks.onOpenContact(contact, it) }
                        binding.contactsRow.addView(
                            tile,
                            LinearLayout.LayoutParams(size, size).apply { rightMargin = dp(10) }
                        )
                    }
                }
            }
        }
    }

    // A custom card's own menu (its ⋮'s), for a card put down unmoved;
    // false for any other row, whose menu the feed builds itself.
    fun openCardMenu(holder: RecyclerView.ViewHolder, at: android.graphics.PointF?): Boolean {
        val custom = holder as? CustomHolder
        val card = custom?.card
        return card != null && cardBinder.openMenu(custom.binding, card, at)
    }

    private inner class CustomHolder(val binding: ItemFeedCustomBinding) :
        RecyclerView.ViewHolder(binding.root) {

        var card: FeedCard? = null
            private set

        fun bind(card: FeedCard) {
            this.card = card
            cardBinder.bind(binding, card)
        }
    }

    // Strata's own posts: the picture, the words, and a Discuss button that
    // opens a chat about the post.
    private val expandedPosts = mutableSetOf<Long>()

    // Post pictures decode off the main thread (sampled to card size) and
    // are kept in a small memory cache, so reopening the feed never
    // hitches its slide-in animation on a decode.
    private val postImageCache = object : android.util.LruCache<String, android.graphics.Bitmap>(24 * 1024) {
        override fun sizeOf(key: String, value: android.graphics.Bitmap): Int =
            (value.byteCount / 1024).coerceAtLeast(1)
    }
    private val postImageExecutor = java.util.concurrent.Executors.newFixedThreadPool(2)
    private val postImageHandler = android.os.Handler(android.os.Looper.getMainLooper())

    private fun loadPostImage(path: String, target: ImageView) {
        postImageCache.get(path)?.let { target.setImageBitmap(it); return }
        postImageExecutor.execute {
            val bitmap = runCatching {
                com.supernova.launcher.features.NovaMedia.decodeSampledFile(path, 1200)
            }.getOrNull()
            if (bitmap != null) postImageCache.put(path, bitmap)
            postImageHandler.post {
                if (target.tag == path && bitmap != null) target.setImageBitmap(bitmap)
            }
        }
    }

    private inner class AiPostsHolder(private val binding: ItemFeedAipostsBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(posts: List<com.supernova.launcher.features.FeatureStore.AiPost>) {
            tintCard(binding.root)
            val context = binding.root.context
            binding.aiPostsColumn.removeAllViews()
            posts.take(3).forEach { post ->
                val column = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(0, dp(8), 0, dp(8))
                }
                if (post.imageFile.isNotBlank()) {
                    val file = java.io.File(post.imageFile)
                    if (file.exists()) {
                        // Async + cached: decoding on the main thread during
                        // the feed's open animation is what made the pane
                        // stall halfway in. The tile keeps its fixed height
                        // throughout, so nothing relayouts when it lands.
                        val imageView = ImageView(context).apply {
                            tag = file.absolutePath
                            scaleType = ImageView.ScaleType.CENTER_CROP
                            setBackgroundColor(cardColor)
                            layoutParams = LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT, dp(180)
                            )
                        }
                        column.addView(imageView)
                        loadPostImage(file.absolutePath, imageView)
                    }
                }
                column.addView(TextView(context).apply {
                    text = post.title
                    textSize = 16f
                    typeface = android.graphics.Typeface.DEFAULT_BOLD
                    setTextColor(textColor)
                    setPadding(0, dp(6), 0, dp(2))
                })
                val expanded = expandedPosts.contains(post.ts)
                val bodyView = TextView(context).apply {
                    text = post.body
                    textSize = 14f
                    setTextColor(textColor)
                    maxLines = if (expanded) Int.MAX_VALUE else 6
                    if (!expanded) ellipsize = android.text.TextUtils.TruncateAt.END
                }
                column.addView(bodyView)
                if (post.body.length > 220) {
                    column.addView(TextView(context).apply {
                        text = if (expanded) "Read less" else "Read more"
                        textSize = 13f
                        typeface = android.graphics.Typeface.DEFAULT_BOLD
                        setTextColor(accentColor)
                        setPadding(dp(6), dp(4), dp(6), dp(4))
                        isClickable = true
                        setOnClickListener {
                            if (expandedPosts.contains(post.ts)) expandedPosts.remove(post.ts)
                            else expandedPosts.add(post.ts)
                            bind(posts)
                        }
                    })
                }
                val actions = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, dp(6), 0, 0)
                }
                actions.addView(android.widget.TextView(context).apply {
                    text = "Discuss with Strata"
                    textSize = 13f
                    typeface = android.graphics.Typeface.DEFAULT_BOLD
                    setTextColor(accentColor)
                    background = context.getDrawable(R.drawable.bg_nova_chip)
                    setPadding(dp(12), dp(7), dp(12), dp(7))
                    isClickable = true
                    setOnClickListener { callbacks.onDiscussPost(post) }
                })
                column.addView(actions)
                binding.aiPostsColumn.addView(column)
            }
        }
    }

    private inner class EmptyHolder(private val binding: ItemFeedEmptyBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(readyMade: List<String>) {
            val muted = (0xD9 shl 24) or (paneTextColor and 0xFFFFFF)
            binding.feedEmptyTitle.setTextColor(paneTextColor)
            binding.feedEmptyText.setTextColor(muted)
            binding.feedEmptyReadyLabel.setTextColor(muted)
            binding.feedEmptySettings.setTextColor(paneTextColor)
            binding.feedEmptySettings.setOnClickListener { callbacks.onFeedSettings() }
            // The two choices sit on card plates, in the cards' colours.
            for (choice in listOf(binding.feedEmptyWidget, binding.feedEmptyShortcuts)) tintCard(choice)
            binding.feedEmptyWidgetTitle.setTextColor(textColor)
            binding.feedEmptyShortcutsTitle.setTextColor(textColor)
            val cardMuted = (0xB3 shl 24) or (textColor and 0xFFFFFF)
            binding.feedEmptyWidgetText.setTextColor(cardMuted)
            binding.feedEmptyShortcutsText.setTextColor(cardMuted)
            binding.feedEmptyWidget.setOnClickListener { callbacks.onAddWidget() }
            binding.feedEmptyShortcuts.setOnClickListener { callbacks.onAddShortcuts() }
            val flow = binding.feedEmptyReady
            val context = binding.root.context
            flow.removeAllViews()
            readyMade.forEach { key ->
                val label = BUILT_IN_LABELS[key] ?: return@forEach
                flow.addView(
                    CardViewBinder.pill(context, null, context.getString(label), paneTextColor) {
                        callbacks.onShowBuiltIn(key)
                    }
                )
            }
            val any = flow.isNotEmpty()
            binding.feedEmptyReadyLabel.visibility = if (any) View.VISIBLE else View.GONE
            flow.visibility = if (any) View.VISIBLE else View.GONE
        }
    }

    private object CircleOutline : ViewOutlineProvider() {
        override fun getOutline(view: View, outline: Outline) {
            outline.setOval(0, 0, view.width, view.height)
        }
    }

    private var density = 1f

    private fun dp(value: Int): Int = (value * density).toInt()

    companion object {
        private const val TYPE_MEDIA = 0
        private const val TYPE_CALENDAR = 1
        private const val TYPE_CONTACTS = 2
        private const val TYPE_CUSTOM = 3
        private const val TYPE_EMPTY = 5
        private const val TYPE_AIPOSTS = 6
        private const val EVENT_CORNER_DP = 8

        // The ready-made cards as the empty page names them.
        val BUILT_IN_LABELS = mapOf(
            FeedOrder.MEDIA to R.string.cards_media_title,
            FeedOrder.CALENDAR to R.string.feed_calendar_title,
            FeedOrder.CONTACTS to R.string.feed_contacts_title
        )
    }
}
