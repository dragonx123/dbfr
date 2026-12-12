package dev.brain.core

import org.json.JSONArray
import org.json.JSONObject

const val MAX_TEXT = 100_000
const val MAX_FILES = 10

/** One shared picture, ready for the brain: [data] is a data: URL. */
data class SharedFile(val name: String, val data: String)

/** What was shared into the app, handed to the web app as JSON (BrainAndroid.takeShare()). */
data class ShareBundle(val title: String, val text: String, val url: String, val files: List<SharedFile>) {
    fun toJson(): String {
        val o = JSONObject()
            .put("title", title)
            .put("text", text.take(MAX_TEXT))
            .put("url", url)
            .put("files", JSONArray(files.take(MAX_FILES).map { JSONObject().put("name", it.name).put("data", it.data) }))
        if (files.size > MAX_FILES) o.put("more", files.size - MAX_FILES)
        return o.toString()
    }
}

object ShareParse {
    private val LONE_URL = Regex("^https?://\\S+$")

    /** Text shared from another app. A message that is only a link becomes the link. */
    fun fromText(subject: String?, text: String?): ShareBundle {
        val t = (text ?: "").trim()
        return if (LONE_URL.matches(t)) ShareBundle(subject?.trim() ?: "", "", t, emptyList())
        else ShareBundle(subject?.trim() ?: "", t, "", emptyList())
    }
}
