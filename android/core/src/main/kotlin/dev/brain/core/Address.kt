package dev.brain.core

import java.net.URI

/** The brain's web address, as typed on the phone. */
object Address {
    /** "codex.example.ts.net:8443" -> "https://codex.example.ts.net:8443/". null if it isn't a web address. */
    fun normalize(input: String): String? {
        val s = input.trim()
        if (s.isEmpty() || s.any { it.isWhitespace() }) return null
        val withScheme = if ("://" in s) s else "https://$s"
        val uri = try { URI(withScheme) } catch (e: Exception) { return null }
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "https" && scheme != "http") return null
        val host = uri.host?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
        val port = if (uri.port != -1) ":${uri.port}" else ""
        return "$scheme://$host$port/"
    }

    /** True when [url] is on the same scheme, host and port as the brain at [base]. */
    fun sameOrigin(base: String, url: String): Boolean {
        val a = origin(base) ?: return false
        return a == origin(url)
    }

    private fun origin(url: String): Triple<String, String, Int>? = try {
        val u = URI(url.trim())
        val scheme = u.scheme?.lowercase()
        val host = u.host?.lowercase()
        if (scheme == null || host == null || (scheme != "https" && scheme != "http")) null
        else Triple(scheme, host, if (u.port != -1) u.port else if (scheme == "https") 443 else 80)
    } catch (e: Exception) {
        null
    }
}
