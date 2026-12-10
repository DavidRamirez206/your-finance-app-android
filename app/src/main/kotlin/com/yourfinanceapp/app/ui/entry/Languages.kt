package com.yourfinanceapp.app.ui.entry

import com.yourfinanceapp.app.settings.domain.AppLanguage
import java.util.Locale

/** A language and its name in that language, so anyone recognizes their own. */
data class LanguageOption(val code: String, val name: String)

/** FR-AUT-011: every language the app speaks; a new one is added to [AppLanguage.SUPPORTED]. */
object Languages {
    fun all(): List<LanguageOption> = AppLanguage.SUPPORTED.map { code ->
        val locale = Locale.forLanguageTag(code)
        LanguageOption(code, locale.getDisplayLanguage(locale).replaceFirstChar { it.titlecase(locale) })
    }
}
