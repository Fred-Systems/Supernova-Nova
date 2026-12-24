package com.supernova.launcher.search

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import android.provider.MediaStore
import android.provider.Telephony
import com.supernova.launcher.runLogged

// Strata smart-search sources: SMS threads (sender shown by contact name, not
// number), on-device files, dial-what-you-type, and the Ask AI row. Each is
// gated by its own pref (and, where it matters, a runtime permission) in
// SearchController's enable map.

class SmsSearchProvider(private val context: Context) : SearchProvider {
    override val id: String = ID

    override fun search(query: String): List<SearchResult> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        if (context.checkSelfPermission(Manifest.permission.READ_SMS) != PackageManager.PERMISSION_GRANTED) {
            return emptyList()
        }
        val results = mutableListOf<SearchResult.Message>()
        runLogged("search sms") {
            val projection = arrayOf(
                Telephony.Sms.THREAD_ID, Telephony.Sms.ADDRESS, Telephony.Sms.BODY
            )
            context.contentResolver.query(
                Telephony.Sms.CONTENT_URI, projection,
                "${Telephony.Sms.BODY} LIKE ?", arrayOf("%$q%"),
                "${Telephony.Sms.DATE} DESC"
            )?.use { cursor ->
                val seenThreads = HashSet<Long>()
                while (cursor.moveToNext() && results.size < MAX_RESULTS) {
                    val threadId = cursor.getLong(0)
                    if (threadId in seenThreads) continue
                    seenThreads.add(threadId)
                    val address = cursor.getString(1).orEmpty()
                    val body = cursor.getString(2).orEmpty()
                    results.add(
                        SearchResult.Message(
                            threadId = threadId,
                            address = address,
                            senderName = contactName(address) ?: address,
                            snippet = body.take(MAX_SNIPPET)
                        )
                    )
                }
            }
        }
        return results
    }

    private fun contactName(address: String): String? {
        if (address.isBlank()) return null
        if (context.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return null
        return runLogged("sms sender name") {
            val uri = Uri.withAppendedPath(
                ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(address)
            )
            context.contentResolver.query(
                uri, arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull()
    }

    companion object {
        const val ID = "sms"
        private const val MAX_RESULTS = 6
        private const val MAX_SNIPPET = 120
    }
}

class FileSearchProvider(private val context: Context) : SearchProvider {
    override val id: String = ID

    override fun search(query: String): List<SearchResult> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val results = mutableListOf<SearchResult.FileHit>()
        runLogged("search files") {
            val projection = arrayOf(
                MediaStore.Files.FileColumns._ID,
                MediaStore.Files.FileColumns.DISPLAY_NAME,
                MediaStore.Files.FileColumns.MIME_TYPE
            )
            context.contentResolver.query(
                MediaStore.Files.getContentUri("external"), projection,
                "${MediaStore.Files.FileColumns.DISPLAY_NAME} LIKE ?", arrayOf("%$q%"),
                "${MediaStore.Files.FileColumns.DATE_MODIFIED} DESC"
            )?.use { cursor ->
                while (cursor.moveToNext() && results.size < MAX_RESULTS) {
                    val id = cursor.getLong(0)
                    val name = cursor.getString(1).orEmpty()
                    val mime = cursor.getString(2).orEmpty()
                    if (name.isBlank()) continue
                    val uri = Uri.withAppendedPath(
                        MediaStore.Files.getContentUri("external"), id.toString()
                    )
                    results.add(SearchResult.FileHit(name, uri.toString(), mime))
                }
            }
        }
        return results
    }

    companion object {
        const val ID = "files"
        private const val MAX_RESULTS = 8
    }
}

// Typing digits on a QWERTY keyboard (or T9 letters on a keypad phone) right
// in search: a mostly-numeric query offers to call it.
class DialSearchProvider : SearchProvider {
    override val id: String = ID

    override fun search(query: String): List<SearchResult> {
        val q = query.trim()
        val digits = q.count { it.isDigit() }
        if (digits < 2) return emptyList()
        if (!q.all { it.isDigit() || it == '+' || it == ' ' || it == '-' || it == '(' || it == ')' || it == '*' || it == '#' }) {
            return emptyList()
        }
        return listOf(SearchResult.Dial(q))
    }

    companion object { const val ID = "dial" }
}

class AskAiSearchProvider(private val enabled: () -> Boolean) : SearchProvider {
    override val id: String = ID

    override fun search(query: String): List<SearchResult> {
        val q = query.trim()
        if (q.isEmpty() || !enabled()) return emptyList()
        return listOf(SearchResult.AskAi(q))
    }

    companion object { const val ID = "ask_ai" }
}

// T9 keypad matching: "8388464" finds "Testing" (8=TUV 3=DEF 8 8 4=GHI 6=MNO
// 4). Only digit-only queries of 3+ digits, and only as an extra tier behind
// the real matchers in AppMatcher.
object T9Matcher {

    private val DIGITS = mapOf(
        '2' to "abc", '3' to "def", '4' to "ghi", '5' to "jkl",
        '6' to "mno", '7' to "pqrs", '8' to "tuv", '9' to "wxyz"
    )

    fun isT9Query(query: String): Boolean {
        val q = query.trim()
        return q.length >= 3 && q.all { it in '2'..'9' }
    }

    fun matches(label: String, query: String): Boolean {
        val q = query.trim().lowercase()
        if (!isT9Query(q)) return false
        val words = label.lowercase().split(Regex("[^a-z]+")).filter { it.isNotEmpty() }
        return words.any { word ->
            word.length >= q.length && word.indices.all { i ->
                val digit = q[i]
                DIGITS[digit]?.contains(word[i]) == true
            }
        }
    }
}
