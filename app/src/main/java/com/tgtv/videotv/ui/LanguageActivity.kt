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
        val settings = intent.getBooleanExtra("change_language", false)
        selected = savedInstanceState?.getString("selected") ?: Language.code(this)
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(24), dp(12), dp(24), dp(12))
            setBackgroundColor(0xFF101318.toInt())
        }
        fun heading(value: String, size: Float, color: Int = Color.WHITE) = TextView(this).apply {
            text = value; textSize = size; gravity = Gravity.CENTER; setTextColor(color)
        }
        panel.addView(heading("TonyPro TG Viewer", 28f, 0xFF229ED9.toInt()))
        val title = heading("", 21f)
        panel.addView(title, LinearLayout.LayoutParams(-1, dp(52)))
        val en = Button(this)
        val ru = Button(this)
        val next = Button(this)
        fun style(button: Button, primary: Boolean = false) {
            button.isAllCaps = false
            button.textSize = 19f
            button.setTextColor(Color.WHITE)
            button.isFocusable = true
            button.background = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_focused), shape(if (primary) 0xFF229ED9.toInt() else 0xFF163448.toInt(), 0xFF8EDFFF.toInt(), 3))
                addState(intArrayOf(), shape(if (primary) 0xFF176C97.toInt() else 0xFF20252C.toInt(), if (primary) 0xFF197FAF.toInt() else 0xFF454951.toInt(), 1))
            }
        }
        fun paint() {
            title.text = if (selected == "ru") "Выберите язык" else "Select language"
            en.text = if (selected == "en") "English  ✓" else "English"
            ru.text = if (selected == "ru") "Русский  ✓" else "Русский"
            next.text = if (settings) {
                if (selected == "ru") "Сохранить" else "Save"
            } else {
                if (com.tgtv.videotv.td.Credentials.hasApi(this)) {
                    if (selected == "ru") "Отсканируйте QR-код" else "Scan QR code"
                } else {
                    if (selected == "ru") "Ввести API-данные" else "Enter API credentials"
                }
            }
        }
        en.setOnClickListener { selected = "en"; paint(); next.requestFocus() }
        ru.setOnClickListener { selected = "ru"; paint(); next.requestFocus() }
        style(en); style(ru); style(next, true)
        next.setOnClickListener {
            Language.set(this, selected)
            val target = if (settings) MainActivity::class.java else LoginActivity::class.java
            startActivity(Intent(this, target).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP))
            finish()
        }
        val width = minOf(dp(420), resources.displayMetrics.widthPixels - dp(56)).coerceAtLeast(dp(180))
        for (button in listOf(en, ru, next)) {
            button.id = android.view.View.generateViewId()
            panel.addView(button, LinearLayout.LayoutParams(width, dp(50)).apply { topMargin = dp(8) })
        }
        en.nextFocusDownId = ru.id
        ru.nextFocusUpId = en.id; ru.nextFocusDownId = next.id
        next.nextFocusUpId = ru.id
        panel.addView(heading("v0.5", 13f), LinearLayout.LayoutParams(-1, dp(28)))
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
