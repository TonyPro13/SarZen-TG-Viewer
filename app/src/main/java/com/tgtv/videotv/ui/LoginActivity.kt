package com.tgtv.videotv.ui

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.tgtv.videotv.R
import com.tgtv.videotv.td.Credentials
import com.tgtv.videotv.td.TdLib
import kotlinx.coroutines.launch

/** Personal API setup followed by QR login. No shared developer credentials. */
class LoginActivity : AppCompatActivity() {
    override fun attachBaseContext(newBase: android.content.Context) = super.attachBaseContext(Language.wrap(newBase))
    private var starting = false
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Credentials.hasApi(this)) {
            openQr(Credentials.apiId(this), Credentials.apiHash(this).orEmpty())
            return
        }
        setContentView(R.layout.activity_login)
        findViewById<View>(R.id.choicePane).visibility = View.GONE
        findViewById<View>(R.id.formPane).visibility = View.VISIBLE
        findViewById<View>(R.id.botTokenInput).visibility = View.GONE
        findViewById<View>(R.id.phoneButton).visibility = View.GONE
        val id = findViewById<EditText>(R.id.apiIdInput)
        val hash = findViewById<EditText>(R.id.apiHashInput)
        hash.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        val eye = findViewById<android.widget.ImageButton>(R.id.apiHashEye)
        var shown = false
        fun paintEye() {
            hash.transformationMethod = if (shown) null else android.text.method.PasswordTransformationMethod.getInstance()
            hash.setSelection(hash.text.length)
            eye.setImageResource(if (shown) R.drawable.ic_eye_off else R.drawable.ic_eye)
            eye.contentDescription = if (shown) Language.t("Hide API Hash", "Скрыть API Hash") else Language.t("Show API Hash", "Показать API Hash")
        }
        eye.setOnClickListener {
            (getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager)
                .hideSoftInputFromWindow(hash.windowToken, 0)
            shown = !shown
            paintEye()
        }
        hash.setOnEditorActionListener { _, action, _ ->
            if (action == android.view.inputmethod.EditorInfo.IME_ACTION_DONE) {
                (getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager)
                    .hideSoftInputFromWindow(hash.windowToken, 0)
                eye.requestFocus()
                true
            } else false
        }
        paintEye()
        val status = findViewById<TextView>(R.id.loginStatus)
        findViewById<TextView>(R.id.hintText).text = Language.t(
            "On your phone or computer, open my.telegram.org/apps. Sign in, select API development tools, and enter your personal API ID and API Hash below. You only need to do this once.",
            "На телефоне или компьютере откройте my.telegram.org/apps. Войдите, выберите API development tools и введите ниже свои API ID и API Hash. Это нужно сделать только один раз."
        )
        findViewById<Button>(R.id.backButton).setOnClickListener {
            startActivity(Intent(this, LanguageActivity::class.java))
            finish()
        }
        findViewById<Button>(R.id.continueButton).apply {
            text = Language.t("Scan QR code", "Отсканируйте QR-код")
            isAllCaps = false
            setOnClickListener {
                val api = id.text.toString().trim().toIntOrNull()
                val h = hash.text.toString().trim()
                if (api == null || api <= 0 || !h.matches(Regex("[0-9a-fA-F]{32}"))) {
                    status.text = Language.t("Check API ID and API Hash", "Проверьте API ID и API Hash")
                } else openQr(api, h)
            }
        }
        id.requestFocus()
    }
    private fun openQr(id: Int, hash: String) {
        if (starting) return
        starting = true
        lifecycleScope.launch {
            if (Credentials.loginMode(this@LoginActivity) == Credentials.MODE_BOT) {
                TdLib.resetDb(applicationContext)
            }
            Credentials.save(this@LoginActivity, id, hash, "", Credentials.MODE_USER)
            startActivity(Intent(this@LoginActivity, QrLoginActivity::class.java))
            finish()
        }
    }
}
