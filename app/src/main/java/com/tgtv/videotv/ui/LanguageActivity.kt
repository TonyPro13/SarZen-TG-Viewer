package com.tgtv.videotv.ui
import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
class LanguageActivity : Activity() {
    private var selected = "en"
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        selected = savedInstanceState?.getString("selected") ?: Language.code(this)
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(24), dp(12), dp(24), dp(12))
            setBackgroundColor(0xFF101318.toInt())
        }
        fun heading(value: String, size: Float) = TextView(this).apply {
            text = value; textSize = size; gravity = Gravity.CENTER; setTextColor(Color.WHITE)
        }
        panel.addView(heading("SarZen TG Viewer", 28f))
        panel.addView(heading("Select language / Выберите язык", 21f), LinearLayout.LayoutParams(-1, dp(52)))
        val en = Button(this)
        val ru = Button(this)
        val next = Button(this)
        fun style(button: Button, active: Boolean, primary: Boolean = false) {
            button.isAllCaps = false
            button.textSize = 19f
            button.setTextColor(Color.WHITE)
            button.isFocusable = true
            button.background = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_focused), shape(if (primary) 0xFF197FAF.toInt() else 0xFF163448.toInt(), 0xFF229ED9.toInt(), 3))
                addState(intArrayOf(), shape(if (primary) 0xFF197FAF.toInt() else if (active) 0xFF163448.toInt() else 0xFF20252C.toInt(), if (active) 0xFF229ED9.toInt() else 0xFF454951.toInt(), 1))
            }
        }
        fun paint() {
            en.text = if (selected == "en") "English  ✓" else "English"
            ru.text = if (selected == "ru") "Русский  ✓" else "Русский"
            style(en, selected == "en"); style(ru, selected == "ru")
        }
        en.setOnClickListener { selected = "en"; paint(); next.requestFocus() }
        ru.setOnClickListener { selected = "ru"; paint(); next.requestFocus() }
        next.text = "Continue / Продолжить"
        style(next, true, true)
        next.setOnClickListener {
            Language.set(this, selected)
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP))
            finish()
        }
        for (button in listOf(en, ru, next)) {
            button.id = android.view.View.generateViewId()
            panel.addView(button, LinearLayout.LayoutParams(dp(420), dp(50)).apply { topMargin = dp(8) })
        }
        en.nextFocusDownId = ru.id
        ru.nextFocusUpId = en.id; ru.nextFocusDownId = next.id
        next.nextFocusUpId = ru.id
        panel.addView(heading("v0.2", 13f), LinearLayout.LayoutParams(-1, dp(28)))
        setContentView(panel)
        paint()
        if (selected == "ru") ru.requestFocus() else en.requestFocus()
    }
    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("selected", selected)
        super.onSaveInstanceState(outState)
    }
    private fun dp(value: Int) = (value * resources.displayMetrics.density + 0.5f).toInt()
    private fun shape(fill: Int, stroke: Int, width: Int) = GradientDrawable().apply {
        setColor(fill); cornerRadius = dp(8).toFloat(); setStroke(dp(width), stroke)
    }
}
