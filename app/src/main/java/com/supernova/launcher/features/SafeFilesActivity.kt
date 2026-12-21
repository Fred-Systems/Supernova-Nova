package com.supernova.launcher.features

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaPlayer
import android.os.Bundle
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.MediaController
import android.widget.ScrollView
import android.widget.TextView
import android.widget.VideoView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

// The Safe files screen: only the files the admin added during Safe Mode
// setup, kept in app-private storage. Everything opens inside this app:
// images in an image view, videos in a player, text in a reader; long-press
// a file in the list to remove it.
class SafeFilesActivity : AppCompatActivity() {

    private lateinit var column: LinearLayout
    private var viewing: File? = null
    private var video: VideoView? = null
    private var filter: Kind? = null
    private var allFiles: List<File> = emptyList()
    private lateinit var countLabel: TextView
    private val filterRow = mutableListOf<Pair<Kind?, android.widget.TextView>>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Back leaves a viewer first, then the screen.
        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (viewing != null) {
                    showList()
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })
        showList()
    }

    override fun onPause() {
        video?.pause()
        super.onPause()
    }

    private fun root(): LinearLayout {
        val root = NovaUi.root(this)
        setContentView(root)
        return root
    }

    private fun showList() {
        viewing = null
        val root = root()
        val header = NovaUi.headerCard(this, "Files", "Added by the admin in Safe Mode setup.")
        countLabel = NovaUi.body(this, "", 12f, 0xCCFFFFFF.toInt())
        header.addView(countLabel)
        root.addView(header)
        // Filter chips: All, then one per kind present in spirit.
        val chips = NovaUi.row(this)
        filterRow.clear()
        val filters = listOf<Pair<Kind?, String>>(
            null to "All", Kind.IMAGE to "Pictures", Kind.VIDEO to "Videos",
            Kind.TEXT to "Text", Kind.OTHER to "Other"
        )
        filters.forEach { (kindFilter, label) ->
            val chip = NovaUi.chip(this, label) {
                filter = kindFilter
                refreshFilterChips()
                renderFiles()
            }
            filterRow += kindFilter to chip
            chips.addView(chip)
        }
        root.addView(android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(chips)
        })
        refreshFilterChips()
        column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply {
            addView(column)
            layoutParams = LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }
        root.addView(scroll)
        load()
    }

    private fun refreshFilterChips() {
        filterRow.forEach { (kindFilter, chip) ->
            val active = kindFilter == filter
            chip.setTextColor(if (active) android.graphics.Color.WHITE else NovaUi.primaryText(this))
            chip.background = getDrawable(
                if (active) com.supernova.launcher.R.drawable.bg_nova_primary
                else com.supernova.launcher.R.drawable.bg_nova_chip
            )
            chip.typeface = if (active) android.graphics.Typeface.DEFAULT_BOLD
                else android.graphics.Typeface.DEFAULT
        }
    }

    private fun load() {
        lifecycleScope.launch(Dispatchers.IO) {
            val files = FeatureStore.safeFilesDir(this@SafeFilesActivity)
                .listFiles()?.filter { it.isFile }
                ?.sortedWith(com.supernova.launcher.data.LabelOrder.by { it.name })
                ?: emptyList()
            withContext(Dispatchers.Main) {
                allFiles = files
                val total = files.sumOf { it.length() }
                countLabel.text = "${files.size} file(s)" +
                    if (total > 0) " · ${sizeLabel(total)}" else ""
                renderFiles()
            }
        }
    }

    private fun renderFiles() {
        if (!::column.isInitialized) return
        column.removeAllViews()
        val files = allFiles.filter { filter == null || kind(it) == filter }
        if (allFiles.isEmpty()) {
            column.addView(emptyCard(
                "Nothing here yet.",
                "Files added by the admin in Safe Mode setup appear here."))
            return
        }
        if (files.isEmpty()) {
            column.addView(emptyCard(
                "Nothing in this section.",
                "Try All, or another section above."))
            return
        }
        files.forEach { file -> column.addView(rowFor(file)) }
    }

    private fun emptyCard(title: String, subtitle: String): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            NovaUi.cardBackground(this@SafeFilesActivity, this)
            setPadding(NovaUi.dp(this@SafeFilesActivity, 18), NovaUi.dp(this@SafeFilesActivity, 22),
                NovaUi.dp(this@SafeFilesActivity, 18), NovaUi.dp(this@SafeFilesActivity, 22))
            layoutParams = LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = NovaUi.dp(this@SafeFilesActivity, 12) }
            addView(NovaUi.title(this@SafeFilesActivity, title, 16f))
            addView(NovaUi.body(this@SafeFilesActivity, subtitle, 13f))
        }

    private fun rowFor(file: File): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            NovaUi.cardBackground(this@SafeFilesActivity, this)
            setPadding(NovaUi.dp(this@SafeFilesActivity, 10), NovaUi.dp(this@SafeFilesActivity, 8),
                NovaUi.dp(this@SafeFilesActivity, 10), NovaUi.dp(this@SafeFilesActivity, 8))
            layoutParams = LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = NovaUi.dp(this@SafeFilesActivity, 4)
                bottomMargin = NovaUi.dp(this@SafeFilesActivity, 4)
            }
        }
        val tileSize = NovaUi.dp(this, 52)
        val tile = NovaUi.thumb(this, tileSize, tileSize)
        row.addView(tile)
        loadThumb(file, tile)
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(NovaUi.body(this, file.name, 15f, NovaUi.primaryText(this)).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        val date = java.text.SimpleDateFormat("d MMM yyyy", java.util.Locale.getDefault())
            .format(java.util.Date(file.lastModified()))
        texts.addView(NovaUi.body(this,
            "${kindName(file)} · ${sizeLabel(file.length())} · $date", 12f))
        row.addView(texts, LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = NovaUi.dp(this@SafeFilesActivity, 12)
        })
        row.addView(NovaUi.body(this, "›", 20f, NovaUi.secondaryText(this)))
        row.isClickable = true
        row.setOnClickListener { open(file) }
        row.setOnLongClickListener {
            NovaUi.confirm(this, file.name, "Remove this file?", "Remove") {
                file.delete()
                load()
            }
            true
        }
        return row
    }

    private fun loadThumb(file: File, tile: ImageView) {
        when (kind(file)) {
            Kind.IMAGE -> lifecycleScope.launch(Dispatchers.IO) {
                val bmp = runCatching {
                    BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply {
                        inSampleSize = 8
                    })
                }.getOrNull()
                if (bmp != null) withContext(Dispatchers.Main) { tile.setImageBitmap(bmp) }
            }
            Kind.VIDEO -> lifecycleScope.launch(Dispatchers.IO) {
                val bmp = runCatching {
                    val retriever = android.media.MediaMetadataRetriever()
                    try {
                        retriever.setDataSource(file.absolutePath)
                        retriever.getFrameAtTime(0)
                    } finally {
                        retriever.release()
                    }
                }.getOrNull()
                if (bmp != null) withContext(Dispatchers.Main) { tile.setImageBitmap(bmp) }
            }
            else -> {
                tile.setImageBitmap(null)
                tile.contentDescription = kindName(file)
            }
        }
    }

    private fun kindName(file: File): String = when (kind(file)) {
        Kind.IMAGE -> "Picture"
        Kind.VIDEO -> "Video"
        Kind.TEXT -> "Text"
        else -> file.extension.uppercase().ifBlank { "File" }
    }

    private fun kindLabel(file: File): String = when (kind(file)) {
        Kind.IMAGE -> "IMG"
        Kind.VIDEO -> "VID"
        Kind.TEXT -> "TXT"
        else -> "FILE"
    }

    private enum class Kind { IMAGE, VIDEO, TEXT, OTHER }

    private fun kind(file: File): Kind {
        val mime = android.webkit.MimeTypeMap.getSingleton()
            .getMimeTypeFromExtension(file.extension.lowercase()).orEmpty()
        return when {
            mime.startsWith("image/") -> Kind.IMAGE
            mime.startsWith("video/") -> Kind.VIDEO
            mime.startsWith("text/") || file.extension.lowercase() in setOf(
                "txt", "md", "json", "xml", "csv", "log", "kt", "java", "html", "ini", "yml", "yaml"
            ) -> Kind.TEXT
            else -> Kind.OTHER
        }
    }

    private fun sizeLabel(bytes: Long): String = when {
        bytes >= 1_000_000 -> "${bytes / 1_000_000} MB"
        bytes >= 1_000 -> "${bytes / 1_000} KB"
        else -> "$bytes B"
    }

    private fun open(file: File) {
        viewing = file
        when (kind(file)) {
            Kind.IMAGE -> showImage(file)
            Kind.VIDEO -> showVideo(file)
            Kind.TEXT -> showText(file)
            Kind.OTHER -> showOther(file)
        }
    }

    // The viewer's frame: a header with Back, the file's name and kind,
    // and Delete, then the content.
    private fun viewerRoot(file: File): LinearLayout {
        val root = root()
        val header = NovaUi.row(this)
        header.addView(NovaUi.smallButton(this, "‹ Back") { showList() })
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(NovaUi.body(this, file.name, 15f, NovaUi.primaryText(this)).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        texts.addView(NovaUi.body(this,
            "${kindName(file)} · ${sizeLabel(file.length())}", 12f))
        header.addView(texts,
            LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = NovaUi.dp(this@SafeFilesActivity, 10)
            })
        header.addView(NovaUi.smallButton(this, "Delete") {
            NovaUi.confirm(this, file.name, "Remove this file?", "Remove") {
                video?.stopPlayback()
                file.delete()
                showList()
            }
        })
        root.addView(header)
        return root
    }

    private fun showImage(file: File) {
        val root = viewerRoot(file)
        val image = ImageView(this).apply {
            setBackgroundColor(android.graphics.Color.BLACK)
            adjustViewBounds = true
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        val scroll = ScrollView(this).apply {
            addView(image)
            layoutParams = LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }
        root.addView(scroll)
        lifecycleScope.launch(Dispatchers.IO) {
            val bitmap = decodeSampled(file)
            withContext(Dispatchers.Main) { if (bitmap != null) image.setImageBitmap(bitmap) }
        }
    }

    // Big pictures are read at the screen's size, not their own.
    private fun decodeSampled(file: File): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        var sample = 1
        while (bounds.outWidth / sample > 2400 || bounds.outHeight / sample > 2400) sample *= 2
        return runCatching {
            BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
        }.getOrNull()
    }

    private fun showVideo(file: File) {
        val root = viewerRoot(file)
        val player = VideoView(this)
        val controller = MediaController(this)
        controller.setAnchorView(player)
        player.setMediaController(controller)
        root.addView(player, LinearLayout.LayoutParams(
            android.view.ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ))
        video = player
        runCatching {
            player.setVideoURI(FileProvider.getUriForFile(this, "$packageName.fileprovider", file))
            player.setOnPreparedListener { it.setVolume(1f, 1f); player.start() }
            player.setOnErrorListener(MediaPlayer.OnErrorListener { _, _, _ ->
                NovaUi.body(this, "This video could not be played.", 14f, NovaUi.primaryText(this))
                    .also { root.addView(it) }
                true
            })
        }.onFailure {
            root.addView(NovaUi.body(this, "This video could not be played.", 14f, NovaUi.primaryText(this)))
        }
    }

    private fun showText(file: File) {
        val root = viewerRoot(file)
        val text = TextView(this).apply {
            textSize = 14f
            typeface = android.graphics.Typeface.MONOSPACE
            setTextColor(NovaUi.primaryText(this@SafeFilesActivity))
            setPadding(0, NovaUi.dp(this@SafeFilesActivity, 8), 0, NovaUi.dp(this@SafeFilesActivity, 8))
            setTextIsSelectable(true)
        }
        val scroll = ScrollView(this).apply {
            addView(text)
            layoutParams = LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }
        root.addView(scroll)
        lifecycleScope.launch(Dispatchers.IO) {
            val body = runCatching {
                if (file.length() <= MAX_TEXT) {
                    file.readText()
                } else {
                    val text = StringBuilder()
                    file.inputStream().bufferedReader().use { reader ->
                        val buffer = CharArray(64 * 1024)
                        while (text.length < MAX_TEXT) {
                            val read = reader.read(buffer)
                            if (read < 0) break
                            text.append(buffer, 0, read)
                        }
                    }
                    "$text\n\n(Showing the first part of a big file.)"
                }
            }.getOrDefault("This file could not be read.")
            withContext(Dispatchers.Main) { text.text = body }
        }
    }

    private fun showOther(file: File) {
        val root = viewerRoot(file)
        root.addView(NovaUi.body(this,
            "${file.name} (${sizeLabel(file.length())}) cannot be shown inside the app.", 14f,
            NovaUi.primaryText(this)))
        root.addView(NovaUi.button(this, "Open with another app") {
            runCatching {
                val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
                val mime = android.webkit.MimeTypeMap.getSingleton()
                    .getMimeTypeFromExtension(file.extension.lowercase()) ?: "*/*"
                startActivity(
                    Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }.onFailure {
                android.widget.Toast.makeText(
                    this, "No app can open ${file.name}.", android.widget.Toast.LENGTH_LONG
                ).show()
            }
        })
    }

    companion object {
        private const val MAX_TEXT = 2_000_000L
    }
}
