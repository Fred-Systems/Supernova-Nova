package com.supernova.launcher.features

import android.graphics.BitmapFactory
import android.os.Bundle
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

// The Safe gallery: only what the Safe camera took, kept in app-private
// storage where no other app can browse it.
class SafeGalleryActivity : AppCompatActivity() {

    private lateinit var countLabel: android.widget.TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = NovaUi.root(this)
        root.addView(NovaUi.title(this, "Gallery"))
        countLabel = NovaUi.body(this, "Loading...")
        root.addView(countLabel)
        val grid = GridLayout(this).apply { columnCount = 3 }
        val scroll = ScrollView(this).apply {
            addView(grid)
            layoutParams = LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        root.addView(scroll)
        setContentView(root)
        load(grid)
    }

    private fun load(grid: GridLayout) {
        lifecycleScope.launch(Dispatchers.IO) {
            val dir = File(filesDir, "safe_camera")
            val files = dir.listFiles()?.filter { it.isFile }?.sortedByDescending { it.lastModified() }
                ?: emptyList()
            withContext(Dispatchers.Main) {
                val videos = files.count { it.name.endsWith(".mp4", true) }
                val photos = files.size - videos
                countLabel.text = buildString {
                    append(files.size).append(" item(s)")
                    if (photos > 0) append(" · ").append(photos).append(" photos")
                    if (videos > 0) append(" · ").append(videos).append(" videos")
                    val total = files.sumOf { it.length() }
                    if (total > 0) append(" · ").append(
                        if (total >= 1_000_000) "${total / 1_000_000} MB" else "${total / 1000} KB"
                    )
                }
                if (files.isEmpty()) {
                    grid.addView(NovaUi.body(this@SafeGalleryActivity, "Nothing here yet. Photos, videos and panoramas from the Camera appear here."))
                    return@withContext
                }
                val cell = (resources.displayMetrics.widthPixels - NovaUi.dp(this@SafeGalleryActivity, 32)) / 3
                files.forEach { file ->
                    val frame = android.widget.FrameLayout(this@SafeGalleryActivity).apply {
                        layoutParams = GridLayout.LayoutParams().apply {
                            width = cell; height = cell
                            setMargins(2, 2, 2, 2)
                        }
                        clipToOutline = true
                        outlineProvider = object : android.view.ViewOutlineProvider() {
                            override fun getOutline(
                                view: android.view.View,
                                outline: android.graphics.Outline
                            ) {
                                outline.setRoundRect(0, 0, view.width, view.height,
                                    NovaUi.dp(view.context, 10).toFloat())
                            }
                        }
                    }
                    val thumb = ImageView(this@SafeGalleryActivity).apply {
                        layoutParams = android.widget.FrameLayout.LayoutParams(
                            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                            android.view.ViewGroup.LayoutParams.MATCH_PARENT
                        )
                        scaleType = ImageView.ScaleType.CENTER_CROP
                        contentDescription = file.name
                    }
                    frame.addView(thumb)
                    if (file.name.endsWith(".mp4", true)) {
                        frame.addView(android.widget.TextView(this@SafeGalleryActivity).apply {
                            text = "▶"
                            textSize = 18f
                            setTextColor(android.graphics.Color.WHITE)
                            setShadowLayer(6f, 0f, 2f, android.graphics.Color.BLACK)
                            layoutParams = android.widget.FrameLayout.LayoutParams(
                                android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                                android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                                android.view.Gravity.BOTTOM or android.view.Gravity.END
                            ).apply {
                                rightMargin = NovaUi.dp(this@SafeGalleryActivity, 6)
                                bottomMargin = NovaUi.dp(this@SafeGalleryActivity, 4)
                            }
                        })
                    }
                    grid.addView(frame)
                    lifecycleScope.launch(Dispatchers.IO) {
                        val bmp = if (file.name.endsWith(".mp4", true)) {
                            val retriever = android.media.MediaMetadataRetriever()
                            runCatching {
                                retriever.setDataSource(file.absolutePath)
                                retriever.getFrameAtTime(0)
                            }.getOrNull().also { retriever.release() }
                        } else {
                            runCatching {
                                BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply {
                                    inSampleSize = 6
                                })
                            }.getOrNull()
                        }
                        if (bmp != null) withContext(Dispatchers.Main) { thumb.setImageBitmap(bmp) }
                    }
                    frame.setOnClickListener { showFull(file) }
                    frame.isClickable = true
                }
            }
        }
    }

    private fun showFull(file: File) {
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            NovaUi.cardBackground(this@SafeGalleryActivity, this)
        }
        var player: android.widget.VideoView? = null
        if (file.name.endsWith(".mp4", true)) {
            val video = android.widget.VideoView(this)
            player = video
            column.addView(video, LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT, NovaUi.dp(this, 320)
            ))
            val controller = android.widget.MediaController(this).apply { setAnchorView(video) }
            video.setMediaController(controller)
            // Pinch to zoom the video, without taking taps from its controls.
            val zoomer = android.view.ScaleGestureDetector(this,
                object : android.view.ScaleGestureDetector.SimpleOnScaleGestureListener() {
                    private var scale = 1f
                    override fun onScale(detector: android.view.ScaleGestureDetector): Boolean {
                        scale = (scale * detector.scaleFactor).coerceIn(1f, 4f)
                        video.scaleX = scale
                        video.scaleY = scale
                        return true
                    }
                })
            video.setOnTouchListener { view, event ->
                zoomer.onTouchEvent(event)
                if (event.actionMasked == android.view.MotionEvent.ACTION_UP) view.performClick()
                false
            }
            runCatching {
                video.setVideoURI(
                    androidx.core.content.FileProvider.getUriForFile(
                        this, "$packageName.fileprovider", file
                    )
                )
                video.setOnPreparedListener {
                    it.setVolume(1f, 1f)
                    video.start()
                }
            }
        } else {
            val bmp = BitmapFactory.decodeFile(file.absolutePath) ?: return
            val image = ImageView(this).apply {
                setImageBitmap(bmp)
                adjustViewBounds = true
            }
            val zoomer = android.view.ScaleGestureDetector(this,
                object : android.view.ScaleGestureDetector.SimpleOnScaleGestureListener() {
                    private var scale = 1f
                    override fun onScale(detector: android.view.ScaleGestureDetector): Boolean {
                        scale = (scale * detector.scaleFactor).coerceIn(1f, 5f)
                        image.scaleX = scale
                        image.scaleY = scale
                        return true
                    }
                })
            image.setOnTouchListener { view, event ->
                zoomer.onTouchEvent(event)
                if (event.actionMasked == android.view.MotionEvent.ACTION_UP) view.performClick()
                false
            }
            column.addView(image)
        }
        var dlg: android.app.Dialog? = null
        val row = NovaUi.row(this)
        player?.let { video ->
            row.addView(NovaUi.smallButton(this, "Fullscreen") {
                val window = dlg?.window
                if (window != null) {
                    val params = window.attributes
                    val immersive = (params.flags and android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN) == 0
                    if (immersive) {
                        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN)
                        video.layoutParams = LinearLayout.LayoutParams(
                            android.view.ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
                        )
                    } else {
                        window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN)
                        video.layoutParams = LinearLayout.LayoutParams(
                            android.view.ViewGroup.LayoutParams.MATCH_PARENT, NovaUi.dp(this, 320)
                        )
                    }
                    window.attributes = params
                }
            })
        }
        row.addView(NovaUi.smallButton(this, "Delete") {
            if (file.delete()) {
                dlg?.dismiss()
                recreate()
            }
        })
        column.addView(row)
        dlg = NovaUi.dialog(this, file.name, column, onClose = { player?.stopPlayback() })
    }
}
