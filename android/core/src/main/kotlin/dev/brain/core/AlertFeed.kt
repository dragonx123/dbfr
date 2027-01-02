package dev.brain.core

import org.json.JSONObject

/** One message about a weather alert, from the brain's alerts/events feed (brain.py, alert_events). */
data class AlertEvent(val seq: Long, val title: String, val message: String, val priority: Int, val kind: String = "", val chat: String = "")

data class AlertPage(val seq: Long, val events: List<AlertEvent>)

object AlertFeed {
    const val WARNING = "warning"   // tornado warning / emergency: alarm sound
    const val WATCH = "watch"       // watches and other severe warnings
    const val CLEAR = "clear"       // all clears
    const val ANSWER = "answer"     // a finished chat answer
    private val CHAT_ID = Regex("[a-z0-9][a-z0-9-]{5,40}")

    /** No `after`: just learn where "now" is. With it: wait up to `wait` seconds for something new. */
    fun url(base: String, after: Long?, wait: Int): String =
        base + "api/alerts/events" + (if (after == null) "" else "?after=$after&wait=$wait&chats=1")

    fun parse(json: String): AlertPage {
        val o = JSONObject(json)
        val arr = o.optJSONArray("events")
        val out = ArrayList<AlertEvent>()
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val e = arr.optJSONObject(i) ?: continue
                out.add(AlertEvent(e.optLong("seq"), e.optString("title").ifBlank { "Weather alert" },
                                   e.optString("message"), e.optInt("priority", 3), e.optString("kind"),
                                   e.optString("chat").takeIf { CHAT_ID.matches(it) } ?: ""))
            }
        }
        return AlertPage(o.optLong("seq"), out)
    }

    /** Which icon: "tornado", "warning" or "clear". An older brain doesn't say, so then the words and the loudness decide. */
    fun icon(e: AlertEvent): String = when {
        e.kind in listOf("tornado", "warning", "clear") -> e.kind
        e.kind == "chat" -> "answer"
        channel(e.priority) == CLEAR -> "clear"
        e.title.contains("tornado", ignoreCase = true) -> "tornado"
        else -> "warning"
    }

    fun channel(e: AlertEvent): String = if (e.kind == "chat") ANSWER else channel(e.priority)

    /** Where a tap goes: the chat with the answer, or "" for the start page. */
    fun page(e: AlertEvent): String = if (e.kind != "chat") "" else if (e.chat.isEmpty()) "#chat" else "#chat=" + e.chat

    fun channel(priority: Int): String = when {
        priority >= 5 -> WARNING
        priority == 4 -> WATCH
        else -> CLEAR
    }
}
