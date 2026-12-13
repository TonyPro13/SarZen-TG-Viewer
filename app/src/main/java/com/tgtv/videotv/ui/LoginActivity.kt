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

/** Direct QR login; manual API configuration is an unconfigured-build fallback only. */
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
        val status = findViewById<TextView>(R.id.loginStatus)
        findViewById<TextView>(R.id.hintText).text = Language.t(
            "Developer API credentials are not included in this test build. Enter your API ID and API Hash from my.telegram.org/apps once.",
            "В этой тестовой сборке не заданы API-данные разработчика. Один раз введите API ID и API Hash с my.telegram.org/apps."
        )
        findViewById<Button>(R.id.backButton).setOnClickListener { finish() }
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
