package com.supernova.launcher.features

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.widget.ScrollView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import com.supernova.launcher.SupernovaApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

// Updates from this fork's own releases. Checks the newest GitHub release,
// and when the installed build is behind, downloads the APK and hands it to
// the system installer in one tap chain.
class UpdatesActivity : AppCompatActivity() {

    private lateinit var status: android.widget.TextView
    private var downloadUrl: String = ""
    private var releaseName: String = ""
    private var releaseTag: String = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = NovaUi.root(this)
        root.addView(NovaUi.title(this, "Updates"))
        status = NovaUi.body(this, "Current version: ${SupernovaApp.versionLabel(this)}")
        root.addView(status)
        val scroll = ScrollView(this)
        val column = android.widget.LinearLayout(this).apply { orientation = android.widget.LinearLayout.VERTICAL }
        scroll.addView(column)
        root.addView(scroll)
        root.addView(NovaUi.button(this, "Check for updates") { check(column) })
        root.addView(NovaUi.button(this, "Install downloaded update") { installDownloaded() })
        setContentView(root)
    }

    private fun check(column: android.widget.LinearLayout) {
        status.text = "Checking the newest release..."
        lifecycleScope.launch(Dispatchers.IO) {
            val result = runCatching {
                val conn = URL("https://api.github.com/repos/$REPO/releases/latest").openConnection() as HttpURLConnection
                conn.setRequestProperty("Accept", "application/vnd.github+json")
                conn.setRequestProperty("User-Agent", "Strata-Updater")
                conn.connectTimeout = 15_000; conn.readTimeout = 20_000
                try {
                    val text = conn.inputStream.bufferedReader().use { it.readText() }
                    val json = JSONObject(text)
                    val tag = json.optString("tag_name")
                    val name = json.optString("name").ifBlank { tag }
                    val body = json.optString("body")
                    val assets = json.optJSONArray("assets")
                    val apkUrl = pickApkUrl(assets)
                    Triple(tag, name, body) to apkUrl
                } finally { conn.disconnect() }
            }
            withContext(Dispatchers.Main) {
                val (info, apkUrl) = result.getOrElse {
                    status.text = "Could not check: ${it.message ?: "network error"}"
                    return@withContext
                }
                val (tag, name, body) = info
                downloadUrl = apkUrl
                releaseName = name
                releaseTag = tag
                column.removeAllViews()
                column.addView(NovaUi.body(this@UpdatesActivity, "Latest: $name ($tag)"))
                if (body.isNotBlank()) column.addView(NovaUi.body(this@UpdatesActivity, body))
                val current = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()
                val newer = isNewer(tag.removePrefix("v"), current.removePrefix("v"))
                status.text = if (newer) "A newer release is ready: $tag" else "You are up to date ($current)."
                if (apkUrl.isNotBlank()) {
                    column.addView(NovaUi.button(this@UpdatesActivity, "Save the APK file") {
                        saveApk()
                    })
                }
                if (newer && apkUrl.isNotBlank()) {
                    column.addView(NovaUi.button(this@UpdatesActivity, "Download and install") { download() })
                } else if (newer) {
                    column.addView(NovaUi.body(this@UpdatesActivity, "The release has no APK asset yet."))
                }
            }
        }
    }

    // The release APK's download URL: the Strata-*.apk asset when the
    // release carries one (a stray APK never wins over it), else the first
    // APK asset, else "".
    private fun pickApkUrl(assets: org.json.JSONArray?): String {
        if (assets == null) return ""
        var first = ""
        var preferred = ""
        for (i in 0 until assets.length()) {
            val asset = assets.getJSONObject(i)
            val assetName = asset.optString("name")
            if (!assetName.endsWith(".apk")) continue
            if (first.isBlank()) first = asset.optString("browser_download_url")
            if (preferred.isBlank() && assetName.startsWith("Strata-", ignoreCase = true)) {
                preferred = asset.optString("browser_download_url")
            }
        }
        return preferred.ifBlank { first }
    }

    // Keeps the release APK as a file (to share or copy), without installing.
    private fun saveApk() {
        if (downloadUrl.isBlank()) { toast("No download link for this release."); return }
        val tag = releaseTag.ifBlank { releaseName }
        val name = "Strata-${tag.replace(Regex("[^A-Za-z0-9._-]+"), "-")}.apk"
        runCatching {
            saveApkLauncher.launch(name)
        }.onFailure { toast("No file manager to save the APK with.") }
    }

    private val saveApkLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/vnd.android.package-archive")
    ) { uri ->
        if (uri == null || downloadUrl.isBlank()) return@registerForActivityResult
        status.text = "Saving the APK..."
        lifecycleScope.launch(Dispatchers.IO) {
            val ok = runCatching {
                val conn = URL(downloadUrl).openConnection() as HttpURLConnection
                conn.connectTimeout = 20_000
                conn.readTimeout = 300_000
                conn.setRequestProperty("User-Agent", "Strata-Updater")
                try {
                    contentResolver.openOutputStream(uri)?.use { out ->
                        conn.inputStream.use { input -> input.copyTo(out) }
                    } ?: error("no output")
                } finally {
                    conn.disconnect()
                }
            }.isSuccess
            withContext(Dispatchers.Main) {
                status.text = if (ok) "APK saved. Share it from Files whenever you like."
                else "Could not save the APK."
            }
        }
    }

    private fun download() {
        if (downloadUrl.isBlank()) { toast("No download link for this release."); return }
        status.text = "Downloading $releaseName..."
        lifecycleScope.launch(Dispatchers.IO) {
            val result = runCatching {
                val conn = URL(downloadUrl).openConnection() as HttpURLConnection
                conn.connectTimeout = 20_000; conn.readTimeout = 300_000
                conn.setRequestProperty("User-Agent", "Strata-Updater")
                try {
                    val file = File(cacheDir, "share/nova_update.apk").apply { parentFile?.mkdirs() }
                    conn.inputStream.use { input -> file.outputStream().use { input.copyTo(it) } }
                    file
                } finally { conn.disconnect() }
            }
            withContext(Dispatchers.Main) {
                result.onSuccess {
                    status.text = "Downloaded. Opening the installer..."
                    installFile(it)
                }.onFailure {
                    status.text = "Download failed: ${it.message ?: "network error"}"
                }
            }
        }
    }

    private fun installDownloaded() {
        val file = File(cacheDir, "share/nova_update.apk").apply { parentFile?.mkdirs() }
        if (!file.exists() || file.length() == 0L) {
            toast("No downloaded update yet. Check for updates first.")
            return
        }
        installFile(file)
    }

    private fun installFile(file: File) {
        // Android 8+ refuses the installer without "install unknown apps"
        // for this app: ask for it instead of opening a screen that does
        // nothing.
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O &&
            !packageManager.canRequestPackageInstalls()
        ) {
            NovaUi.confirm(
                this, "Allow installs",
                "Android needs your permission to install updates from Strata. " +
                    "Turn on \"Allow from this source\" on the next screen, then tap Install again.",
                "Open the setting"
            ) {
                runCatching {
                    startActivity(
                        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)
                            .setData(android.net.Uri.parse("package:$packageName"))
                    )
                }.onFailure {
                    toast("Open Settings > Apps > Strata > Install unknown apps.")
                }
            }
            return
        }
        val uri = runCatching { FileProvider.getUriForFile(this, "$packageName.fileprovider", file) }
            .getOrElse {
                toast("Could not open the installer for this file.")
                return
            }
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        runCatching { startActivity(intent) }
            .onFailure { toast("No installer available for this file.") }
    }

    private fun isNewer(latest: String, current: String): Boolean {
        fun parts(v: String) = v.split('.', '-', '_').mapNotNull { it.toIntOrNull() }
        val a = parts(latest); val b = parts(current)
        for (i in 0 until maxOf(a.size, b.size)) {
            val av = a.getOrElse(i) { 0 }; val bv = b.getOrElse(i) { 0 }
            if (av != bv) return av > bv
        }
        return false
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    companion object {
        // This fork's releases. Kept in one place so a rename is one edit.
        const val REPO = "Fred-Systems/Strata-Launcher"
    }
}
