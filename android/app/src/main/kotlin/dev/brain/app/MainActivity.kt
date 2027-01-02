package dev.brain.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Parcelable
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import dev.brain.core.Address
import dev.brain.core.MAX_FILES
import dev.brain.core.ShareBundle
import dev.brain.core.ShareParse
import dev.brain.core.SharedFile

/** The brain's own web app, full screen, plus Share to Brain. */
class MainActivity : Activity() {
    companion object {
        const val EXTRA_RELOAD = "reload"
        const val EXTRA_PAGE = "page"        // open this page of the web app, e.g. "#chat=…"
        @Volatile var visible = false        // you're looking at Brain, so no notification about a finished answer
        private const val REQ_FILES = 1
        private const val REQ_MIC = 2
        private const val REQ_NOTIFY = 3
        const val ACTION_ALERTS_ON = "dev.brain.app.ALERTS_ON"

        // What was shared, until the web app asks for it (BrainAndroid.takeShare()). Survives the
        // activity being recreated, e.g. while the address is being set up.
        private var pendingShare: String? = null
        private val lock = Any()
    }

    private lateinit var web: WebView
    private lateinit var errorView: View
    private var base: String = ""
    private var top = 0                  // height of the status bar over the page, in the page's pixels
    private var fileCallback: ValueCallback<Array<Uri>>? = null
    private var micRequest: PermissionRequest? = null
    @Volatile private var pageUrl = ""   // the page now showing: the bridge only answers the brain itself

    /** Called by the web app (brain/web/index.html, takeAndroidShare). Returns the share once. */
    inner class Bridge {
        @JavascriptInterface
        fun takeShare(): String {
            if (!Address.sameOrigin(base, pageUrl)) return ""
            return synchronized(lock) { (pendingShare ?: "").also { pendingShare = null } }
        }

        /** The "Scan a code" button on the login page. */
        @JavascriptInterface
        fun scanLogin() {
            if (!Address.sameOrigin(base, pageUrl)) return
            runOnUiThread { startActivity(Intent(this@MainActivity, SetupActivity::class.java).putExtra(SetupActivity.EXTRA_SCAN, true)) }
        }

        /** 🌪️ The web app's login, so weather alerts keep working while the app is closed (AlertService). */
        @JavascriptInterface
        fun setToken(token: String) {
            if (!Address.sameOrigin(base, pageUrl) || token.isBlank()) return
            Prefs.setToken(this@MainActivity, token)
            runOnUiThread { startAlerts() }
        }
    }

