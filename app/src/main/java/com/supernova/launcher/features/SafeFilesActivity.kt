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
        root.addView(NovaUi.title(this, "Files"))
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

    private fun load() {
        lifecycleScope.launch(Dispatchers.IO) {
            val files = FeatureStore.safeFilesDir(this@SafeFilesActivity)
                .listFiles()?.filter { it.isFile }
                ?.sortedWith(com.supernova.launcher.data.LabelOrder.by { it.name })
                ?: emptyList()
            withContext(Dispatchers.Main) {
                column.removeAllViews()
                if (files.isEmpty()) {
                    column.addView(NovaUi.body(this@SafeFilesActivity,
                        "Nothing here yet. Files added by the admin in Safe Mode setup appear here."))
                    return@withContext
                }
                files.forEach { file -> column.addView(rowFor(file)) }
            }
        }
    }

    private fun rowFor(file: File): LinearLayout {
        val row = NovaUi.row(this).apply {
            setPadding(0, NovaUi.dp(this@SafeFilesActivity, 8), 0, NovaUi.dp(this@SafeFilesActivity, 8))
        }
        row.addView(NovaUi.body(this, kindLabel(file), 20f, NovaUi.primaryText(this)))
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(NovaUi.body(this, file.name, 15f, NovaUi.primaryText(this)))
        texts.addView(NovaUi.body(this, sizeLabel(file.length()), 12f))
        row.addView(texts, LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = NovaUi.dp(this@SafeFilesActivity, 12)
        })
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

    // The viewer's frame: a header with the file's name and Back, then the
    // content.
    private fun viewerRoot(file: File): LinearLayout {
        val root = root()
        val header = NovaUi.row(this)
        header.addView(NovaUi.smallButton(this, "Back") { showList() })
        header.addView(NovaUi.body(this, file.name, 15f, NovaUi.primaryText(this)),
            LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = NovaUi.dp(this@SafeFilesActivity, 10)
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
        root.addView(NovaUi.smallButton(this, "Delete file") {
            NovaUi.confirm(this, file.name, "Remove this file?", "Remove") {
                file.delete()
                showList()
            }
        })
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
        root.addView(NovaUi.smallButton(this, "Delete file") {
            NovaUi.confirm(this, file.name, "Remove this file?", "Remove") {
                player.stopPlayback()
                file.delete()
                showList()
            }
        })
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
