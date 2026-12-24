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
        // Ideas, one tap away (two scrolling rows).
        val ideaList = listOf(
            "Mountain lake at sunrise" to "A quiet mountain lake at sunrise, painterly",
            "Snowy cabin night" to "A cozy cabin in falling snow at night, warm windows",
            "Desert under stars" to "Sand dunes under a starry desert sky",
            "Futuristic city rain" to "A futuristic city street in the rain, neon reflections",
            "Ocean cliff storm" to "Waves crashing on a rocky cliff under storm clouds",
            "Autumn forest path" to "A forest path in autumn colors, morning mist",
            "Hot air balloons" to "Colorful hot air balloons over green hills at dawn",
            "Cat in a garden" to "A cat sitting in a sunlit flower garden, photorealistic",
            "Old library" to "A grand old library with tall shelves and warm light",
            "Astronaut portrait" to "An astronaut portrait with Earth reflected in the visor",
            "Waterfall jungle" to "A waterfall in a lush jungle, rainbow in the mist",
            "Vintage train Alps" to "A red vintage train crossing an alpine viaduct",
            "Cherry blossom street" to "A quiet street under cherry blossom in spring",
            "Lighthouse sunset" to "A lighthouse on rocks at sunset, calm sea",
            "Cozy reading nook" to "A cozy reading nook by a rainy window, warm lamp light",
            "Volcano island" to "A volcanic island erupting at dusk seen from the sea"
        )
        ideaList.chunked(8).forEach { chunk ->
            val row = NovaUi.row(this)
            chunk.forEach { (chip, prompt) ->
                row.addView(NovaUi.chip(this, chip) { promptInput.setText(prompt) })
            }
            promptCard.addView(android.widget.HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                addView(row)
            })
        }
        promptCard.addView(NovaUi.body(this,
            "Free service pace: the free image service (Pollinations Classic, no key) allows one image " +
                "every 45 seconds per IP — if it is busy, Strata waits out the slot and retries, which " +
                "can take a minute. With your own provider and key selected below, there is no such wait.", 12f))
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
            "Drawn pictures, real photographs, and all 33 weather images, in sections: Dark, Abstract, Nature, Water, Great views, Landmarks, Weather and Photos."))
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
        // Static until the user applies something: opening this screen
        // must not read location or fetch weather.
        val weatherStatus = NovaUi.body(this,
            "Weather and time based — tap below to apply the current one.", 13f)
        dynamicCard.addView(weatherStatus)
        val dynamic = CheckBox(this).apply {
            text = "Weather and time based (auto, updates on unlock)"
            setTextColor(NovaUi.primaryText(this@AiImageActivity))
        }
        dynamicCard.addView(dynamic)
        val live = CheckBox(this).apply {
            text = "Live weather effects over the image"
            setTextColor(NovaUi.primaryText(this@AiImageActivity))
        }
        dynamicCard.addView(live)
        dynamicCard.addView(NovaUi.button(this, "Use weather and time based") {
            chooseDynamicTargets(animated = false)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT
            )
        })
        dynamicCard.addView(NovaUi.button(this, "Use live weather effects") { chooseDynamicTargets(animated = true) }.apply {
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
        var syncingChecks = false
        lifecycleScope.launch(Dispatchers.IO) {
            val prefs = graph.preferences.snapshot()
            withContext(Dispatchers.Main) {
                syncingChecks = true
                dynamic.isChecked = prefs.dynamicWallpaper || prefs.animatedWallpaper
                live.isChecked = FeatureStore.liveWeatherEffects(this@AiImageActivity)
                syncingChecks = false
            }
        }
        dynamic.setOnCheckedChangeListener { _, checked ->
            if (syncingChecks) return@setOnCheckedChangeListener
            lifecycleScope.launch { graph.preferences.set(Pref.dynamicWallpaper, checked) }
            if (checked) chooseDynamicTargets(animated = false)
        }
        live.setOnCheckedChangeListener { _, checked ->
            if (syncingChecks) return@setOnCheckedChangeListener
            FeatureStore.setLiveWeatherEffects(this, checked)
            if (checked) chooseDynamicTargets(animated = true)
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
                toast(if (uri != null) "Saved to gallery (Pictures/Strata)." else "Could not save to gallery.")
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

    // Where the weather wallpaper goes: home, lock, drawer (any mix), each
    // with its own blur tick. The live variant covers home and lock
    // together; the drawer gets the matching still.
    private fun chooseDynamicTargets(animated: Boolean) {
        WallpaperTargets.show(
            this,
            if (animated) "Live weather wallpaper" else "Weather and time based",
            initial = FeatureStore.weatherWpChoice(this),
            live = animated
        ) { choice ->
            FeatureStore.setWeatherWpChoice(this, choice)
            if (animated) {
                applyAnimatedNow(choice)
            } else {
                applyDynamicTo(choice)
            }
        }
    }

    private fun applyAnimatedNow(choice: WallpaperChoice) {
        val graph = (application as SupernovaApp).graph
        lifecycleScope.launch {
            graph.preferences.set(Pref.animatedWallpaper, true)
            graph.preferences.set(Pref.dynamicWallpaper, true)
        }
        lifecycleScope.launch(Dispatchers.IO) {
            if (choice.drawer) {
                val metrics = resources.displayMetrics
                val still = WeatherWallpapers.resolveFile(this@AiImageActivity, null)
                WeatherWallpapers.weatherBitmap(
                    this@AiImageActivity, still, metrics.widthPixels, metrics.heightPixels
                )?.let { bmp ->
                    val drawerBmp = if (choice.drawerBlur) {
                        WallpaperTargets.blurBitmap(bmp, choice.drawerBlurAmount)
                    } else bmp
                    FeatureStore.setDrawerWallpaper(this@AiImageActivity, drawerBmp)
                    if (drawerBmp !== bmp) bmp.recycle()
                }
            }
            withContext(Dispatchers.Main) {
                val ok = (choice.home || choice.lock) &&
                    WallpaperTargets.applyLiveWeather(
                        this@AiImageActivity, choice.liveBlurAmount()
                    )
                toast(
                    when {
                        ok && WallpaperTargets.liveActive(this@AiImageActivity) ->
                            "Live weather wallpaper is on."
                        ok -> "Live weather wallpaper: tap Set wallpaper in the system preview to finish."
                        choice.drawer && !choice.home && !choice.lock ->
                            "Drawer still set. The live wallpaper itself was not ticked."
                        else -> "Could not start the live weather wallpaper."
                    }
                )
            }
        }
    }

    private fun applyDynamicTo(choice: WallpaperChoice) {
        toast("Reading the weather and time...")
        lifecycleScope.launch(Dispatchers.IO) {
            val result = DynamicWallpaper.applyForNow(this@AiImageActivity, choice)
            withContext(Dispatchers.Main) {
                toast(result.getOrElse { "Could not apply: ${it.message ?: ""}" })
                FeatureStore.setDynamicLastDay(this@AiImageActivity, GeoWeather.todayKey())
            }
        }
    }

    private fun applyDynamicNow() = applyDynamicTo(FeatureStore.weatherWpChoice(this))

    private fun refreshOptions() {
        if (!::optionsColumn.isInitialized) return
        optionsColumn.removeAllViews()
        val dir = FeatureStore.wallpaperOptionsDir(this)
        val files = dir.listFiles()?.filter { it.isFile }?.sortedByDescending { it.lastModified() } ?: emptyList()
        if (files.isEmpty()) {
            optionsColumn.addView(NovaUi.body(this, "No saved options yet. Generate one above and tap Save to wallpaper options."))
            return
        }
        // A thumbnail grid: tap one to preview it above.
        val grid = android.widget.GridLayout(this).apply { columnCount = 3 }
        val cellW = (resources.displayMetrics.widthPixels - NovaUi.dp(this, 44)) / 3
        files.take(24).forEach { file ->
            val thumb = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                contentDescription = file.name
                setBackgroundColor(android.graphics.Color.DKGRAY)
                layoutParams = android.widget.GridLayout.LayoutParams().apply {
                    width = cellW - NovaUi.dp(this@AiImageActivity, 6)
                    height = (cellW - NovaUi.dp(this@AiImageActivity, 6)) * 16 / 9
                    setMargins(NovaUi.dp(this@AiImageActivity, 3), NovaUi.dp(this@AiImageActivity, 3),
                        NovaUi.dp(this@AiImageActivity, 3), NovaUi.dp(this@AiImageActivity, 3))
                }
                setOnClickListener { showSaved(file) }
            }
            grid.addView(thumb)
            lifecycleScope.launch(Dispatchers.IO) {
                val opts = BitmapFactory.Options().apply { inSampleSize = 6 }
                val bmp = BitmapFactory.decodeFile(file.absolutePath, opts)
                withContext(Dispatchers.Main) { thumb.setImageBitmap(bmp) }
            }
        }
        optionsColumn.addView(grid)
    }

    private fun showSaved(file: File) {
        val bitmap = NovaMedia.decodeSampledFile(file.absolutePath, 1600) ?: return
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
