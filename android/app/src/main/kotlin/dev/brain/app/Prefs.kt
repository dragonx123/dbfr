package dev.brain.app

import android.content.Context

/** The brain address and login live only on the phone (the repo is public). */
object Prefs {
    private const val FILE = "brain"
    private const val URL = "url"
    private const val TOKEN = "token"
    private const val ALERTS = "alerts_on"
    private const val BATTERY_ASKED = "battery_asked"

    private fun p(context: Context) = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun url(context: Context): String? = p(context).getString(URL, null)
    fun setUrl(context: Context, url: String) { p(context).edit().putString(URL, url).apply() }

    /** The brain login, given by the web app (BrainAndroid.setToken) so weather alerts work while the app is closed. */
    fun token(context: Context): String? = p(context).getString(TOKEN, null)
    fun setToken(context: Context, token: String) { p(context).edit().putString(TOKEN, token).apply() }

    fun alertsOn(context: Context): Boolean = p(context).getBoolean(ALERTS, true)
    fun setAlertsOn(context: Context, on: Boolean) { p(context).edit().putBoolean(ALERTS, on).apply() }

    fun batteryAsked(context: Context): Boolean = p(context).getBoolean(BATTERY_ASKED, false)
    fun setBatteryAsked(context: Context) { p(context).edit().putBoolean(BATTERY_ASKED, true).apply() }
}
