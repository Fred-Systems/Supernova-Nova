package com.supernova.launcher.features

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

// This week's Torah portion, fetched from Hebcal's free converter (its
// events list the week's parsha for any day of that week) and cached in
// FeatureStore until the Shabbat it belongs to has passed.
object Parsha {

    suspend fun current(context: Context): String = withContext(Dispatchers.IO) {
        if (!FeatureStore.parshaStale(context)) {
            val cached = FeatureStore.parsha(context)
            if (cached.isNotBlank()) return@withContext cached
        }
        val fetched = fetch()
        if (fetched.isBlank()) return@withContext FeatureStore.parsha(context)
        // Valid until the Sunday after this Shabbat.
        val until = Calendar.getInstance().apply {
            while (get(Calendar.DAY_OF_WEEK) != Calendar.SUNDAY) add(Calendar.DAY_OF_YEAR, 1)
            set(Calendar.HOUR_OF_DAY, 23)
            set(Calendar.MINUTE, 59)
            set(Calendar.SECOND, 59)
        }.timeInMillis
        FeatureStore.setParsha(context, fetched, until)
        fetched
    }

    private fun fetch(): String = runCatching {
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        val conn = URL("https://www.hebcal.com/converter?cfg=json&date=$today&g2h=1")
            .openConnection() as HttpURLConnection
        conn.connectTimeout = 12_000
        conn.readTimeout = 15_000
        try {
            val text = conn.inputStream.bufferedReader().use { it.readText() }
            val events = JSONObject(text).optJSONArray("events") ?: return@runCatching ""
            (0 until events.length())
                .mapNotNull { events.optString(it).takeIf { e -> e.startsWith("Parashat ") } }
                .firstOrNull()
                ?.removePrefix("Parashat ")
                .orEmpty()
        } finally {
            conn.disconnect()
        }
    }.getOrDefault("")
}
