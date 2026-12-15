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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = NovaUi.root(this)
        root.addView(NovaUi.title(this, "Gallery"))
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
                if (files.isEmpty()) {
                    grid.addView(NovaUi.body(this@SafeGalleryActivity, "Nothing here yet. Photos, videos and panoramas from the Camera appear here."))
                    return@withContext
                }
                val cell = (resources.displayMetrics.widthPixels - NovaUi.dp(this@SafeGalleryActivity, 32)) / 3
                files.forEach { file ->
                    val thumb = ImageView(this@SafeGalleryActivity).apply {
                        layoutParams = GridLayout.LayoutParams().apply {
                            width = cell; height = cell
                            setMargins(2, 2, 2, 2)
                        }
                        scaleType = ImageView.ScaleType.CENTER_CROP
                        contentDescription = file.name
                    }
                    grid.addView(thumb)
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
                    thumb.setOnClickListener { showFull(file) }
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
            column.addView(ImageView(this).apply {
                setImageBitmap(bmp)
                adjustViewBounds = true
            })
        }
        var dlg: android.app.Dialog? = null
        val row = NovaUi.row(this)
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
