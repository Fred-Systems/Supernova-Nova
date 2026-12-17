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
    private lateinit var engineRow: LinearLayout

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

        val builtInCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            NovaUi.cardBackground(this@AiImageActivity, this)
            layoutParams = LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = NovaUi.dp(this@AiImageActivity, 14) }
        }
        builtInCard.addView(NovaUi.title(this, "Built-in wallpapers", 17f))
        builtInCard.addView(NovaUi.body(this,
            "Drawn on the phone, in sections: Dark, Abstract, Nature, Water, Great views and Landmarks."))
        builtInCard.addView(NovaUi.button(this, "Browse built-in wallpapers") {
            runCatching {
                startActivity(Intent(this, BuiltInWallpapersActivity::class.java))
            }
        })
        root.addView(builtInCard)

        val dynamicCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            NovaUi.cardBackground(this@AiImageActivity, this)
            layoutParams = LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = NovaUi.dp(this@AiImageActivity, 14) }
        }
        val engineCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            NovaUi.cardBackground(this@AiImageActivity, this)
            layoutParams = LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = NovaUi.dp(this@AiImageActivity, 14) }
        }
        engineCard.addView(NovaUi.title(this, "Image engine", 17f))
        engineRow = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        engineCard.addView(engineRow)
        root.addView(engineCard)
        refreshEngineRow()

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
        dynamicCard.addView(NovaUi.button(this, "Apply a weather/time wallpaper now") { chooseDynamicTargets(animated = false) }.apply {
            layoutParams = LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT
            )
        })
        dynamicCard.addView(NovaUi.button(this, "Use the animated weather wallpaper") { chooseDynamicTargets(animated = true) }.apply {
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

    // Which provider and model AI images use: its own, not the chat one,
    // with the provider's live model list to pick from.
    private fun refreshEngineRow() {
        if (!::engineRow.isInitialized) return
        engineRow.removeAllViews()
        val provider = AiProvider.of(
            FeatureStore.imageProviderId(this).ifBlank { FeatureStore.providerId(this) }
        )
        engineRow.addView(NovaUi.body(this, "Provider: ${provider.label}", 14f, NovaUi.primaryText(this)))
        val model = FeatureStore.imageModel(this, provider.name)
        engineRow.addView(NovaUi.body(
            this,
            if (model.isBlank()) "Model: the provider's default" else "Model: $model", 13f
        ))
        val row = NovaUi.row(this)
        row.addView(NovaUi.smallButton(this, "Choose provider") { chooseImageProvider() })
        row.addView(NovaUi.smallButton(this, "Fetch live models") { fetchImageModels(provider) })
        engineRow.addView(row)
    }

    private fun chooseImageProvider() {
        val providers = AiProvider.entries
        NovaUi.menu(this, "Image provider", providers.map { it.label }) { which ->
            FeatureStore.setImageProviderId(this, providers[which].name)
            refreshEngineRow()
        }
    }

    private fun fetchImageModels(provider: AiProvider) {
        val key = FeatureStore.apiKey(this, provider.name)
        if (provider.needsKey && key.isBlank()) {
            toast("Add a key for ${provider.label} in the AI area first.")
            return
        }
        toast("Fetching ${provider.label} models...")
        lifecycleScope.launch(Dispatchers.IO) {
            val result = AiClient.fetchModels(this@AiImageActivity, provider, key)
            withContext(Dispatchers.Main) {
                result.onSuccess { models ->
                    if (models.isEmpty()) {
                        toast("No models returned.")
                    } else {
                        NovaUi.menu(this@AiImageActivity, "${provider.label} models", models) { which ->
                            FeatureStore.setImageModel(this@AiImageActivity, provider.name, models[which])
                            refreshEngineRow()
                        }
                    }
                }.onFailure { toast("Could not fetch models: ${it.message ?: ""}") }
            }
        }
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

    // Set as wallpaper opens the launcher's crop screen: the image fills the
    // screen to be moved and zoomed into place first, then Set asks where it
    // goes (home, lock, drawer, or any mix).
    private fun chooseTarget() {
        val bytes = currentBytes ?: run { toast("Generate an image first."); return }
        runCatching {
            val file = File(cacheDir, "share/nova_wallpaper.jpg").apply { parentFile?.mkdirs() }
            file.writeBytes(bytes)
            val uri = androidx.core.content.FileProvider.getUriForFile(
                this, "$packageName.fileprovider", file
            )
            startActivity(
                Intent(this, com.supernova.launcher.WallpaperCropActivity::class.java)
                    .setData(uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            )
        }.onFailure {
            toast("Could not open the wallpaper cropper: ${it.message ?: "unknown error"}")
        }
    }

    // Where the weather wallpaper goes: home, lock, drawer (any mix).
    private fun chooseDynamicTargets(animated: Boolean) {
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(NovaUi.body(this,
            if (animated)
                "The animated weather wallpaper covers the home and lock screens together; the app drawer can get the matching still."
            else "Where should the weather wallpaper go?"))
        fun box(label: String, checked: Boolean) = CheckBox(this).apply {
            text = label
            isChecked = checked
            setTextColor(NovaUi.primaryText(this@AiImageActivity))
        }
        val home = box("Home screen", true)
        val lock = box("Lock screen", !animated)
        val drawerBox = box("App drawer", false)
        column.addView(home); column.addView(lock); column.addView(drawerBox)
        var dlg: android.app.Dialog? = null
        column.addView(NovaUi.button(this, "Apply") {
            dlg?.dismiss()
            if (animated) {
                if (home.isChecked || lock.isChecked) applyAnimatedNow()
                if (drawerBox.isChecked) applyDynamicTo(home = false, lock = false, drawer = true)
                if (!home.isChecked && !lock.isChecked && !drawerBox.isChecked) {
                    toast("Tick at least one place first.")
                }
            } else if (!home.isChecked && !lock.isChecked && !drawerBox.isChecked) {
                toast("Tick at least one place first.")
            } else {
                applyDynamicTo(home.isChecked, lock.isChecked, drawerBox.isChecked)
            }
        })
        dlg = NovaUi.dialog(this, "Weather wallpaper", column)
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

    private fun applyDynamicTo(home: Boolean, lock: Boolean, drawer: Boolean) {
        toast("Reading the weather and time...")
        lifecycleScope.launch(Dispatchers.IO) {
            val result = DynamicWallpaper.applyForNow(this@AiImageActivity, home = home, lock = lock, drawer = drawer)
            withContext(Dispatchers.Main) {
                toast(result.getOrElse { "Could not apply: ${it.message ?: ""}" })
                FeatureStore.setDynamicLastDay(this@AiImageActivity, GeoWeather.todayKey())
            }
        }
    }

    private fun applyDynamicNow() = applyDynamicTo(home = true, lock = false, drawer = false)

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
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(NovaUi.body(this,
            "AI wallpapers are hidden behind your Safe Mode code. Enter it to unhide this feature. " +
                "Use Safe Mode to hide it again."))
        val code = NovaUi.input(this, "Safe Mode code")
        code.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        column.addView(code)
        var dlg: android.app.Dialog? = null
        column.addView(NovaUi.button(this, "Unhide") {
            if (FeatureStore.checkSafeCode(this, code.text.toString())) {
                FeatureStore.setLockHidesAiImage(this, false)
                dlg?.dismiss()
                onUnlocked()
            } else toast("That code is not right.")
        })
        dlg = NovaUi.dialog(this, "AI wallpapers are locked", column)
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    companion object { const val EXTRA_PROMPT = "nova_image_prompt" }
}
