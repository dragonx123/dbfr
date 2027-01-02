package dev.brain.core

import java.net.URI

/** The brain's web address, as typed on the phone. */
object Address {
    // Home (10, 172.16-31, 192.168) and Tailscale (100.64-127) addresses.
    private val PRIVATE = Regex("""(?:10\.\d+|192\.168|172\.(?:1[6-9]|2\d|3[01])|100\.(?:6[4-9]|[7-9]\d|1[01]\d|12[0-7]))\.\d+\.\d+""")

    /** "codex.example.ts.net:8443" -> "https://codex.example.ts.net:8443/". null if it isn't a web address.
     *  A home or Tailscale number typed without http:// gets http and the brain's usual port: there's no https there. */
    fun normalize(input: String): String? {
        val s = input.trim()
        if (s.isEmpty() || s.any { it.isWhitespace() }) return null
        val number = s.substringBefore('/').substringBefore(':')
        val withScheme = when {
            "://" in s -> s
            !PRIVATE.matches(number) -> "https://$s"
            ":" in s.substringBefore('/') -> "http://$s"
            else -> "http://$number:8765"
        }
        val uri = try { URI(withScheme) } catch (e: Exception) { return null }
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "https" && scheme != "http") return null
        val host = uri.host?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
        val port = if (uri.port != -1) ":${uri.port}" else ""
        return "$scheme://$host$port/"
    }

    private val LOGIN = Regex("#login=([A-Z0-9]{4}-?[A-Z0-9]{4})$")

    /** What a scanned login code says: the brain's address, and the page that logs this phone in. null if it's another QR code. */
    fun login(scanned: String): Pair<String, String>? {
        val s = scanned.trim()
        val m = LOGIN.find(s) ?: return null
        val base = normalize(s.substring(0, m.range.first)) ?: return null
        return base to base + "#login=" + m.groupValues[1]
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
