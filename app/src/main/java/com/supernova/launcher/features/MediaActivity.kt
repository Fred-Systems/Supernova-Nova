package com.supernova.launcher.features

import android.content.Intent
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Toast
import android.widget.ScrollView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

// Everything Nova saved on the device, in one place: AI pictures and
// screenshots (Pictures/Supernova), screen recordings (Movies/Supernova),
// downloads the assistant saved (Download/Supernova), AI wallpaper options
// and what the Safe camera took. Tap a picture or video to view it here;
// files open in the app's own viewer.
class MediaActivity : AppCompatActivity() {

    private var contentColumn: LinearLayout? = null

    private val deleteRequestLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartIntentSenderForResult()
    ) { contentColumn?.let { load(it) } }

    private data class MediaRow(
        val title: String,
        val subtitle: String,
        val file: File?,
        val uri: Uri?
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = NovaUi.root(this)
        root.addView(NovaUi.headerCard(this, "Media",
            "Everything the assistant saved: pictures, screenshots, recordings and downloads."))
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        contentColumn = column
        val scroll = ScrollView(this).apply {
            addView(column)
            layoutParams = LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }
        root.addView(scroll)
        setContentView(root)
        load(column)
    }

    private fun load(column: LinearLayout) {
        lifecycleScope.launch(Dispatchers.IO) {
            val sections = mutableListOf<Pair<String, List<MediaRow>>>()
            queryStore(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.DISPLAY_NAME,
                    MediaStore.Images.Media.DATE_ADDED))
                ?.let { if (it.isNotEmpty()) sections += "Pictures" to it }
            queryStore(MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME,
                    MediaStore.Video.Media.DATE_ADDED))
                ?.let { if (it.isNotEmpty()) sections += "Videos" to it }
            queryDownloads()?.let { if (it.isNotEmpty()) sections += "Downloads" to it }
            filesOf(FeatureStore.wallpaperOptionsDir(this@MediaActivity), "AI wallpapers")
                ?.let { if (it.isNotEmpty()) sections += "AI wallpapers" to it }
            filesOf(File(filesDir, "safe_camera"), "Safe camera")
                ?.let { if (it.isNotEmpty()) sections += "Safe camera" to it }

            withContext(Dispatchers.Main) {
                column.removeAllViews()
                if (sections.isEmpty()) {
                    column.addView(NovaUi.body(this@MediaActivity,
                        "Nothing here yet. Ask the assistant for a picture or a download and it appears here."))
                    return@withContext
                }
                sections.forEach { (title, rows) ->
                    val head = NovaUi.row(this@MediaActivity).apply {
                        setPadding(0, NovaUi.dp(this@MediaActivity, 14), 0, NovaUi.dp(this@MediaActivity, 6))
                    }
                    head.addView(NovaUi.title(this@MediaActivity, title, 17f),
                        LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    head.addView(NovaUi.body(this@MediaActivity,
                        "${rows.size} item(s)", 12f))
                    column.addView(head)
                    val grid = GridLayout(this@MediaActivity).apply { columnCount = 3 }
                    rows.take(30).forEach { row -> grid.addView(cellFor(row)) }
                    column.addView(grid)
                    if (rows.size > 30) {
                        column.addView(NovaUi.body(this@MediaActivity,
                            "Showing the newest 30 of ${rows.size}.", 12f))
                    }
                }
            }
        }
    }

    private fun queryStore(base: Uri, projection: Array<String>): List<MediaRow>? {
        val pathColumn = when (base) {
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI -> MediaStore.Images.Media.RELATIVE_PATH
            else -> MediaStore.Video.Media.RELATIVE_PATH
        }
        return runCatching {
            contentResolver.query(
                base, projection + pathColumn,
                "$pathColumn LIKE ?", arrayOf("%Supernova%"),
                "${MediaStore.MediaColumns.DATE_ADDED} DESC"
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val nameIdx = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                buildList {
                    while (cursor.moveToNext()) {
                        val id = cursor.getLong(idIdx)
                        add(
                            MediaRow(
                                title = cursor.getString(nameIdx).orEmpty(),
                                subtitle = "",
                                file = null,
                                uri = Uri.withAppendedPath(base, id.toString())
                            )
                        )
                    }
                }
            }.orEmpty()
        }.getOrNull()
    }

    private fun queryDownloads(): List<MediaRow>? = runCatching {
        contentResolver.query(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.Downloads._ID, MediaStore.Downloads.DISPLAY_NAME),
            "${MediaStore.Downloads.RELATIVE_PATH} LIKE ?",
            arrayOf("%Supernova%"),
            "${MediaStore.Downloads.DATE_ADDED} DESC"
        )?.use { cursor ->
            val idIdx = cursor.getColumnIndexOrThrow(MediaStore.Downloads._ID)
            val nameIdx = cursor.getColumnIndexOrThrow(MediaStore.Downloads.DISPLAY_NAME)
            buildList {
                while (cursor.moveToNext()) {
                    add(
                        MediaRow(
                            title = cursor.getString(nameIdx).orEmpty(),
                            subtitle = "Download",
                            file = null,
                            uri = Uri.withAppendedPath(
                                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                                cursor.getLong(idIdx).toString()
                            )
                        )
                    )
                }
            }
        }.orEmpty()
    }.getOrNull()

    private fun filesOf(dir: File, label: String): List<MediaRow>? = runCatching {
        dir.listFiles()?.filter { it.isFile }?.sortedByDescending { it.lastModified() }
            ?.map { MediaRow(it.name, label, it, null) }
    }.getOrNull()

    private fun cellFor(row: MediaRow): LinearLayout {
        val cell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(NovaUi.dp(this@MediaActivity, 3), NovaUi.dp(this@MediaActivity, 5),
                NovaUi.dp(this@MediaActivity, 3), NovaUi.dp(this@MediaActivity, 5))
        }
        val size = (resources.displayMetrics.widthPixels - NovaUi.dp(this, 44)) / 3
        val thumb = NovaUi.thumb(this, size, size).apply {
            contentDescription = row.title
        }
        cell.addView(thumb)
        cell.addView(NovaUi.body(this, row.title, 10f, NovaUi.primaryText(this)).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            gravity = android.view.Gravity.CENTER
        })
        if (row.subtitle.isNotBlank()) {
            cell.addView(NovaUi.body(this, row.subtitle, 10f).apply {
                maxLines = 1
                gravity = android.view.Gravity.CENTER
            })
        }
        cell.addView(NovaUi.smallButton(this, "Delete") { confirmDelete(row) })
        cell.setOnClickListener { open(row) }
        cell.setOnLongClickListener { confirmDelete(row); true }
        lifecycleScope.launch(Dispatchers.IO) {
            val bmp = thumbnail(row)
            if (bmp != null) withContext(Dispatchers.Main) { thumb.setImageBitmap(bmp) }
        }
        return cell
    }

    private fun thumbnail(row: MediaRow): android.graphics.Bitmap? {
        val isVideo = row.file?.name?.endsWith(".mp4", true) == true ||
            row.title.endsWith(".mp4", true)
        return if (isVideo) {
            val retriever = MediaMetadataRetriever()
            runCatching {
                if (row.file != null) retriever.setDataSource(row.file.absolutePath)
                else if (row.uri != null) retriever.setDataSource(this, row.uri)
                retriever.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            }.getOrNull().also { runCatching { retriever.release() } }
        } else {
            runCatching {
                val options = BitmapFactory.Options().apply { inSampleSize = 6 }
                if (row.file != null) BitmapFactory.decodeFile(row.file.absolutePath, options)
                else if (row.uri != null) {
                    contentResolver.openInputStream(row.uri)?.use {
                        BitmapFactory.decodeStream(it, null, options)
                    }
                } else null
            }.getOrNull()
        }
    }

    private fun open(row: MediaRow) {
        val isVideo = row.file?.name?.endsWith(".mp4", true) == true ||
            row.title.endsWith(".mp4", true)
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            NovaUi.cardBackground(this@MediaActivity, this)
        }
        var player: android.widget.VideoView? = null
        if (isVideo) {
            val video = android.widget.VideoView(this)
            player = video
            column.addView(video, LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT, NovaUi.dp(this, 320)
            ))
            val controller = android.widget.MediaController(this).apply { setAnchorView(video) }
            video.setMediaController(controller)
            runCatching {
                val uri = row.uri ?: row.file?.let {
                    FileProvider.getUriForFile(this, "$packageName.fileprovider", it)
                }
                video.setVideoURI(uri)
                video.setOnPreparedListener { it.setVolume(1f, 1f); video.start() }
            }
        } else {
            val image = ImageView(this).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                setBackgroundColor(android.graphics.Color.BLACK)
                layoutParams = LinearLayout.LayoutParams(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                    (resources.displayMetrics.heightPixels * 0.52f).toInt()
                )
            }
            NovaUi.addPinchZoom(image)
            column.addView(image)
            lifecycleScope.launch(Dispatchers.IO) {
                val bmp = runCatching {
                    if (row.file != null) {
                        NovaMedia.decodeSampledFile(row.file.absolutePath, 2000)
                    } else if (row.uri != null) {
                        contentResolver.openInputStream(row.uri)?.use {
                            NovaMedia.decodeSampledBytes(it.readBytes(), 2000)
                        }
                    } else null
                }.getOrNull()
                if (bmp != null) withContext(Dispatchers.Main) { image.setImageBitmap(bmp) }
            }
        }
        if (row.subtitle.isNotBlank()) {
            column.addView(NovaUi.body(this, row.subtitle, 12f, NovaUi.primaryText(this)))
        }
        val actions = NovaUi.row(this)
        actions.addView(NovaUi.smallButton(this, "Delete") { confirmDelete(row) })
        actions.addView(NovaUi.smallButton(this, "Share") {
            runCatching {
                val uri = row.uri ?: row.file?.let {
                    FileProvider.getUriForFile(this, "$packageName.fileprovider", it)
                } ?: return@smallButton
                val share = Intent(Intent.ACTION_SEND)
                    .putExtra(Intent.EXTRA_STREAM, uri)
                    .setType(row.file?.let { mimeOf(it) } ?: "*/*")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                startActivity(Intent.createChooser(share, "Share"))
            }
        })
        column.addView(actions)
        NovaUi.dialog(this, row.title, column, onClose = { player?.stopPlayback() })
    }

    private fun confirmDelete(row: MediaRow) {
        NovaUi.confirm(
            this, "Delete this item?",
            "${row.title}\n\nIt will be removed from this phone.",
            "Delete"
        ) { deleteRow(row) }
    }

    private fun deleteRow(row: MediaRow) {
        val file = row.file
        if (file != null) {
            val ok = runCatching { file.delete() }.getOrDefault(false)
            toast(if (ok) "Deleted ${row.title}." else "Could not delete that file.")
            contentColumn?.let { load(it) }
            return
        }
        val uri = row.uri ?: return
        try {
            val deleted = contentResolver.delete(uri, null, null)
            toast(if (deleted > 0) "Deleted ${row.title}." else "Could not delete that item.")
            contentColumn?.let { load(it) }
        } catch (e: android.app.RecoverableSecurityException) {
            // The system asks once for items it does not own outright.
            runCatching {
                deleteRequestLauncher.launch(
                    androidx.activity.result.IntentSenderRequest.Builder(e.userAction.actionIntent.intentSender).build()
                )
            }.onFailure { toast("Could not delete that item.") }
        } catch (e: Exception) {
            toast("Could not delete that item: ${e.message ?: "unknown error"}")
        }
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

    private fun mimeOf(file: File): String =
        android.webkit.MimeTypeMap.getSingleton()
            .getMimeTypeFromExtension(file.extension.lowercase()) ?: "*/*"
}
