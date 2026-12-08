package com.yourfinanceapp.app.settings.domain

/**
 * The language of the texts the app writes itself, such as the names of default categories (ADR-0013).
 * The app starts in English (SRC L267); the user's choice comes from the preferences.
 */
class AppLanguage {
    @Volatile var current: String = ENGLISH
        internal set

    companion object {
        const val ENGLISH = "en"
        val SUPPORTED = listOf("en", "es")
    }
}
