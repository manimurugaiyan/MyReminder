package com.example.myreminder

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class ShopCommand(
    val shop: String,
    val items: List<String>,
    val heard: String = "",
    val usedAi: Boolean = false
)

fun shopKey(name: String): String = name.lowercase().replace("'s", "s").replace(Regex("[^\\p{L}\\p{N}]"), "")

private fun titleCase(s: String) = s.trim().split(" ").joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }

object ShoppingVoiceHelper {

    /** True when speech from the normal reminder mic is really a shopping command. */
    fun looksLikeShopping(text: String, shops: List<String>): Boolean {
        val t = text.lowercase()
        return Regex("\\b(shopping|cart)\\b|\\bbuy .+ (from|at) (?!\\d)\\p{L}").containsMatchIn(t) ||
            shops.any { it.isNotBlank() && Regex("\\b(from|at|in) ${Regex.escape(it.lowercase())}\\b").containsMatchIn(t) }
    }

    /** Uses Gemini when AI is on; otherwise, or on any failure, uses the offline rules. */
    suspend fun parse(context: Context, text: String, lists: List<ReminderEntity>): ShopCommand =
        withContext(Dispatchers.IO) {
            val ai = if (AiImport.isEnabled(context)) runCatching { askAi(context, text, lists) }.getOrNull() else null
            ai ?: parseLocal(text, lists.map { it.title })
        }

    private fun askAi(context: Context, text: String, lists: List<ReminderEntity>): ShopCommand? {
        val existing = lists.joinToString("; ") { r ->
            r.title + ": " + r.getChecklistItems().joinToString(", ") { it.text }
        }
        val prompt = "Extract new shopping items from a spoken command. Existing shops: [" +
            lists.joinToString(", ") { it.title } + "]. Reply with only JSON " +
            "{\"shop\":\"name\",\"items\":[\"item\"]}. Use the shop the person said, even if it is new; " +
            "use an existing spelling only when it is the same shop. Use an empty shop if none was said. " +
            "List every product as its own item, even when there are no commas between them, " +
            "keeping multi-word products and quantities together. Command: $text"
        val body = JSONObject()
            .put("contents", JSONArray().put(JSONObject().put("role", "user")
                .put("parts", JSONArray().put(JSONObject().put("text", prompt)))))
            .put("generationConfig", JSONObject().put("temperature", 0).put("responseMimeType", "application/json"))
        val conn = URL("https://generativelanguage.googleapis.com/v1beta/models/${AiImport.model(context)}:generateContent")
            .openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 8_000
            conn.readTimeout = 15_000
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("x-goog-api-key", AiImport.apiKey(context))
            conn.outputStream.use { it.write(body.toString().toByteArray()) }
            if (conn.responseCode !in 200..299) return null
            val parts = JSONObject(conn.inputStream.bufferedReader().readText())
                .getJSONArray("candidates").getJSONObject(0).getJSONObject("content").getJSONArray("parts")
            val answer = (0 until parts.length()).map { parts.getJSONObject(it) }
                .filter { !it.optBoolean("thought") }.joinToString("") { it.optString("text") }
            val json = JSONObject(answer)
            val arr = json.optJSONArray("items") ?: JSONArray()
            return ShopCommand(
                titleCase(json.optString("shop")),
                (0 until arr.length()).map { titleCase(arr.getString(it)) }.filter { it.isNotBlank() },
                text,
                true
            )
        } finally {
            conn.disconnect()
        }
    }

    fun parseLocal(text: String, shops: List<String>): ShopCommand {
        val t = text.lowercase().trim().trimEnd('.', '!', '?')
        val shop = shops.sortedByDescending { it.length }.firstOrNull { t.contains(it.lowercase()) }?.lowercase()
            ?: listOf(
                "(?:new shop|new list for|create a list for) (.+)$",
                "(?:update|to|in|on) (?:my |the )?(.+?) (?:shopping )?(?:cart|list)\\b",
                "\\b(?:from|at|in) (.+)$"
            ).firstNotNullOfOrNull { Regex(it).find(t)?.groupValues?.get(1) }
            ?: ""
        var rest = Regex("\\b(?:buy|add|get|purchase) (.+)$").find(t)?.groupValues?.get(1)
            ?: if (t.startsWith("new ") || t.startsWith("create ")) "" else t
        if (shop.isNotBlank()) {
            val name = Regex.escape(shop)
            rest = rest.replace(Regex("(?:\\b(?:from|at|to|in|on) )?(?:my |the )?$name(?: shopping)?(?: (?:cart|list))?"), " ")
        }
        val items = rest.split(Regex(",|\\band\\b"))
            .map { titleCase(it.replace(Regex("\\s+"), " ")) }.filter { it.isNotBlank() }
        return ShopCommand(titleCase(shop), items, text)
    }
}
