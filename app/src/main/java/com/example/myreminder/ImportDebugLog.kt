package com.example.myreminder

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Lightweight on-device diagnostic log for screenshot imports so root causes
 * (Gemini HTTP/JSON/batch counts, fallback triggers, OCR lines, parsed candidates)
 * can be viewed, copied, or shared directly from Settings.
 */
object ImportDebugLog {

    data class Entry(
        val timestamp: String,
        val tag: String,
        val message: String
    )

    private const val FILE_NAME = "import_debug_log.txt"
    private const val MAX_BYTES = 256_000

    private fun file(context: Context): File =
        File(context.applicationContext.filesDir, FILE_NAME)

    @Synchronized
    fun clear(context: Context) {
        runCatching { file(context).delete() }
    }

    @Synchronized
    fun append(context: Context, tag: String, message: String) {
        runCatching {
            val f = file(context)
            val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
            val line = "[$ts] [$tag] $message\n"
            f.appendText(line)
            if (f.length() > MAX_BYTES) {
                val tail = f.readText().takeLast(MAX_BYTES / 2)
                f.writeText("--- TRUNCATED ---\n$tail")
            }
        }
    }

    @Synchronized
    fun read(context: Context): String {
        val f = file(context)
        if (!f.exists()) return "No import log recorded yet."
        return runCatching { f.readText() }.getOrElse { "Unable to read import log." }
    }

    @Synchronized
    fun getEntries(context: Context): List<Entry> {
        val f = file(context)
        if (!f.exists()) return emptyList()
        val text = runCatching { f.readText() }.getOrElse { return emptyList() }
        val lineRegex = Regex("""^\[([^\]]+)\]\s*\[([^\]]+)\]\s*(.*)$""")
        return text.lineSequence()
            .mapNotNull { raw ->
                val m = lineRegex.matchEntire(raw) ?: return@mapNotNull null
                Entry(
                    timestamp = m.groupValues[1],
                    tag = m.groupValues[2],
                    message = m.groupValues[3]
                )
            }
            .toList()
            .reversed()
    }
}
