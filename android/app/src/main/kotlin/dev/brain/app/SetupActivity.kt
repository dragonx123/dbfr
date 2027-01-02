package dev.brain.app

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import dev.brain.core.Address

/** Scan the code another device shows (Status, Add a device), or type the address. First run (and the "Change brain address" shortcut). */
class SetupActivity : Activity() {
    companion object {
        const val EXTRA_SCAN = "scan"        // open the camera straight away
    }

    private lateinit var error: TextView

    private fun openBrain(url: String, page: String) {
        Prefs.setUrl(this, url)
        startActivity(Intent(this, MainActivity::class.java)
            .putExtra(MainActivity.EXTRA_RELOAD, true)
            .putExtra(MainActivity.EXTRA_PAGE, page)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }

    /** Google Play services shows the camera itself, so this app never needs the camera permission. */
    private fun scan() {
        error.text = ""
        val options = GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).enableAutoZoom().build()
        GmsBarcodeScanning.getClient(this, options).startScan()
            .addOnSuccessListener { code ->
                val found = Address.login(code.rawValue ?: "")
                if (found == null) error.text = "That isn't a Brain login code. On a device that's logged in, open Status, then Add a device."
                else openBrain(found.first, found.second.removePrefix(found.first))
            }
            .addOnFailureListener {
                error.text = "The scanner isn't ready yet (Google Play gets it the first time). Try again in a minute, or type the address."
            }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (24 * resources.displayMetrics.density).toInt()
        val title = TextView(this).apply {
            text = "Connect to your brain"
            textSize = 22f
            setTextColor(Color.WHITE)
        }
        val hint = TextView(this).apply {
            text = "Type the address you open your brain at, e.g. https://yourname.ts.net:8443 or your NAS's number at home. If you turned on No login at home or on Tailscale, that's all you need there.\n\n" +
                "Otherwise scan a code: on a device that's logged in, open Status, then Add a device."
            setTextColor(Color.LTGRAY)
            setPadding(0, pad / 3, 0, pad / 2)
        }
        val field = EditText(this).apply {
            setText(Prefs.url(this@SetupActivity) ?: "")
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
            this.hint = "https://…"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            imeOptions = EditorInfo.IME_ACTION_DONE
            isSingleLine = true
        }
        error = TextView(this).apply { setTextColor(Color.rgb(0xff, 0x6b, 0x6b)) }
        val save = Button(this).apply { text = "Save" }
        val save_ = {
            val url = Address.normalize(field.text.toString())
            if (url == null) {
                error.text = "That doesn't look like a web address"
            } else {
                openBrain(url, "")
            }
        }
        save.setOnClickListener { save_() }
        field.setOnEditorActionListener { _, _, _ -> save_(); true }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.BLACK)
            setPadding(pad, pad, pad, pad)
            addView(title)
            addView(hint)
            addView(Button(this@SetupActivity).apply { text = "Scan a code"; setOnClickListener { scan() } })
            addView(field)
            addView(error)
            addView(save)
        })
        if (savedInstanceState == null && intent.getBooleanExtra(EXTRA_SCAN, false)) scan()
    }
}
