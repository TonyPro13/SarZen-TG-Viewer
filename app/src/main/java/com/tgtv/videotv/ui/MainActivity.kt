package com.tgtv.videotv.ui

import android.os.Bundle
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.FragmentActivity
import com.tgtv.videotv.R

class MainActivity : FragmentActivity() {
    override fun attachBaseContext(newBase: android.content.Context) = super.attachBaseContext(Language.wrap(newBase))

    private var statusView: TextView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!Language.chosen(this)) {
            startActivity(android.content.Intent(this, LanguageActivity::class.java))
            finish()
            return
        }
        if (!com.tgtv.videotv.td.Credentials.hasApi(this) ||
            com.tgtv.videotv.td.Credentials.loginMode(this) != com.tgtv.videotv.td.Credentials.MODE_USER) {
            startActivity(android.content.Intent(this, LoginActivity::class.java))
            finish()
            return
        }
        if (com.tgtv.videotv.td.TdLib.authState.value !is org.drinkless.tdlib.TdApi.AuthorizationStateReady) {
            startActivity(android.content.Intent(this, QrLoginActivity::class.java))
            finish()
            return
        }
        setContentView(R.layout.activity_main)
        statusView = findViewById(R.id.status)
        if (savedInstanceState == null) {
            supportFragmentManager.beginTransaction()
                .replace(R.id.container, MainBrowseFragment())
                .commit()
        }
    }

    /** Fragment reports loading / connection / error or edit messages on its own row. */
    fun setStatus(text: String?) {
        statusView?.let { v ->
            v.visibility = if (text == null) View.GONE else View.VISIBLE
            v.text = text.orEmpty()
        }
    }
}
