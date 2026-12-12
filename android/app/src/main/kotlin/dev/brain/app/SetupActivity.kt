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
import dev.brain.core.Address

/** First run (and the "Change brain address" shortcut): type the address you open in the browser. */
class SetupActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (24 * resources.displayMetrics.density).toInt()
        val title = TextView(this).apply {
            text = "Your brain's address"
            textSize = 22f
            setTextColor(Color.WHITE)
        }
        val hint = TextView(this).apply {
            text = "The address you open your brain at in the browser, e.g. https://yourname.ts.net:8443"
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
        val error = TextView(this).apply { setTextColor(Color.rgb(0xff, 0x6b, 0x6b)) }
        val save = Button(this).apply { text = "Save" }
        val save_ = {
            val url = Address.normalize(field.text.toString())
            if (url == null) {
                error.text = "That doesn't look like a web address"
            } else {
                Prefs.setUrl(this, url)
                startActivity(Intent(this, MainActivity::class.java)
                    .putExtra(MainActivity.EXTRA_RELOAD, true)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK))
                finish()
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
            addView(field)
            addView(error)
            addView(save)
        })
    }
}
