package com.supernova.launcher.features

import android.os.Bundle
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

// Notes for the Safe area: private text notes in app-private storage, where
// only this screen sees them. A note is a file; its first line is its title.
class NotesActivity : AppCompatActivity() {

    private lateinit var column: LinearLayout
    private var query: String = ""
    private var editing: File? = null
    private lateinit var editor: EditText

    private fun notesDir(): File = File(filesDir, "safe_notes").apply { mkdirs() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (editing != null) {
                    showList()
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })
        showList()
    }

    private fun root(): LinearLayout {
        val root = NovaUi.root(this)
        setContentView(root)
        return root
    }

    private fun showList() {
        editing = null
        val root = root()
        root.addView(NovaUi.title(this, "Notes"))
        root.addView(NovaUi.button(this, "New note") { showEditor(null) })
        val search = NovaUi.input(this, "Search notes")
        root.addView(search)
        search.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun afterTextChanged(s: android.text.Editable?) {
                query = s?.toString().orEmpty()
                load()
            }
        })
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
            val q = query.trim().lowercase()
            val notes = notesDir().listFiles()?.filter { it.isFile }
                ?.sortedByDescending { it.lastModified() }
                ?.filter { file ->
                    if (q.isEmpty()) true
                    else runCatching { file.readText().lowercase().contains(q) }.getOrDefault(false)
                } ?: emptyList()
            withContext(Dispatchers.Main) {
                column.removeAllViews()
                if (notes.isEmpty()) {
                    column.addView(NovaUi.body(this@NotesActivity, "No notes yet. Tap New note."))
                    return@withContext
                }
                notes.forEach { file -> column.addView(rowFor(file)) }
            }
        }
    }

    private fun rowFor(file: File): LinearLayout {
        val text = runCatching { file.readText() }.getOrDefault("")
        val title = text.lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
        val body = text.lineSequence().drop(1).filter { it.isNotBlank() }.take(2).joinToString(" ")
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            NovaUi.cardBackground(this@NotesActivity, this)
            setPadding(NovaUi.dp(this@NotesActivity, 14), NovaUi.dp(this@NotesActivity, 10),
                NovaUi.dp(this@NotesActivity, 14), NovaUi.dp(this@NotesActivity, 10))
        }
        row.addView(NovaUi.body(this, title.ifBlank { "Untitled note" }, 15f, NovaUi.primaryText(this)))
        row.addView(NovaUi.body(this,
            com.supernova.launcher.AppFormat.date(this, file.lastModified(), "EEEMMMd"), 11f))
        if (body.isNotBlank()) row.addView(NovaUi.body(this, body, 13f))
        row.setOnClickListener { showEditor(file) }
        row.setOnLongClickListener {
            NovaUi.confirm(this, title.ifBlank { "Untitled note" }, "Delete this note?", "Delete") {
                file.delete()
                load()
            }
            true
        }
        return row
    }

    private fun showEditor(file: File?) {
        editing = file
        val root = root()
        val header = NovaUi.row(this)
        header.addView(NovaUi.smallButton(this, "Back") { showList() })
        header.addView(NovaUi.body(
            this, if (file == null) "New note" else "Edit note", 16f, NovaUi.primaryText(this)
        ), LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = NovaUi.dp(this@NotesActivity, 10)
        })
        root.addView(header)
        editor = EditText(this).apply {
            hint = "Write your note..."
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            gravity = android.view.Gravity.TOP
            setTextColor(NovaUi.primaryText(this@NotesActivity))
            setHintTextColor(NovaUi.secondaryText(this@NotesActivity))
            setBackgroundResource(com.supernova.launcher.R.drawable.bg_search_card)
            setPadding(NovaUi.dp(this@NotesActivity, 14), NovaUi.dp(this@NotesActivity, 12),
                NovaUi.dp(this@NotesActivity, 14), NovaUi.dp(this@NotesActivity, 12))
            setText(file?.let { f -> runCatching { f.readText() }.getOrDefault("") }.orEmpty())
        }
        root.addView(editor, LinearLayout.LayoutParams(
            android.view.ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ))
        val actions = NovaUi.row(this)
        actions.addView(NovaUi.button(this, "Save") { save() })
        if (file != null) {
            actions.addView(NovaUi.smallButton(this, "Delete") {
                NovaUi.confirm(this, "Delete note", "Delete this note?", "Delete") {
                    file.delete()
                    showList()
                }
            })
        }
        root.addView(actions)
    }

    private fun save() {
        val text = editor.text?.toString().orEmpty()
        if (text.isBlank()) {
            android.widget.Toast.makeText(this, "The note is empty.", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        val target = editing ?: File(notesDir(), "note_${System.currentTimeMillis()}.txt")
        runCatching { target.writeText(text) }
            .onFailure {
                android.widget.Toast.makeText(this, "Could not save the note.", android.widget.Toast.LENGTH_LONG).show()
            }
            .onSuccess {
                android.widget.Toast.makeText(this, "Note saved.", android.widget.Toast.LENGTH_SHORT).show()
                showList()
            }
    }
}
