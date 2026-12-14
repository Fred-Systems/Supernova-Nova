package com.supernova.launcher.features

import android.content.Intent
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

// The Safe files screen: only the files the admin added during Safe Mode
// setup, kept in app-private storage. Tapping one opens it in a viewer app
// through a read-only content URI; long-press removes it.
class SafeFilesActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = NovaUi.root(this)
        root.addView(NovaUi.title(this, "Files"))
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply {
            addView(column)
            layoutParams = LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        root.addView(scroll)
        setContentView(root)
        load(column)
    }

    private fun load(column: LinearLayout) {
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
                files.forEach { file ->
                    val row = NovaUi.row(this@SafeFilesActivity).apply {
                        setPadding(0, NovaUi.dp(this@SafeFilesActivity, 8), 0, NovaUi.dp(this@SafeFilesActivity, 8))
                    }
                    row.addView(NovaUi.body(this@SafeFilesActivity, file.name, 15f,
                        NovaUi.primaryText(this@SafeFilesActivity)),
                        LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    row.addView(NovaUi.body(this@SafeFilesActivity, sizeLabel(file.length()), 12f))
                    row.setOnClickListener { open(file) }
                    row.setOnLongClickListener {
                        NovaUi.confirm(this@SafeFilesActivity, file.name, "Remove this file?", "Remove") {
                            file.delete()
                            load(column)
                        }
                        true
                    }
                    column.addView(row)
                }
            }
        }
    }

    private fun sizeLabel(bytes: Long): String = when {
        bytes >= 1_000_000 -> "${bytes / 1_000_000} MB"
        bytes >= 1_000 -> "${bytes / 1_000} KB"
        else -> "$bytes B"
    }

    private fun open(file: File) {
        runCatching {
            val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
            val mime = android.webkit.MimeTypeMap.getSingleton()
                .getMimeTypeFromExtension(file.extension.lowercase()) ?: "*/*"
            startActivity(
                Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, mime)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }.onFailure {
            Toast.makeText(this, "No app can open ${file.name}.", Toast.LENGTH_LONG).show()
        }
    }
}
