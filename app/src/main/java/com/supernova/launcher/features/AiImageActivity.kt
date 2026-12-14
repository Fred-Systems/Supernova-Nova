package com.supernova.launcher.features

import android.app.WallpaperManager
import android.content.Intent
import android.graphics.BitmapFactory
import android.os.Bundle
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.supernova.launcher.SupernovaApp
import com.supernova.launcher.data.Pref
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import com.supernova.launcher.R
import kotlinx.coroutines.withContext
import java.io.File

// AI wallpapers, free with no sign-up through Pollinations image generation.
// Generate, look, then keep it as a wallpaper option, save it to the
// gallery, and/or set it as the home or lock wallpaper. When the user hides
// this behind the Safe Mode code, this screen asks for the code first.
class AiImageActivity : AppCompatActivity() {

    private var currentBytes: ByteArray? = null
    private var currentPrompt: String = ""
    private lateinit var preview: ImageView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        val preset = intent.getStringExtra(EXTRA_PROMPT)?.trim().orEmpty()
        if (preset.isNotBlank()) {
            promptInput.setText(preset)
            generate(preset)
        }
        refreshOptions()
    }

    private lateinit var promptInput: android.widget.EditText
    private lateinit var optionsColumn: LinearLayout

    private fun buildUi() {
        val outer = ScrollView(this).apply {
            layoutParams = android.view.ViewGroup.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(NovaUi.dp(this@AiImageActivity, 16), NovaUi.dp(this@AiImageActivity, 16),
                NovaUi.dp(this@AiImageActivity, 16), NovaUi.dp(this@AiImageActivity, 24))
            setBackgroundColor(NovaUi.primaryText(this@AiImageActivity).let { 0xFF12141A.toInt() })
        }
        outer.addView(root)

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            NovaUi.gradientHeader(this@AiImageActivity, this)
        }
        header.addView(NovaUi.title(this, "AI wallpapers", 24f).apply {
            setTextColor(android.graphics.Color.WHITE)
        })
        header.addView(NovaUi.body(this,
            "Describe a picture and generate it (free, no sign-up). Then save it, set it as wallpaper, or both.", 14f,
            0xE6FFFFFF.toInt()))
        root.addView(header)

        val promptCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            NovaUi.cardBackground(this@AiImageActivity, this)
            layoutParams = LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = NovaUi.dp(this@AiImageActivity, 14) }
        }
        promptInput = NovaUi.input(this, "A quiet mountain lake at sunrise, painterly")
        promptCard.addView(promptInput)
        promptCard.addView(NovaUi.button(this, "Generate image") {
            val prompt = promptInput.text.toString().trim()
            if (prompt.isBlank()) toast("Describe the image first.") else generate(prompt)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT
            )
        })
        root.addView(promptCard)

        val previewCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            NovaUi.cardBackground(this@AiImageActivity, this)
            layoutParams = LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = NovaUi.dp(this@AiImageActivity, 14) }
        }
        preview = ImageView(this).apply {
            adjustViewBounds = true
            setBackgroundColor(android.graphics.Color.DKGRAY)
            layoutParams = LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT, NovaUi.dp(this@AiImageActivity, 320)
            )
        }
        previewCard.addView(preview)
        val actions = NovaUi.row(this)
        actions.addView(NovaUi.chip(this, "Save to options") { saveToOptions() })
        actions.addView(NovaUi.chip(this, "Save to gallery") { saveToGallery() })
        actions.addView(NovaUi.chip(this, "Set as wallpaper") { chooseTarget() })
        previewCard.addView(actions)
        root.addView(previewCard)

        val dynamicCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            NovaUi.cardBackground(this@AiImageActivity, this)
            layoutParams = LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = NovaUi.dp(this@AiImageActivity, 14) }
        }
        dynamicCard.addView(NovaUi.title(this, "Weather wallpapers", 17f))
        val dynamicRow = NovaUi.row(this)
        val dynamic = CheckBox(this).apply {
            text = "Match wallpaper to weather and time"
            setTextColor(NovaUi.primaryText(this@AiImageActivity))
        }
        val daily = CheckBox(this).apply {
            text = "Change it every day"
            setTextColor(NovaUi.primaryText(this@AiImageActivity))
        }
        dynamicRow.addView(dynamic); dynamicRow.addView(daily)
        dynamicCard.addView(dynamicRow)
        dynamicCard.addView(NovaUi.button(this, "Apply a weather/time wallpaper now") { applyDynamicNow() }.apply {
            layoutParams = LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT
            )
        })
        dynamicCard.addView(NovaUi.button(this, "Use the animated weather wallpaper") { applyAnimatedNow() }.apply {
            layoutParams = LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT
            )
        })
        dynamicCard.addView(NovaUi.button(this, "Clear the drawer wallpaper") {
            FeatureStore.clearDrawerWallpaper(this)
            toast("Drawer wallpaper cleared — back to the theme surface.")
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT
            )
        })
        root.addView(dynamicCard)
        val graph = (application as SupernovaApp).graph
        lifecycleScope.launch(Dispatchers.IO) {
            val prefs = graph.preferences.snapshot()
            withContext(Dispatchers.Main) {
                dynamic.isChecked = prefs.dynamicWallpaper
                daily.isChecked = prefs.dailyWallpaper
            }
        }
        dynamic.setOnCheckedChangeListener { _, checked ->
            lifecycleScope.launch { graph.preferences.set(Pref.dynamicWallpaper, checked) }
            if (checked) applyDynamicNow()
        }
        daily.setOnCheckedChangeListener { _, checked ->
            lifecycleScope.launch { graph.preferences.set(Pref.dailyWallpaper, checked) }
            if (checked) {
                lifecycleScope.launch { graph.preferences.set(Pref.dynamicWallpaper, true) }
                if (!dynamic.isChecked) dynamic.isChecked = true
                applyDynamicNow()
            }
        }

        root.addView(NovaUi.title(this, "Saved wallpaper options", 17f).apply {
            layoutParams = LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = NovaUi.dp(this@AiImageActivity, 18) }
        })
        optionsColumn = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(optionsColumn)
        setContentView(outer)
    }

    private fun generate(prompt: String) {
        if (FeatureStore.aiImageHiddenBySafe(this)) {
            promptForSafeCode { generate(prompt) }
            return
        }
        currentPrompt = prompt
        toast("Generating...")
        lifecycleScope.launch(Dispatchers.IO) {
            val result = AiClient.generateImageBytes(this@AiImageActivity, prompt) { status ->
                runOnUiThread { toast(status) }
            }
            withContext(Dispatchers.Main) {
                val bytes = result.getOrNull()
                if (bytes == null) {
                    toast("Generation failed: ${result.exceptionOrNull()?.message ?: "no connection"}")
                } else {
                    currentBytes = bytes
                    val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    preview.setImageBitmap(bitmap)
                }
            }
        }
    }

    private fun saveToOptions() {
        val bytes = currentBytes ?: run { toast("Generate an image first."); return }
        lifecycleScope.launch(Dispatchers.IO) {
            val file = NovaMedia.saveToWallpaperOptions(this@AiImageActivity, bytes, currentPrompt)
            withContext(Dispatchers.Main) {
                toast(if (file != null) "Saved to wallpaper options." else "Could not save.")
                refreshOptions()
            }
        }
    }

    private fun saveToGallery() {
        val bytes = currentBytes ?: run { toast("Generate an image first."); return }
        lifecycleScope.launch(Dispatchers.IO) {
            val uri = NovaMedia.saveBytesToGallery(
                this@AiImageActivity, bytes,
                "nova_wallpaper_${System.currentTimeMillis()}.jpg"
            )
            withContext(Dispatchers.Main) {
                toast(if (uri != null) "Saved to gallery (Pictures/Supernova)." else "Could not save to gallery.")
            }
        }
    }

    // Everywhere this image can go, all checked to start: tick what you
    // want — home, lock, drawer (the app drawer's own background), or any
    // mix, each different if you like.
    private fun chooseTarget() {
        if (currentBytes == null) { toast("Generate an image first."); return }
        val checked = booleanArrayOf(true, true, true)
        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.wallpaper_targets_title))
            .setMultiChoiceItems(
                arrayOf(
                    getString(R.string.wallpaper_target_home),
                    getString(R.string.wallpaper_target_lock),
                    getString(R.string.wallpaper_target_drawer)
                ),
                checked
            ) { _, _, _ -> }
            .setPositiveButton(R.string.wallpaper_set) { _, _ ->
                if (!checked[0] && !checked[1] && !checked[2]) {
                    toast("Tick at least one place first.")
                    return@setPositiveButton
                }
                applyToTargets(checked[0], checked[1], checked[2])
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun applyToTargets(home: Boolean, lock: Boolean, drawer: Boolean) {
        val bytes = currentBytes ?: return
        lifecycleScope.launch(Dispatchers.IO) {
            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            var ok = bitmap != null
            if (bitmap != null) {
                if (home || lock) {
                    var target = 0
                    if (home) target = target or WallpaperManager.FLAG_SYSTEM
                    if (lock) target = target or WallpaperManager.FLAG_LOCK
                    ok = ok && runCatching {
                        NovaMedia.setWallpaper(this@AiImageActivity, bitmap, target)
                    }.isSuccess
                }
                if (drawer) {
                    ok = ok && FeatureStore.setDrawerWallpaper(this@AiImageActivity, bitmap)
                }
            }
            withContext(Dispatchers.Main) {
                toast(if (ok) "Wallpaper set." else "Could not set the wallpaper.")
            }
        }
    }

    private fun applyAnimatedNow() {
        val graph = (application as SupernovaApp).graph
        lifecycleScope.launch { graph.preferences.set(Pref.animatedWallpaper, true) }
        val ok = try {
            startActivity(
                Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER).putExtra(
                    WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,
                    android.content.ComponentName(this, WeatherLiveWallpaperService::class.java)
                )
            )
            true
        } catch (e: Exception) {
            false
        }
        toast(if (ok) "Animated weather wallpaper on." else "Could not start the animated wallpaper.")
    }

    private fun applyDynamicNow() {
        toast("Reading the weather and time...")
        lifecycleScope.launch(Dispatchers.IO) {
            val result = DynamicWallpaper.applyForNow(this@AiImageActivity)
            withContext(Dispatchers.Main) {
                toast(result.getOrElse { "Could not apply: ${it.message ?: ""}" })
                FeatureStore.setDynamicLastDay(this@AiImageActivity, GeoWeather.todayKey())
            }
        }
    }

    private fun refreshOptions() {
        if (!::optionsColumn.isInitialized) return
        optionsColumn.removeAllViews()
        val dir = FeatureStore.wallpaperOptionsDir(this)
        val files = dir.listFiles()?.filter { it.isFile }?.sortedByDescending { it.lastModified() } ?: emptyList()
        if (files.isEmpty()) {
            optionsColumn.addView(NovaUi.body(this, "No saved options yet. Generate one above and tap Save to wallpaper options."))
            return
        }
        files.take(24).forEach { file ->
            optionsColumn.addView(NovaUi.smallButton(this, file.name) { showSaved(file) })
        }
    }

    private fun showSaved(file: File) {
        val bitmap = BitmapFactory.decodeFile(file.absolutePath) ?: return
        preview.setImageBitmap(bitmap)
        currentBytes = file.readBytes()
        currentPrompt = file.name
    }

    private fun promptForSafeCode(onUnlocked: () -> Unit) {
        val code = NovaUi.input(this, "Safe Mode code")
        code.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        MaterialAlertDialogBuilder(this)
            .setTitle("AI wallpapers are hidden behind your Safe Mode code")
            .setMessage("Enter the code to unhide this feature. Use Safe Mode to hide it again.")
            .setView(code)
            .setPositiveButton("Unhide") { _, _ ->
                if (FeatureStore.checkSafeCode(this, code.text.toString())) {
                    FeatureStore.setLockHidesAiImage(this, false)
                    onUnlocked()
                } else toast("That code is not right.")
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    companion object { const val EXTRA_PROMPT = "nova_image_prompt" }
}
