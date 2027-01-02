package dev.brain.core

import org.json.JSONObject

/** One message about a weather alert, from the brain's alerts/events feed (brain.py, alert_events). */
data class AlertEvent(val seq: Long, val title: String, val message: String, val priority: Int, val kind: String = "")

data class AlertPage(val seq: Long, val events: List<AlertEvent>)

object AlertFeed {
    const val WARNING = "warning"   // tornado warning / emergency: alarm sound
    const val WATCH = "watch"       // watches and other severe warnings
    const val CLEAR = "clear"       // all clears

    /** No `after`: just learn where "now" is. With it: wait up to `wait` seconds for something new. */
    fun url(base: String, after: Long?, wait: Int): String =
        base + "api/alerts/events" + (if (after == null) "" else "?after=$after&wait=$wait")

    fun parse(json: String): AlertPage {
        val o = JSONObject(json)
        val arr = o.optJSONArray("events")
        val out = ArrayList<AlertEvent>()
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val e = arr.optJSONObject(i) ?: continue
                out.add(AlertEvent(e.optLong("seq"), e.optString("title").ifBlank { "Weather alert" },
                                   e.optString("message"), e.optInt("priority", 3), e.optString("kind")))
            }
        }
        return AlertPage(o.optLong("seq"), out)
    }

    /** Which icon: "tornado", "warning" or "clear". An older brain doesn't say, so then the words and the loudness decide. */
    fun icon(e: AlertEvent): String = when {
        e.kind in listOf("tornado", "warning", "clear") -> e.kind
        channel(e.priority) == CLEAR -> "clear"
        e.title.contains("tornado", ignoreCase = true) -> "tornado"
        else -> "warning"
    }

    fun channel(priority: Int): String = when {
        priority >= 5 -> WARNING
        priority == 4 -> WATCH
        else -> CLEAR
    }
}
