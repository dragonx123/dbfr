package dev.brain.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import dev.brain.core.AlertEvent
import dev.brain.core.AlertFeed
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Severe weather alerts and finished chat answers while the app is closed. Keeps one request open to the brain
 * (api/alerts/events, held up to 50 s), the way ntfy does, so a new warning arrives within seconds.
 * Android requires a small ongoing "Watching for weather warnings" notification for this.
 */
class AlertService : Service() {
    companion object {
        const val ACTION_OFF = "dev.brain.app.ALERTS_OFF"
        private const val ONGOING_ID = 1
        const val ANSWER_ID = 2
        private const val WATCHING = "watching"

        fun start(context: Context) {
            if (!Prefs.alertsOn(context) || Prefs.url(context) == null || Prefs.token(context).isNullOrEmpty()) return
            try {
                context.startForegroundService(Intent(context, AlertService::class.java))
            } catch (e: Exception) {
                // Android refuses background starts in some states; the app starts it again when opened.
            }
        }

        fun channels(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java)
            val alarm = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
            nm.createNotificationChannel(NotificationChannel(AlertFeed.WARNING, "Tornado and extreme warnings",
                NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Tornado warnings and emergencies. Uses the alarm sound so it can wake you."
                setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM), alarm)
                enableVibration(true); vibrationPattern = longArrayOf(0, 800, 400, 800, 400, 800)
                setBypassDnd(true); lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                enableLights(true); lightColor = Color.RED
            })
            nm.createNotificationChannel(NotificationChannel(AlertFeed.WATCH, "Watches and severe warnings",
                NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Tornado watches, severe thunderstorm and flash flood warnings."
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            })
            nm.createNotificationChannel(NotificationChannel(AlertFeed.CLEAR, "All clear",
                NotificationManager.IMPORTANCE_DEFAULT).apply { description = "When a warning or watch ends." })
            nm.createNotificationChannel(NotificationChannel(AlertFeed.ANSWER, "Chat answers",
                NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "When an answer in Brain Chat is ready and you've left the app."
                lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            })
            nm.createNotificationChannel(NotificationChannel(WATCHING, "Watching for warnings",
                NotificationManager.IMPORTANCE_MIN).apply {
                description = "The small ongoing notice Android requires while Brain listens for warnings."
                setShowBadge(false)
            })
        }
    }

    private class AuthFailed : IOException("the brain didn't accept the saved login")

    @Volatile private var running = false
    private var thread: Thread? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        channels(this)
        val ongoing = ongoingNotification()
        if (Build.VERSION.SDK_INT >= 34) startForeground(ONGOING_ID, ongoing, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(ONGOING_ID, ongoing)
        if (intent?.action == ACTION_OFF) {
            Prefs.setAlertsOn(this, false)
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        if (thread?.isAlive != true) {
            running = true
            thread = Thread({ listen() }, "brain-weather-alerts").apply { isDaemon = true; start() }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        thread?.interrupt()
        super.onDestroy()
    }

    private fun listen() {
        var after: Long? = null
        var backoff = 15_000L
        while (running) {
            val base = Prefs.url(this)
            val token = Prefs.token(this)
            if (base == null || token.isNullOrEmpty() || !Prefs.alertsOn(this)) { stopSelf(); return }
            try {
                val page = AlertFeed.parse(get(AlertFeed.url(base, after, 50), token))
                if (after != null) page.events.forEach { if (it.kind == "chat") showAnswer(it) else show(it) }
                after = page.seq
                backoff = 15_000L
            } catch (e: InterruptedException) {
                return
            } catch (e: AuthFailed) {
                if (!pause(600_000L)) return            // wait for a new login in the app
            } catch (e: Exception) {
                if (!pause(backoff)) return              // brain or Tailscale unreachable: try again soon
                backoff = minOf(backoff * 2, 120_000L)
            }
        }
    }

    private fun pause(ms: Long): Boolean = try { Thread.sleep(ms); running } catch (e: InterruptedException) { false }

    private fun get(url: String, token: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 20_000
            c.readTimeout = 80_000          // the brain holds the request up to 50 s
            c.setRequestProperty("Authorization", "Bearer $token")
            c.setRequestProperty("Accept", "application/json")
            val code = c.responseCode
            if (code == 401 || code == 429) throw AuthFailed()
            if (code != 200) throw IOException("HTTP $code")
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }

    private fun show(e: AlertEvent) {
        // Keep the phone awake long enough to sound the alert.
        val wl = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "brain:weather-alert")
        wl.acquire(10_000L)
        try {
            val channel = AlertFeed.channel(e.priority)
            val open = PendingIntent.getActivity(this, 0,
                Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val icon = when (AlertFeed.icon(e)) {
                "tornado" -> R.drawable.ic_tornado
                "clear" -> R.drawable.ic_clear
                else -> R.drawable.ic_warning
            }
            val n = Notification.Builder(this, channel)
                .setSmallIcon(icon)
                .setContentTitle(e.title)
                .setContentText(e.message.lineSequence().firstOrNull() ?: "")
                .setStyle(Notification.BigTextStyle().bigText(e.message))
                .setContentIntent(open)
                .setAutoCancel(true)
                .setColor(if (channel == AlertFeed.CLEAR) Color.rgb(47, 143, 91) else Color.rgb(179, 38, 30))
                .setCategory(if (channel == AlertFeed.WARNING) Notification.CATEGORY_ALARM else Notification.CATEGORY_EVENT)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .build()
            getSystemService(NotificationManager::class.java).notify(1000 + (e.seq % 1000).toInt(), n)
        } catch (ex: SecurityException) {
            // notifications not allowed: the app asks again when opened
        } finally {
            if (wl.isHeld) wl.release()
        }
    }

    /** A finished answer. What you asked only shows once the phone is unlocked. */
    private fun showAnswer(e: AlertEvent) {
        if (MainActivity.visible) return             // you're already looking at it
        val open = PendingIntent.getActivity(this, 2,
            Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_PAGE, AlertFeed.page(e)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        fun build(text: String) = Notification.Builder(this, AlertFeed.ANSWER)
            .setSmallIcon(R.drawable.ic_answer)
            .setContentTitle(e.title)
            .setContentText(text)
            .setContentIntent(open)
            .setAutoCancel(true)
            .setColor(Color.rgb(109, 59, 224))
            .setCategory(Notification.CATEGORY_MESSAGE)
        try {
            getSystemService(NotificationManager::class.java).notify(ANSWER_ID,
                build(e.message).setVisibility(Notification.VISIBILITY_PRIVATE).setPublicVersion(build("Open Brain to read it").build()).build())
        } catch (ex: SecurityException) {
            // notifications not allowed
        }
    }

    private fun ongoingNotification(): Notification {
        val off = PendingIntent.getService(this, 1, Intent(this, AlertService::class.java).setAction(ACTION_OFF),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return Notification.Builder(this, WATCHING)
            .setSmallIcon(R.drawable.ic_watching)
            .setColor(Color.rgb(109, 59, 224))
            .setContentTitle("Watching for weather warnings")
            .setContentText("Also tells you when a chat answer is ready.")
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Turn off", off).build())
            .build()
    }
}
