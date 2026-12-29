package com.yourfinanceapp.app.core

import android.content.Context
import android.content.res.Configuration
import java.util.Locale

/**
 * The language of the app, kept apart from the database so that what shows outside the screens (notifications,
 * the fingerprint question) knows it at once, also when the app is closed (ADR-0013).
 */
object LanguageMemo {
    private const val FILE = "language"
    private const val CODE = "code"

    fun keep(context: Context, code: String) = context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(CODE, code).apply()

    /** Null until the app opens for the first time. */
    fun of(context: Context): String? = context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(CODE, null)
}

/** This context with the texts in the language of the app, whatever the phone's. */
fun Context.inAppLanguage(): Context {
    val code = LanguageMemo.of(this) ?: return this
    return createConfigurationContext(Configuration(resources.configuration).apply { setLocale(Locale.forLanguageTag(code)) })
}
