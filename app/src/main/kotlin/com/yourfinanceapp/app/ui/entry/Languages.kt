package com.yourfinanceapp.app.ui.entry

import com.yourfinanceapp.app.settings.domain.AppLanguage
import java.util.Locale

/** A language: its name in the language being shown and its own name, so anyone finds theirs. */
data class LanguageOption(val code: String, val name: String, val native: String)

/** FR-AUT-011: every language the app speaks; a new one is added to [AppLanguage.SUPPORTED]. */
object Languages {
    fun all(shownIn: String): List<LanguageOption> {
        val display = Locale.forLanguageTag(shownIn)
        return AppLanguage.SUPPORTED.map { code ->
            val locale = Locale.forLanguageTag(code)
            LanguageOption(code, locale.getDisplayLanguage(display).capitalized(display), locale.getDisplayLanguage(locale).capitalized(locale))
        }
    }

    private fun String.capitalized(locale: Locale) = replaceFirstChar { it.titlecase(locale) }
}
