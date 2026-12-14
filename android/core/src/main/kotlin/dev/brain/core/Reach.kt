package dev.brain.core

import java.net.URI

/** Why the brain couldn't be reached, in plain words, from the WebView's error. */
object Reach {
    // android.webkit.WebViewClient error codes (copied so this stays plain Kotlin)
    const val HOST_LOOKUP = -2
    const val CONNECT = -6
    const val TIMEOUT = -8
    const val SSL = -11

    fun explain(code: Int, description: String, url: String): String {
        val u = try { URI(url) } catch (e: Exception) { null }
        val host = u?.host ?: url
        val where = if (u != null && u.port != -1) "$host:${u.port}" else host
        val tailnet = host.endsWith(".ts.net")
        val noPort = u != null && u.port == -1 && tailnet
        val tip = when {
            code == HOST_LOOKUP || "NAME_NOT_RESOLVED" in description ->
                "Your phone couldn't find $host. " + (if (tailnet)
                    "Android → Settings → Network → Private DNS: choose Off or Automatic (a Private DNS " +
                    "provider hides Tailscale names from apps). In the Tailscale app, check that Brain isn't " +
                    "excluded under Split tunneling."
                else "Check the address, and that you're on your home Wi-Fi.")
            noPort -> "Nothing answered at $host. Your brain's address probably needs its port, e.g. :8443 " +
                "at the end. Tap Change address."
            code == CONNECT || code == TIMEOUT || "REFUSED" in description || "TIMED_OUT" in description ->
                "$where was found, but nothing answered. Check the port is the one in your browser's address " +
                    "(e.g. :8443), and that the brain is running."
            code == SSL || "CERT" in description || "SSL" in description ->
                "The brain's security certificate wasn't accepted. Open the brain in Chrome once and check " +
                    "it shows a padlock."
            else -> "Check that Tailscale is on (or you're on your home Wi-Fi), then try again."
        }
        return "$tip\n\nAddress: $url\nError: ${description.ifBlank { "code $code" }}"
    }
}
