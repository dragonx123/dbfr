package dev.brain.app

import android.content.Context

/** The brain address lives only on the phone (the repo is public). */
object Prefs {
    private const val FILE = "brain"
    private const val URL = "url"

    fun url(context: Context): String? =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(URL, null)

    fun setUrl(context: Context, url: String) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(URL, url).apply()
    }
}