    private fun startAlerts() {
        if (!Prefs.alertsOn(this)) return
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIFY)
            return   // carries on in onRequestPermissionsResult
        }
        AlertService.start(this)
        askBatteryOnce()
    }

    /** Without this, Android can pause the app's connection at night and a warning comes late. */
    @SuppressLint("BatteryLife")
    private fun askBatteryOnce() {
        if (Prefs.batteryAsked(this)) return
        Prefs.setBatteryAsked(this)
        if (getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)) return
        try {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
        } catch (e: ActivityNotFoundException) {
        }
    }

    private fun handleAlertsOn(intent: Intent?) {
        if (intent?.action != ACTION_ALERTS_ON) return
        Prefs.setAlertsOn(this, true)
        Toast.makeText(this, "Weather alerts on", Toast.LENGTH_SHORT).show()
        if (!Prefs.token(this).isNullOrEmpty()) startAlerts()
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) handleShare(intent)
        handleAlertsOn(intent)
        val url = Prefs.url(this)
        if (url == null) {
            // Stay alive under Setup: the read permission for shared photos ends when this activity does.
            // Setup comes back through onNewIntent(EXTRA_RELOAD), which builds the web view then.
            startActivity(Intent(this, SetupActivity::class.java))
            return
        }
        showBrain(url, savedInstanceState)
    }

    /** Back out of Setup without an address: nothing to show, so close. */
    override fun onRestart() {
        super.onRestart()
        if (!::web.isInitialized && Prefs.url(this) == null) finish()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun showBrain(url: String, savedInstanceState: Bundle?) {
        base = url
        web = WebView(this).apply {
            setBackgroundColor(Color.BLACK)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            settings.allowFileAccess = false
            settings.userAgentString = settings.userAgentString + " BrainAndroid"
            addJavascriptInterface(Bridge(), "BrainAndroid")
            webViewClient = Client()
            webChromeClient = Chrome()
            setDownloadListener { dl, _, _, _, _ -> openOutside(dl) }
        }
        errorView = buildErrorView()
        setContentView(FrameLayout(this).apply {
            // Android 15 and newer draw the app underneath the status bar: the page needs to know how much to leave free.
            setOnApplyWindowInsetsListener { v, insets ->
                if (Build.VERSION.SDK_INT >= 30) {
                    val bars = insets.getInsets(WindowInsets.Type.statusBars() or WindowInsets.Type.displayCutout())
                    top = Math.round(bars.top / resources.displayMetrics.density)
                    tellTop()
                }
                v.onApplyWindowInsets(insets)
            }
            addView(web, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            addView(errorView, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        })
        if (savedInstanceState != null) web.restoreState(savedInstanceState) else web.loadUrl(base + page(intent))
    }

    private fun tellTop() {
        if (::web.isInitialized && Address.sameOrigin(base, pageUrl))
            web.evaluateJavascript("document.documentElement.style.setProperty('--app-top', '${top}px')", null)
    }

    /** The page to open, if this came from a notification or a scanned code. Only ever a part of the brain's own web app. */
    private fun page(intent: Intent?): String =
        (intent?.getStringExtra(EXTRA_PAGE) ?: "").takeIf { Regex("#(chat|cleanup|chat=[a-z0-9-]{6,41}|login=[A-Z0-9-]{8,9})").matches(it) } ?: ""

    override fun onStart() {
        super.onStart()
        visible = true
        getSystemService(NotificationManager::class.java).cancel(AlertService.ANSWER_ID)
    }

    override fun onStop() {
        visible = false
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (::web.isInitialized) web.saveState(outState)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(EXTRA_RELOAD, false) && !::web.isInitialized) {
            Prefs.url(this)?.let { showBrain(it, null) }
        } else if (intent.getBooleanExtra(EXTRA_RELOAD, false)) {
            base = Prefs.url(this) ?: base
            errorView.visibility = View.GONE
            web.loadUrl(base + page(intent))
        } else if (page(intent).isNotEmpty() && ::web.isInitialized) {
            web.evaluateJavascript("location.hash = '${page(intent)}'", null)
        }
        handleShare(intent)
        handleAlertsOn(intent)
    }

    // ------------------------------------------------------------------ Share to Brain

    private fun handleShare(intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_SEND && action != Intent.ACTION_SEND_MULTIPLE) return
        val type = intent.type ?: ""
        val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT)
        val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
        val uris: List<Uri> = when {
            !type.startsWith("image/") -> emptyList()
            action == Intent.ACTION_SEND -> listOfNotNull(parcelable(intent, Intent.EXTRA_STREAM))
            else -> parcelableList(intent, Intent.EXTRA_STREAM)
        }
        if (uris.isEmpty() && text.isNullOrBlank()) return
        if (uris.isNotEmpty()) Toast.makeText(this, "Sending to Brain…", Toast.LENGTH_SHORT).show()
        Thread {
            val bundle = if (uris.isEmpty()) ShareParse.fromText(subject, text) else {
                val files = uris.take(MAX_FILES).mapNotNull { Images.toDataUrl(this, it) }
                // Placeholders only count the pictures past the limit ("only the first 10"); never sent.
                val extra = List(maxOf(0, uris.size - MAX_FILES)) { SharedFile("", "") }
                ShareBundle(subject?.trim() ?: "", text?.trim() ?: "", "", files + extra)
            }
            if (uris.isNotEmpty() && bundle.files.none { it.data.isNotEmpty() }) {
                runOnUiThread { Toast.makeText(this, "Couldn't read that picture", Toast.LENGTH_LONG).show() }
                return@Thread
            }
            synchronized(lock) { pendingShare = bundle.toJson() }
            runOnUiThread {
                if (::web.isInitialized) web.evaluateJavascript("window.dispatchEvent(new Event('brainshare'))", null)
            }
        }.start()
    }

    @Suppress("DEPRECATION")
    private fun parcelable(intent: Intent, name: String): Uri? =
        if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(name, Uri::class.java)
        else intent.getParcelableExtra<Parcelable>(name) as? Uri

    @Suppress("DEPRECATION")
    private fun parcelableList(intent: Intent, name: String): List<Uri> =
        if (Build.VERSION.SDK_INT >= 33) intent.getParcelableArrayListExtra(name, Uri::class.java) ?: emptyList()
        else intent.getParcelableArrayListExtra<Parcelable>(name)?.filterIsInstance<Uri>() ?: emptyList()

    // ------------------------------------------------------------------ the web view

    private fun openOutside(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, "No app can open that link", Toast.LENGTH_SHORT).show()
        }
    }

    private inner class Client : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val url = request.url.toString()
            if (Address.sameOrigin(base, url)) return false
            openOutside(url)   // other sites open in the phone's browser
            return true
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (request.isForMainFrame) errorView.visibility = View.VISIBLE
        }

        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
            pageUrl = url
        }

        override fun onPageCommitVisible(view: WebView, url: String) {
            pageUrl = url
            tellTop()
        }

        override fun onPageFinished(view: WebView, url: String) {
            pageUrl = url
            tellTop()
            if (Address.sameOrigin(base, url)) view.evaluateJavascript("window.dispatchEvent(new Event('brainshare'))", null)
        }
    }

    private inner class Chrome : WebChromeClient() {
        override fun onPermissionRequest(request: PermissionRequest) {
            val wantsMic = PermissionRequest.RESOURCE_AUDIO_CAPTURE in request.resources
            if (!wantsMic || !Address.sameOrigin(base, request.origin.toString())) {
                request.deny()
                return
            }
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                request.grant(arrayOf(PermissionRequest.RESOURCE_AUDIO_CAPTURE))
            } else {
                micRequest?.deny()
                micRequest = request
                requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
            }
        }

        override fun onShowFileChooser(view: WebView, callback: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
            fileCallback?.onReceiveValue(null)
            fileCallback = callback
            val pick = params.createIntent().apply {
                if (params.mode == FileChooserParams.MODE_OPEN_MULTIPLE) putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            }
            return try {
                startActivityForResult(pick, REQ_FILES)
                true
            } catch (e: ActivityNotFoundException) {
                fileCallback = null
                false
            }
        }
    }

    @Deprecated("Activity result API needs AndroidX; this app uses the plain framework")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_FILES) return
        val cb = fileCallback ?: return
        fileCallback = null
        val clip = data?.clipData
        val result: Array<Uri>? = when {
            resultCode != RESULT_OK -> null
            clip != null -> Array(clip.itemCount) { clip.getItemAt(it).uri }
            else -> WebChromeClient.FileChooserParams.parseResult(resultCode, data)
        }
        cb.onReceiveValue(result)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_NOTIFY) {
            if (grantResults.firstOrNull() != PackageManager.PERMISSION_GRANTED) {
                Toast.makeText(this, "Weather alerts need notifications. Allow them for Brain in Android Settings.",
                    Toast.LENGTH_LONG).show()
            }
            AlertService.start(this)
            askBatteryOnce()
            return
        }
        if (requestCode != REQ_MIC) return
        val req = micRequest ?: return
        micRequest = null
        if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) req.grant(arrayOf(PermissionRequest.RESOURCE_AUDIO_CAPTURE))
        else req.deny()
    }

    @Deprecated("Predictive back isn't enabled; this is still called")
    override fun onBackPressed() {
        if (::web.isInitialized && errorView.visibility != View.VISIBLE && web.canGoBack()) web.goBack()
        else @Suppress("DEPRECATION") super.onBackPressed()
    }

    // ------------------------------------------------------------------ can't reach the brain

    private fun buildErrorView(): View {
        val pad = (24 * resources.displayMetrics.density).toInt()
        val retry = Button(this).apply {
            text = "Try again"
            setOnClickListener { errorView.visibility = View.GONE; web.loadUrl(base) }
        }
        val change = Button(this).apply {
            text = "Change address"
            setOnClickListener { startActivity(Intent(this@MainActivity, SetupActivity::class.java)) }
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.BLACK)
            setPadding(pad, pad, pad, pad)
            visibility = View.GONE
            isClickable = true
            addView(TextView(this@MainActivity).apply {
                text = "Can't reach your brain"
                textSize = 22f
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
            })
            addView(TextView(this@MainActivity).apply {
                text = "Check that Tailscale is on (or you're on your home Wi-Fi), then try again."
                setTextColor(Color.LTGRAY)
                gravity = Gravity.CENTER
                setPadding(0, pad / 3, 0, pad)
            })
            addView(retry)
            addView(change)
        }
    }
}
