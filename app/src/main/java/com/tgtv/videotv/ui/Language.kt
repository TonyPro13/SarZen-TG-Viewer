package com.tgtv.videotv.ui
import android.content.Context
import android.content.res.Configuration
import java.util.Locale
object Language {
    private const val PREFS = "sarzen_language"
    @Volatile private var current = "en"
    fun chosen(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).contains("code")
    fun code(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("code", "en") ?: "en"
    fun set(context: Context, code: String) {
        current = if (code == "ru") "ru" else "en"
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("code", current).apply()
    }
    fun wrap(context: Context): Context {
        current = code(context)
        val locale = Locale.forLanguageTag(current)
        val config = Configuration(context.resources.configuration)
        config.setLocale(locale)
        config.setLayoutDirection(locale)
        return context.createConfigurationContext(config)
    }
    fun t(en: String, ru: String): String = if (current == "ru") ru else en
}
